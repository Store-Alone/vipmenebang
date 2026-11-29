package com.example.autochop.path;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** A* bertahap: panggil step() tiap tick dengan budget waktu. */
public final class PathFinder {
    public enum Status { RUNNING, FOUND, FAILED }

    private static final class Node {
        final BlockPos pos;
        final Node parent;
        final double g;
        final double f;

        Node(BlockPos pos, Node parent, double g, double f) {
            this.pos = pos;
            this.parent = parent;
            this.g = g;
            this.f = f;
        }
    }

    private static final int[][] CARD = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAG = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static final double COST_WALK = 1.0;
    private static final double COST_DIAG = 1.45;
    private static final double COST_JUMP = 2.5;
    private static final double COST_WATER = 3.0;
    private static final double COST_HAZARD_NEAR = 6.0;
    private static final double COST_LEAF = 8.0; // dipakai hanya di tahap 2 (tahap 1 melarang daun)
    private static final int MAX_DROP = 3;

    private final NavGrid grid;
    private final Set<Long> goals;
    private final Vec3d aim;
    private final double aimRadius;
    private final int maxNodes;

    private final PriorityQueue<Node> open =
            new PriorityQueue<>(Comparator.comparingDouble((Node n) -> n.f));
    private final Map<Long, Node> best = new HashMap<>();
    private final Set<Long> closed = new HashSet<>();

    private int expanded;
    private Status status = Status.RUNNING;
    private List<BlockPos> result = List.of();

    public PathFinder(NavGrid grid, BlockPos start, Set<Long> goals, Vec3d aim, double aimRadius, int maxNodes) {
        this.grid = grid;
        this.goals = goals;
        this.aim = aim;
        this.aimRadius = aimRadius;
        this.maxNodes = maxNodes;
        Node s = new Node(start, null, 0.0, h(start));
        open.add(s);
        best.put(start.asLong(), s);
    }

    public Status status() { return status; }

    public List<BlockPos> result() { return result; }

    public Status step(long budgetNanos) {
        if (status != Status.RUNNING) return status;
        long deadline = System.nanoTime() + budgetNanos;
        int iter = 0;
        while (!open.isEmpty()) {
            if ((++iter & 7) == 0 && System.nanoTime() > deadline) {
                return Status.RUNNING;
            }
            Node cur = open.poll();
            long key = cur.pos.asLong();
            if (!closed.add(key)) continue;
            if (goals.contains(key)) {
                result = build(cur);
                status = Status.FOUND;
                return status;
            }
            if (++expanded > maxNodes) {
                status = Status.FAILED;
                return status;
            }
            expand(cur);
        }
        status = Status.FAILED;
        return status;
    }

    private List<BlockPos> build(Node end) {
        List<BlockPos> out = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) {
            out.add(n.pos);
        }
        Collections.reverse(out);
        return out;
    }

    private double h(BlockPos p) {
        double dx = p.getX() + 0.5 - aim.x;
        double dy = p.getY() + 0.5 - aim.y;
        double dz = p.getZ() + 0.5 - aim.z;
        return Math.max(0.0, Math.sqrt(dx * dx + dy * dy + dz * dz) - aimRadius);
    }

    private void push(Node from, BlockPos to, double cost) {
        long key = to.asLong();
        if (closed.contains(key)) return;
        double g = from.g + cost + (grid.nearHazard(to) ? COST_HAZARD_NEAR : 0.0)
                + ((grid.isLeaf(to) || grid.isLeaf(to.up())) ? COST_LEAF : 0.0);
        Node existing = best.get(key);
        if (existing != null && existing.g <= g) return;
        Node n = new Node(to, from, g, g + h(to));
        best.put(key, n);
        open.add(n);
    }

    private double moveCost(BlockPos to, double base) {
        return grid.isWater(to) ? Math.max(base, COST_WATER) : base;
    }

    private void expand(Node n) {
        BlockPos p = n.pos;

        // 4 arah: datar / naik 1 (lompat) / turun maks 3
        for (int[] d : CARD) {
            BlockPos f = p.add(d[0], 0, d[1]);
            if (grid.valid(f)) {
                push(n, f, moveCost(f, COST_WALK));
                continue;
            }
            // naik 1 block: perlu ruang kepala di atas posisi sekarang
            BlockPos u = f.up();
            if (grid.passable(p.up(2)) && grid.valid(u)) {
                push(n, u, moveCost(u, COST_JUMP));
                continue;
            }
            // turun: jalan keluar tepi lalu jatuh
            if (grid.passable(f) && grid.passable(f.up())) {
                for (int k = 1; k <= MAX_DROP; k++) {
                    BlockPos c = f.down(k);
                    if (!grid.passable(c)) break;
                    if (grid.valid(c)) {
                        push(n, c, moveCost(c, COST_WALK + 0.6 * k));
                        break;
                    }
                }
            }
        }

        // diagonal: hanya kalau kedua sudut bebas (kaki dan kepala)
        for (int[] d : DIAG) {
            BlockPos sx = p.add(d[0], 0, 0);
            BlockPos sz = p.add(0, 0, d[1]);
            if (!grid.passable(sx) || !grid.passable(sx.up())) continue;
            if (!grid.passable(sz) || !grid.passable(sz.up())) continue;
            BlockPos q = p.add(d[0], 0, d[1]);
            if (grid.valid(q)) {
                push(n, q, moveCost(q, COST_DIAG));
            }
        }

        // berenang naik / turun
        if (grid.isWater(p)) {
            BlockPos up = p.up();
            if (grid.valid(up)) push(n, up, COST_WATER);
            BlockPos down = p.down();
            if (grid.isWater(down) && grid.valid(down)) push(n, down, COST_WATER);
        }
    }
}
