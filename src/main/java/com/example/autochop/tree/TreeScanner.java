package com.example.autochop.tree;

import com.example.autochop.AutoChopConfig;
import net.minecraft.block.BlockState;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class TreeScanner {
    private TreeScanner() {}

    /** Flood fill log tersambung dari seed. Null kalau bukan pohon asli (tanpa daun alami / terlalu besar). */
    public static Tree scan(World w, BlockPos seed, int maxLogs) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        List<BlockPos> logs = new ArrayList<>();
        seen.add(seed.asLong());
        queue.add(seed);

        while (!queue.isEmpty()) {
            BlockPos cur = queue.poll();
            logs.add(cur);
            if (logs.size() > maxLogs) return null; // kemungkinan bangunan
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos n = cur.add(dx, dy, dz);
                        if (n.getY() < seed.getY() || n.getY() > seed.getY() + 48) continue;
                        if (Math.abs(n.getX() - seed.getX()) > 8 || Math.abs(n.getZ() - seed.getZ()) > 8) continue;
                        if (!seen.add(n.asLong())) continue;
                        if (w.getBlockState(n).isIn(BlockTags.LOGS)) {
                            queue.add(n);
                        }
                    }
                }
            }
        }

        // Harus ada daun alami (bukan persistent = bukan buatan player)
        Set<Long> leaves = new HashSet<>();
        outer:
        for (BlockPos l : logs) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos n = l.add(dx, dy, dz);
                        if (isNaturalLeaf(w.getBlockState(n))) {
                            leaves.add(n.asLong());
                            if (leaves.size() >= AutoChopConfig.minLeaves) break outer;
                        }
                    }
                }
            }
        }
        if (leaves.size() < AutoChopConfig.minLeaves) return null;

        logs.sort(Comparator.comparingInt((BlockPos p) -> p.getY())
                .thenComparingDouble(p -> p.getSquaredDistance(seed)));
        return new Tree(seed, w.getBlockState(seed).getBlock(), logs);
    }

    private static boolean isNaturalLeaf(BlockState s) {
        if (!s.isIn(BlockTags.LEAVES)) return false;
        return !(s.contains(Properties.PERSISTENT) && s.get(Properties.PERSISTENT));
    }
}
