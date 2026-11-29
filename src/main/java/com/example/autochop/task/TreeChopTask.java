package com.example.autochop.task;

import com.example.autochop.AreaSelection;
import com.example.autochop.AutoChopConfig;
import com.example.autochop.AutoChopStats;
import com.example.autochop.path.NavGrid;
import com.example.autochop.path.Walker;
import com.example.autochop.tree.Tree;
import com.example.autochop.tree.TreeScanner;
import com.example.autochop.util.BlockBreaker;
import com.example.autochop.util.InputHelper;
import com.example.autochop.util.InventoryHelper;
import com.example.autochop.util.SmoothCamera;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * State machine: CARI_POHON -> TEBANG -> AMBIL_DROP -> TANAM_SAPLING -> CARI_POHON.
 * TEBANG = jalan + menebang sekaligus: tombol serang ditahan terus selama ada batang yang
 * terjangkau, badan tetap bergerak ke posisi berikutnya. Jalur diutamakan yang tidak merusak daun.
 * CARI_POHON = tidak menebang, hanya menunggu/mencari pohon berikutnya.
 * Posisi menebang menempel batang; setelah 2 batang bawah hancur player masuk ke bawah batang.
 * Pillar (opsional): batang tak terjangkau -> menunduk, lompat sambil pasang blok N kali.
 * CLEAN_PILLAR = pijakan dihancurkan dari atas ke bawah setelah pohon habis.
 */
public final class TreeChopTask implements Task {
    private enum State {
        CARI_POHON("Cari pohon"),
        TEBANG("Menebang"),
        CLEAN_PILLAR("Bersihkan pijakan"),
        AMBIL_DROP("Ambil drop"),
        TANAM_SAPLING("Menanam"),
        SELESAI("Selesai");

        final String label;

        State(String label) { this.label = label; }
    }

    private static final int MAX_CONSECUTIVE_FAILURES = 8;
    private static final int MAX_REWALKS = 12;
    private static final int MAX_PILLAR = 24;
    private static final int SCAN_BUDGET = 120000;
    private static final long MAX_SCAN_BLOCKS = 30_000_000L;

    private final Supplier<AreaSelection> areaSupplier;
    private final boolean planRoute;
    private final Walker walker = new Walker();
    private final Map<Long, Long> blacklist = new HashMap<>();
    private final List<BlockPos> candidates = new ArrayList<>();
    private final Set<Integer> ignoredDrops = new HashSet<>();
    private final Set<Long> skippedLogs = new HashSet<>();
    private final Set<Long> treeLogs = new HashSet<>();
    private final BlockPos.Mutable scanPos = new BlockPos.Mutable();

    private State state = State.CARI_POHON;
    private int stateTicks;
    private long age;
    private int consecutiveFailures;
    private String endReason;

    // scan
    private boolean scanning;
    private long scanIndex;
    private long scanTotal;
    private int scanMinX, scanMinY, scanMinZ, scanSX, scanSY, scanSZ;
    private int scanCooldown;

    // pohon
    private Tree tree;
    private BlockPos targetLog;
    private int rewalks;

    // menebang sambil jalan
    private boolean chopWalking;
    private boolean justArrived;
    private boolean settled;
    private boolean underSettled;
    private boolean walkingUnder;
    private BlockPos underCell;
    private BlockPos underFor;
    private BlockPos lastWork;
    private Block lastWorkBlock;
    private boolean lastWorkWasLog;
    private int workTicks;
    private int idleTicks;

    // pillar
    private final List<BlockPos> pillarCells = new ArrayList<>();
    private boolean pillarActive;
    private boolean pillarAbort;
    private int pillarFails;
    private int pillarPlaced;
    private int pillarPhase;
    private int pillarCycleTicks;
    private int pillarPause;
    private int pillarBaseY;
    private BlockPos pillarCell;

    // drop
    private ItemEntity dropTarget;
    private Vec3d dropAnchor = Vec3d.ZERO;
    private int dropTicks;
    private int arrivedTicks;

    // tanam
    private boolean plantWalking;
    private int placeAttempts;
    private int placeCooldown;

    /**
     * planRoute = true (mode area terkunci): area dipindai sekali, urutan pohon disusun sekali
     * (rute terdekat berantai dari posisi awal), lalu ditebang berurutan sampai habis.
     * Scan ulang hanya terjadi saat rute habis, untuk memastikan area benar-benar bersih.
     */
    public TreeChopTask(Supplier<AreaSelection> areaSupplier, boolean planRoute) {
        this.areaSupplier = areaSupplier;
        this.planRoute = planRoute;
    }

    // ---------------------------------------------------------------- Task

    @Override
    public String name() { return state.label; }

    @Override
    public void start(MinecraftClient mc) {
        age = 0;
        consecutiveFailures = 0;
        endReason = null;
        tree = null;
        targetLog = null;
        blacklist.clear();
        candidates.clear();
        pillarCells.clear();
        pillarActive = false;
        enter(State.CARI_POHON);
    }

    @Override
    public void stop(MinecraftClient mc) {
        walker.stop(mc);
        InputHelper.releaseAll(mc);
    }

    @Override
    public boolean isDone() { return state == State.SELESAI; }

    @Override
    public String endReason() { return endReason; }

    @Override
    public void tick(MinecraftClient mc) {
        if (state == State.SELESAI) return;
        age++;
        stateTicks++;
        if (stateTicks > timeoutFor(state)) {
            onTimeout(mc);
            return;
        }
        switch (state) {
            case CARI_POHON -> tickSearch(mc);
            case TEBANG -> tickChop(mc);
            case CLEAN_PILLAR -> tickClean(mc);
            case AMBIL_DROP -> tickDrops(mc);
            case TANAM_SAPLING -> tickPlant(mc);
            default -> { }
        }
    }

    // ---------------------------------------------------------------- helper state

    private void enter(State s) {
        state = s;
        stateTicks = 0;
        switch (s) {
            case CARI_POHON -> {
                scanning = false;
                scanCooldown = AutoChopConfig.productive ? 0 : 20;
            }
            case TEBANG -> {
                chopWalking = false;
                justArrived = false;
                settled = false;
                underSettled = false;
                walkingUnder = false;
                underCell = null;
                underFor = null;
                lastWork = null;
                workTicks = 0;
                idleTicks = 0;
                pillarActive = false;
                pillarAbort = false;
                pillarFails = 0;
                pillarCells.clear();
            }
            case AMBIL_DROP -> {
                dropTarget = null;
                dropTicks = 0;
                arrivedTicks = 0;
            }
            case TANAM_SAPLING -> {
                plantWalking = false;
                placeAttempts = 0;
                placeCooldown = 0;
            }
            default -> { }
        }
    }

    private int timeoutFor(State s) {
        return switch (s) {
            case CARI_POHON -> 6000;
            case TEBANG -> 4000;
            case AMBIL_DROP -> 1500;
            case TANAM_SAPLING -> 500;
            case CLEAN_PILLAR -> 1500;
            default -> Integer.MAX_VALUE;
        };
    }

    private void onTimeout(MinecraftClient mc) {
        walker.stop(mc);
        BlockBreaker.release(mc);
        fail();
        if (state == State.SELESAI) return;
        switch (state) {
            case CARI_POHON -> finish("Timeout saat mencari pohon");
            case TEBANG -> endChop(mc);
            case CLEAN_PILLAR -> {
                BlockBreaker.release(mc);
                pillarCells.clear();
                enter(State.AMBIL_DROP);
            }
            case AMBIL_DROP -> enter(State.TANAM_SAPLING);
            case TANAM_SAPLING -> finishTree();
            default -> { }
        }
    }

    private void fail() {
        if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            finish("Terlalu banyak kegagalan beruntun");
        }
    }

    private void success() {
        consecutiveFailures = 0;
    }

    private void finish(String reason) {
        endReason = reason;
        state = State.SELESAI;
    }

    private void finishTree() {
        if (tree != null) AutoChopStats.trees++;
        tree = null;
        targetLog = null;
        skippedLogs.clear();
        treeLogs.clear();
        ignoredDrops.clear();
        pillarCells.clear();
        enter(State.CARI_POHON);
    }

    // ---------------------------------------------------------------- blacklist

    private void blacklist(BlockPos p) {
        blacklist.put(p.asLong(), age + AutoChopConfig.blacklistTicks);
    }

    private boolean isBlacklisted(BlockPos p) {
        Long expire = blacklist.get(p.asLong());
        if (expire == null) return false;
        if (expire < age) {
            blacklist.remove(p.asLong());
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- CARI_POHON

    private boolean beginScan() {
        AreaSelection area = areaSupplier.get();
        scanMinX = area.minX();
        scanMinY = area.minY();
        scanMinZ = area.minZ();
        scanSX = area.maxX() - area.minX() + 1;
        scanSY = area.maxY() - area.minY() + 1;
        scanSZ = area.maxZ() - area.minZ() + 1;
        scanTotal = (long) scanSX * scanSY * scanSZ;
        if (scanTotal > MAX_SCAN_BLOCKS) {
            finish("Area terlalu besar, kecilkan radius");
            return false;
        }
        scanIndex = 0;
        candidates.clear();
        scanning = true;
        return true;
    }

    private void scanSome(ClientWorld w) {
        int budget = SCAN_BUDGET;
        while (budget-- > 0 && scanIndex < scanTotal) {
            long i = scanIndex++;
            int y = (int) (i % scanSY);
            i /= scanSY;
            int z = (int) (i % scanSZ);
            int x = (int) (i / scanSZ);
            scanPos.set(scanMinX + x, scanMinY + y, scanMinZ + z);
            if (w.getBlockState(scanPos).isIn(BlockTags.LOGS) && isBaseLog(w, scanPos)) {
                candidates.add(scanPos.toImmutable());
            }
        }
    }

    /** Susun urutan kunjungan sekali: tetangga terdekat berantai (zigzag per baris kalau terlalu banyak). */
    private void orderRoute(BlockPos start) {
        List<BlockPos> left = new ArrayList<>(candidates);
        candidates.clear();
        if (left.size() > 3000) {
            left.sort((a, b) -> {
                int ra = Math.floorDiv(a.getZ(), 16);
                int rb = Math.floorDiv(b.getZ(), 16);
                if (ra != rb) return Integer.compare(ra, rb);
                return (ra & 1) == 0 ? Integer.compare(a.getX(), b.getX()) : Integer.compare(b.getX(), a.getX());
            });
            candidates.addAll(left);
            return;
        }
        BlockPos cur = start;
        while (!left.isEmpty()) {
            int bi = 0;
            double bd = Double.MAX_VALUE;
            for (int i = 0; i < left.size(); i++) {
                BlockPos c = left.get(i);
                double dx = c.getX() - cur.getX();
                double dz = c.getZ() - cur.getZ();
                double d = dx * dx + dz * dz;
                if (d < bd) {
                    bd = d;
                    bi = i;
                }
            }
            cur = left.remove(bi);
            candidates.add(cur);
        }
    }

    private boolean isBaseLog(ClientWorld w, BlockPos pos) {
        if (!w.getBlockState(pos).isIn(BlockTags.LOGS)) return false;
        BlockState below = w.getBlockState(pos.down());
        if (below.isIn(BlockTags.LOGS) || !below.isIn(BlockTags.DIRT)) return false;
        return !isBlacklisted(pos);
    }

    /** Kandidat valid terdekat dari pemain; yang sudah tidak valid dibuang. */
    private BlockPos takeNearest(ClientWorld w, ClientPlayerEntity p) {
        BlockPos here = p.getBlockPos();
        AreaSelection area = areaSupplier.get();
        if (planRoute) {
            // ikuti rute yang sudah direncanakan: ambil yang berikutnya yang masih valid
            while (!candidates.isEmpty()) {
                BlockPos c = candidates.remove(0);
                if (isBaseLog(w, c) && area.contains(c)) return c;
            }
            return null;
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        Iterator<BlockPos> it = candidates.iterator();
        while (it.hasNext()) {
            BlockPos c = it.next();
            if (!isBaseLog(w, c) || !area.contains(c)) {
                it.remove();
                continue;
            }
            double d = c.getSquaredDistance(here);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        if (best != null) candidates.remove(best);
        return best;
    }

    private void tickSearch(MinecraftClient mc) {
        // mencari pohon = tidak menebang, tunggu sampai ada pohon yang mau ditebang
        InputHelper.releaseMovement(mc);
        BlockBreaker.release(mc);
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;

        if (scanCooldown > 0) {
            scanCooldown--;
            return;
        }

        if (scanning) {
            scanSome(w);
            if (scanIndex >= scanTotal) {
                scanning = false;
                if (candidates.isEmpty()) {
                    finish("Area bersih: tidak ada pohon tersisa (hanya chunk yang termuat)");
                } else if (planRoute) {
                    orderRoute(p.getBlockPos());
                }
            }
            return;
        }

        if (candidates.isEmpty()) {
            beginScan(); // daftar habis: scan ulang (kalau hasilnya kosong -> selesai)
            return;
        }

        int tries = 0;
        while (tries++ < 4) {
            BlockPos c = takeNearest(w, p);
            if (c == null) return; // daftar habis, tick depan scan ulang
            Tree t = TreeScanner.scan(w, c, AutoChopConfig.maxTreeLogs);
            if (t == null) {
                blacklist(c);
                continue;
            }
            tree = t;
            treeLogs.clear();
            for (BlockPos l : t.logs) treeLogs.add(l.asLong());
            candidates.removeIf(b -> treeLogs.contains(b.asLong()));
            skippedLogs.clear();
            rewalks = 0;
            targetLog = nextLog(w);
            if (targetLog == null) {
                tree = null;
                continue;
            }
            enter(State.TEBANG);
            return;
        }
    }

    // ---------------------------------------------------------------- JALAN (helper)

    private boolean inReach(ClientPlayerEntity p, BlockPos pos) {
        return p.getEyePos().distanceTo(pos.toCenterPos()) <= p.getBlockInteractionRange() - 0.3;
    }

    /** True kalau dari titik mata eye tidak ada block lain di antara mata dan target. */
    private boolean clearFrom(ClientWorld w, ClientPlayerEntity p, Vec3d eye, BlockPos target) {
        BlockHitResult hit = w.raycast(new RaycastContext(eye, target.toCenterPos(),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
        return hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(target);
    }

    private Set<Long> computeGoals(ClientWorld w, ClientPlayerEntity p, BlockPos target,
                                   boolean avoidColumn, boolean needLos) {
        NavGrid grid = new NavGrid(w);
        Set<Long> goals = new HashSet<>();
        double reach = p.getBlockInteractionRange();
        Vec3d center = target.toCenterPos();
        int r = (int) Math.ceil(reach) + 1;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r - 2; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos c = target.add(dx, dy, dz);
                    if (c.equals(target)) continue;
                    if (avoidColumn && c.getX() == target.getX() && c.getZ() == target.getZ()) continue;
                    Vec3d eye = new Vec3d(c.getX() + 0.5, c.getY() + 1.62, c.getZ() + 0.5);
                    if (eye.distanceTo(center) > reach - 0.5) continue;
                    if (!grid.valid(c)) continue;
                    // posisi yang pandangannya ke batang bersih (tanpa daun) lebih disukai
                    if (needLos && !clearFrom(w, p, eye, target)) continue;
                    goals.add(c.asLong());
                }
            }
        }
        return goals;
    }

    /** Target jalan = block kosong dekat batang yang dari situ target dalam jangkauan (bukan pusat log). */
    /** Posisi yang menempel batang (selisih paling banyak 1 blok di X dan Z) lebih diutamakan. */
    private Set<Long> nearFilter(Set<Long> goals, BlockPos target) {
        Set<Long> near = new HashSet<>();
        for (long l : goals) {
            BlockPos c = BlockPos.fromLong(l);
            if (Math.abs(c.getX() - target.getX()) <= 1 && Math.abs(c.getZ() - target.getZ()) <= 1) {
                near.add(l);
            }
        }
        return near.isEmpty() ? goals : near;
    }

    /** Mengembalikan false kalau tidak ada satu pun posisi berdiri yang menjangkau target. */
    private boolean startWalkTo(MinecraftClient mc, BlockPos target, boolean avoidColumn, boolean needLos) {
        ClientPlayerEntity p = mc.player;
        Set<Long> goals = needLos ? computeGoals(mc.world, p, target, avoidColumn, true) : new HashSet<>();
        if (goals.isEmpty()) {
            goals = computeGoals(mc.world, p, target, avoidColumn, false); // tidak ada yang bersih: terpaksa
        }
        if (needLos) goals = nearFilter(goals, target);
        walker.begin(goals, target.toCenterPos(), p.getBlockInteractionRange() + 2.0);
        return !goals.isEmpty();
    }

    private State afterChopState() {
        return pillarCells.isEmpty() ? State.AMBIL_DROP : State.CLEAN_PILLAR;
    }

    /** Selesai menebang pohon ini: bersihkan pijakan kalau ada, kalau tidak langsung ambil drop. */
    private void endChop(MinecraftClient mc) {
        leaveChop(mc);
        pillarActive = false;
        enter(afterChopState());
    }

    private void onWalkFail(MinecraftClient mc) {
        walker.stop(mc);
        BlockBreaker.release(mc);
        if (tree != null && tree.chopped == 0) {
            blacklist(tree.base); // pohon tak terjangkau: blacklist sementara
            tree = null;
            targetLog = null;
            treeLogs.clear();
            enter(State.CARI_POHON);
        } else {
            // bagian atas tak terjangkau: lewati sisa pohon
            pillarActive = false;
            enter(afterChopState());
        }
    }

    // ---------------------------------------------------------------- TEBANG

    private boolean isLog(ClientWorld w, BlockPos p) {
        return w.getBlockState(p).isIn(BlockTags.LOGS);
    }

    private BlockPos nextLog(ClientWorld w) {
        for (BlockPos l : tree.logs) {
            if (skippedLogs.contains(l.asLong())) continue;
            if (isLog(w, l)) return l;
        }
        return null;
    }

    private boolean ensureAxe(MinecraftClient mc, ClientPlayerEntity p) {
        if (InventoryHelper.isUsableAxe(p.getMainHandStack())) return true;
        int slot = InventoryHelper.findBestAxeSlot(p.getInventory());
        if (slot >= 0) {
            InventoryHelper.moveToHotbar(mc, p, slot);
        }
        return false; // dicek lagi tick berikutnya
    }

    private void skipLog() {
        if (targetLog != null) skippedLogs.add(targetLog.asLong());
        targetLog = null;
        lastWork = null;
        workTicks = 0;
        idleTicks = 0;
        chopWalking = false;
    }

    /** Berhenti menebang/jalan (tombol dilepas). */
    private void leaveChop(MinecraftClient mc) {
        walker.stop(mc);
        BlockBreaker.release(mc);
        if (mc.options != null) mc.options.useKey.setPressed(false);
        chopWalking = false;
        lastWork = null;
    }

    private boolean lineClear(ClientWorld w, ClientPlayerEntity p, BlockPos target) {
        return clearFrom(w, p, p.getEyePos(), target);
    }

    private static double horiz(ClientPlayerEntity p, BlockPos c) {
        return Math.hypot(p.getX() - (c.getX() + 0.5), p.getZ() - (c.getZ() + 0.5));
    }

    /**
     * Alat yang dipegang: cangkul untuk daun (kalau ada dan diizinkan), selain itu kapak.
     * Mengembalikan true kalau alat yang benar sudah dipegang (pergantian butuh 1 tick).
     */
    private boolean equipFor(MinecraftClient mc, ClientPlayerEntity p, boolean leafWork) {
        if (leafWork && AutoChopConfig.hoeForLeaves) {
            if (InventoryHelper.isUsableTool(p.getMainHandStack(), ItemTags.HOES)) return true;
            int slot = InventoryHelper.findBestToolSlot(p.getInventory(), ItemTags.HOES);
            if (slot >= 0) {
                InventoryHelper.moveToHotbar(mc, p, slot);
                return false;
            }
            // tidak ada cangkul: pakai kapak
        }
        return ensureAxe(mc, p);
    }

    /**
     * Block yang dipukul tick ini: batang target kalau terjangkau dan bersih; kalau tidak, batang lain
     * milik pohon ini yang terjangkau dan bersih (jadi menebang tetap jalan walau sedang mendekat).
     * Daun yang menghalangi langsung dihancurkan (dengan cangkul).
     */
    private BlockPos resolveWork(ClientWorld w, ClientPlayerEntity p) {
        BlockPos leafBlocker = null;
        if (inReach(p, targetLog)) {
            BlockHitResult hit = w.raycast(new RaycastContext(p.getEyePos(), targetLog.toCenterPos(),
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
            if (hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(targetLog)) {
                return targetLog;
            }
            BlockPos hp = hit.getBlockPos();
            BlockState hs = w.getBlockState(hp);
            if (hs.isIn(BlockTags.LOGS) && treeLogs.contains(hp.asLong())) {
                return hp; // batang lain milik pohon ini menghalangi: tebang dulu
            }
            if (hs.isIn(BlockTags.LEAVES)) {
                leafBlocker = hp;
            } else if (hs.getCollisionShape(w, hp).isEmpty()) {
                return hp; // rumput/tanaman menghalangi: tebas
            }
        }
        int checked = 0;
        for (BlockPos l : tree.logs) { // urut bawah -> atas
            if (checked >= 16) break;
            if (l.equals(targetLog) || !isLog(w, l) || !inReach(p, l)) continue;
            checked++;
            if (lineClear(w, p, l)) return l;
        }
        if (leafBlocker != null && AutoChopConfig.breakLeaves) return leafBlocker;
        return null;
    }

    /**
     * Setelah 2 batang bawah hancur: cari sel tepat di bawah batang yang tersisa (batang melayang),
     * tempat player bisa berdiri sambil terus menebang ke atas.
     */
    private void refreshUnder(ClientWorld w, ClientPlayerEntity p) {
        if (tree == null || targetLog == null) return;
        if (tree.chopped < 2 || targetLog.equals(underFor)) return;
        underFor = targetLog;
        underCell = null;
        underSettled = false;
        NavGrid grid = new NavGrid(w);
        double reach = p.getBlockInteractionRange();
        Vec3d tc = targetLog.toCenterPos();
        for (int dy = 2; dy <= 8; dy++) {
            BlockPos c = targetLog.down(dy);
            if (!grid.valid(c)) continue;
            Vec3d eye = new Vec3d(c.getX() + 0.5, c.getY() + 1.62, c.getZ() + 0.5);
            if (eye.distanceTo(tc) > reach - 0.5) continue;
            underCell = c;
            break;
        }
    }

    private void tickChop(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (tree == null) {
            leaveChop(mc);
            enter(State.CARI_POHON);
            return;
        }

        if (pillarActive) {
            tickPillar(mc);
            return;
        }

        // block yang tadi dipukul sudah hancur?
        if (lastWork != null && w.getBlockState(lastWork).getBlock() != lastWorkBlock) {
            if (lastWorkWasLog) {
                tree.chopped++;
                AutoChopStats.logs++;
                success();
            }
            lastWork = null;
            workTicks = 0;
            idleTicks = 0;
        }

        // target = batang paling bawah yang masih ada (bawah -> atas, sisanya melayang)
        if (targetLog == null || !isLog(w, targetLog)) {
            targetLog = nextLog(w);
            chopWalking = false;
            settled = false;
            if (targetLog == null) {
                endChop(mc);
                return;
            }
        }

        BlockPos work = resolveWork(w, p);
        boolean workIsLog = work != null && isLog(w, work);
        boolean workIsLeaf = work != null && !workIsLog && w.getBlockState(work).isIn(BlockTags.LEAVES);

        if (!equipFor(mc, p, workIsLeaf)) {
            InputHelper.releaseMovement(mc);
            BlockBreaker.release(mc);
            return;
        }

        refreshUnder(w, p);
        boolean nonLogWork = work != null && !workIsLog;
        boolean targetClear = work != null && work.equals(targetLog);
        // masuk ke bawah batang setelah 2 batang bawah hancur
        boolean wantUnder = underCell != null && !underSettled && horiz(p, underCell) > 0.9;
        // menempel batang: paling jauh sekitar 1 blok dari kolom batang
        boolean wantClose = targetClear && !settled && horiz(p, targetLog) > 1.8;
        boolean stay = nonLogWork || (targetClear && !wantUnder && !wantClose);

        if (!stay && justArrived) {
            // sudah sampai di titik tujuan tapi target tetap belum bisa dipukul
            if (++rewalks > MAX_REWALKS) {
                endChop(mc);
                return;
            }
        }
        justArrived = false;

        boolean walkerBusyWithLeaf = false;
        if (stay) {
            if (chopWalking) {
                walker.stop(mc);
                chopWalking = false;
            } else {
                InputHelper.releaseMovement(mc);
            }
        } else {
            // perlu mendekat/masuk ke bawah batang: jalan SAMBIL tetap menebang yang terjangkau
            if (chopWalking && walkingUnder != wantUnder) chopWalking = false;
            if (!chopWalking) {
                walkingUnder = wantUnder;
                boolean ok;
                if (wantUnder) {
                    Set<Long> g = new HashSet<>();
                    g.add(underCell.asLong());
                    walker.begin(g, targetLog.toCenterPos(), p.getBlockInteractionRange() + 2.0);
                    ok = true;
                } else {
                    ok = startWalkTo(mc, targetLog, false, true);
                }
                if (!ok) {
                    // tidak ada posisi berdiri yang menjangkau batang ini: pillar kalau diaktifkan
                    if (startPillar(mc, p, w)) return;
                    fail();
                    if (state != State.SELESAI) {
                        leaveChop(mc);
                        onWalkFail(mc);
                    }
                    return;
                }
                chopWalking = true;
            }
            Walker.Status s = walker.tick(mc, work != null);
            if (s == Walker.Status.ARRIVED) {
                walker.stop(mc);
                chopWalking = false;
                justArrived = true;
                if (walkingUnder) underSettled = true;
                else settled = true;
            } else if (s == Walker.Status.FAILED) {
                chopWalking = false;
                if (walkingUnder) {
                    underSettled = true; // tak bisa masuk ke bawah: lanjut menebang dari posisi biasa
                } else {
                    if (horiz(p, targetLog) <= 4.0 && startPillar(mc, p, w)) return;
                    fail();
                    if (state != State.SELESAI) {
                        leaveChop(mc);
                        onWalkFail(mc);
                    }
                    return;
                }
            }
            walkerBusyWithLeaf = walker.isClearing();
        }
        if (walkerBusyWithLeaf) return; // jalur terpaksa lewat daun: walker yang pegang kamera

        if (work == null) {
            BlockBreaker.release(mc); // belum ada yang terjangkau: jalan saja
            return;
        }

        if (lastWork == null || !lastWork.equals(work)) {
            lastWork = work;
            lastWorkBlock = w.getBlockState(work).getBlock();
            lastWorkWasLog = workIsLog;
            workTicks = 0;
            idleTicks = 0;
        }

        boolean mining = BlockBreaker.work(mc, p, work, workIsLog ? 3.0f : 14.0f);
        if (mining) {
            idleTicks = 0;
            workTicks++;
        } else {
            idleTicks++;
        }

        int limit = workIsLog ? AutoChopConfig.breakTimeoutTicks : 120;
        if (workTicks > limit || idleTicks > 80) {
            BlockBreaker.release(mc);
            if (workIsLog) {
                skippedLogs.add(work.asLong());
                if (work.equals(targetLog)) targetLog = null;
                lastWork = null;
                workTicks = 0;
                idleTicks = 0;
            } else {
                skipLog();
            }
            fail();
        }
    }

    // ---------------------------------------------------------------- PILLAR

    private boolean startPillar(MinecraftClient mc, ClientPlayerEntity p, ClientWorld w) {
        if (!AutoChopConfig.pillarEnabled || pillarAbort) return false;
        if (pillarCells.size() >= MAX_PILLAR) return false;
        if (!InventoryHelper.isPillarItem(p.getMainHandStack())
                && InventoryHelper.findPillarSlot(p.getInventory()) < 0) return false;
        if (p.isTouchingWater() || p.isInLava()) return false;
        walker.stop(mc);
        BlockBreaker.release(mc);
        chopWalking = false;
        pillarActive = true;
        pillarPlaced = 0;
        pillarPhase = 0;
        pillarCycleTicks = 0;
        return true;
    }

    private void pillarFail(MinecraftClient mc, boolean abortNow) {
        InputHelper.releaseMovement(mc);
        if (mc.options != null) mc.options.useKey.setPressed(false);
        pillarActive = false;
        if (abortNow || ++pillarFails >= 2) pillarAbort = true;
        fail();
    }

    /**
     * Satu putaran = pillarBlocks kali: menunduk, lompat, klik kanan di puncak lompatan
     * (blok terpasang di bawah kaki), mendarat, jeda singkat, ulangi.
     */
    private void tickPillar(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        GameOptions o = mc.options;
        BlockBreaker.release(mc);
        InputHelper.releaseMovement(mc);
        if (++pillarCycleTicks > 60) {
            pillarFail(mc, false);
            return;
        }
        if (p.isTouchingWater() || p.isInLava()) {
            pillarFail(mc, true);
            return;
        }

        // pegang blok pijakan
        if (!InventoryHelper.isPillarItem(p.getMainHandStack())) {
            o.useKey.setPressed(false);
            int slot = InventoryHelper.findPillarSlot(p.getInventory());
            if (slot < 0) {
                pillarFail(mc, true);
                return;
            }
            InventoryHelper.moveToHotbar(mc, p, slot);
            return;
        }

        // kamera menunduk (halus)
        SmoothCamera.aim(p, Float.NaN, 86.0f);

        if (pillarPhase == 0) {
            o.useKey.setPressed(false);
            if (!p.isOnGround() || p.getPitch() < 70.0f) return;
            BlockPos f = p.getBlockPos();
            BlockPos head = f.up(2);
            if (!w.getBlockState(head).getCollisionShape(w, head).isEmpty()) {
                pillarFail(mc, true); // kepala terhalang: tidak bisa lompat
                return;
            }
            pillarBaseY = f.getY();
            pillarCell = f;
            o.jumpKey.setPressed(true);
            pillarPhase = 1;
            return;
        }

        if (pillarPhase == 1) {
            BlockState st = w.getBlockState(pillarCell);
            if (!st.isAir() && !st.isReplaceable()) {
                o.useKey.setPressed(false);
                pillarCells.add(pillarCell);
                pillarPlaced++;
                pillarCycleTicks = 0;
                pillarPause = 1 + ThreadLocalRandom.current().nextInt(4);
                pillarPhase = 2;
                return;
            }
            // klik kanan hanya saat kaki sudah di atas sel target
            o.useKey.setPressed(p.getY() >= pillarBaseY + 1.0 - 0.02);
            return;
        }

        // fase 2: mendarat di atas blok baru
        o.useKey.setPressed(false);
        if (!p.isOnGround()) return;
        if (pillarPause-- > 0) return;
        if (pillarPlaced >= AutoChopConfig.pillarBlocks) {
            pillarActive = false;
            pillarFails = 0;
            return;
        }
        pillarPhase = 0;
        pillarCycleTicks = 0;
    }

    // ---------------------------------------------------------------- CLEAN_PILLAR

    /** Hancurkan pijakan dari yang paling atas (yang sedang diinjak) ke bawah. */
    private void tickClean(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        InputHelper.releaseMovement(mc);
        pillarCells.removeIf(c -> w.getBlockState(c).isAir());
        if (pillarCells.isEmpty()) {
            BlockBreaker.release(mc);
            enter(State.AMBIL_DROP);
            return;
        }
        if (!p.isOnGround()) {
            BlockBreaker.release(mc); // sedang jatuh ke blok di bawahnya
            return;
        }
        BlockPos top = null;
        for (BlockPos c : pillarCells) {
            if (top == null || c.getY() > top.getY()) top = c;
        }
        if (!inReach(p, top)) {
            BlockBreaker.release(mc);
            pillarCells.clear(); // tidak terjangkau: sisanya dibiarkan
            enter(State.AMBIL_DROP);
            return;
        }
        BlockState st = w.getBlockState(top);
        TagKey<Item> tag = st.isIn(BlockTags.SHOVEL_MINEABLE) ? ItemTags.SHOVELS
                : st.isIn(BlockTags.PICKAXE_MINEABLE) ? ItemTags.PICKAXES : null;
        if (tag != null && !InventoryHelper.isUsableTool(p.getMainHandStack(), tag)) {
            int slot = InventoryHelper.findBestToolSlot(p.getInventory(), tag);
            if (slot >= 0) {
                BlockBreaker.release(mc);
                InventoryHelper.moveToHotbar(mc, p, slot);
                return;
            }
        }
        BlockBreaker.work(mc, p, top, 6.0f);
    }

    // ---------------------------------------------------------------- AMBIL_DROP

    private static boolean isWanted(ItemStack s) {
        return (AutoChopConfig.pickLogs && s.isIn(ItemTags.LOGS))
                || (AutoChopConfig.pickSaplings && s.isIn(ItemTags.SAPLINGS))
                || (AutoChopConfig.pickSticks && s.isOf(Items.STICK))
                || (AutoChopConfig.pickApples && s.isOf(Items.APPLE))
                || (AutoChopConfig.pillarEnabled && InventoryHelper.isPillarItem(s));
    }

    private ItemEntity findDrop(ClientWorld w, ClientPlayerEntity p) {
        Box box = new Box(tree.base).expand(12.0);
        List<ItemEntity> items = w.getEntitiesByClass(ItemEntity.class, box,
                e -> !ignoredDrops.contains(e.getId()) && isWanted(e.getStack()));
        ItemEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (ItemEntity e : items) {
            double d = e.squaredDistanceTo(p);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    private Set<Long> dropGoals(ClientWorld w, ItemEntity it) {
        NavGrid grid = new NavGrid(w);
        Set<Long> goals = new HashSet<>();
        BlockPos c0 = it.getBlockPos();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -2; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos c = c0.add(dx, dy, dz);
                    if (grid.valid(c)) goals.add(c.asLong());
                }
            }
        }
        return goals;
    }

    private void beginDropWalk(ClientWorld w, ItemEntity it) {
        dropAnchor = new Vec3d(it.getX(), it.getY(), it.getZ());
        walker.begin(dropGoals(w, it), dropAnchor, 1.5);
    }

    private void giveUpDrop(MinecraftClient mc) {
        if (dropTarget != null) ignoredDrops.add(dropTarget.getId());
        dropTarget = null;
        walker.stop(mc);
    }

    private void tickDrops(MinecraftClient mc) {
        BlockBreaker.release(mc);
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (tree == null) {
            enter(State.CARI_POHON);
            return;
        }
        int wait = AutoChopConfig.productive ? 3 : 25; // beri waktu item muncul
        if (stateTicks < wait) {
            InputHelper.releaseMovement(mc);
            return;
        }

        if (dropTarget != null && dropTarget.isRemoved()) {
            dropTarget = null; // sudah terambil
            walker.stop(mc);
        }
        if (dropTarget == null) {
            ItemEntity next = findDrop(w, p);
            if (next == null) {
                walker.stop(mc);
                enter(State.TANAM_SAPLING);
                return;
            }
            dropTarget = next;
            dropTicks = 0;
            arrivedTicks = 0;
            beginDropWalk(w, next);
        } else {
            // item masih jatuh/terdorong: perbarui tujuan
            double mx = dropTarget.getX() - dropAnchor.x;
            double my = dropTarget.getY() - dropAnchor.y;
            double mz = dropTarget.getZ() - dropAnchor.z;
            if (mx * mx + my * my + mz * mz > 4.0) {
                beginDropWalk(w, dropTarget);
            }
        }

        dropTicks++;
        Walker.Status s = walker.tick(mc);
        if (s == Walker.Status.ARRIVED) {
            if (++arrivedTicks > 25) giveUpDrop(mc);
        } else if (s == Walker.Status.FAILED || dropTicks > 400) {
            giveUpDrop(mc);
        }
    }

    // ---------------------------------------------------------------- TANAM_SAPLING

    private static Item saplingFor(Block log) {
        Identifier id = Registries.BLOCK.getId(log);
        String path = id.getPath();
        String wood;
        if (path.endsWith("_log")) {
            wood = path.substring(0, path.length() - 4);
        } else if (path.endsWith("_wood")) {
            wood = path.substring(0, path.length() - 5);
        } else {
            return null;
        }
        String itemName = wood.equals("mangrove") ? "mangrove_propagule" : wood + "_sapling";
        Identifier sid = Identifier.of(id.getNamespace(), itemName);
        if (!Registries.ITEM.containsId(sid)) return null;
        return Registries.ITEM.get(sid);
    }

    private void tickPlant(MinecraftClient mc) {
        BlockBreaker.release(mc);
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (tree == null) {
            enter(State.CARI_POHON);
            return;
        }
        if (!AutoChopConfig.autoPlant) {
            walker.stop(mc);
            finishTree();
            return;
        }

        BlockPos spot = tree.base;
        BlockState st = w.getBlockState(spot);
        if (st.isIn(BlockTags.SAPLINGS)) {
            if (placeAttempts > 0) {
                AutoChopStats.saplings++;
                success();
            }
            walker.stop(mc);
            finishTree();
            return;
        }

        Item sap = saplingFor(tree.baseBlock);
        int slot = sap == null ? -1 : InventoryHelper.findItemSlot(p.getInventory(), sap);
        if (!st.isAir() || !w.getBlockState(spot.down()).isIn(BlockTags.DIRT) || slot < 0) {
            walker.stop(mc);
            finishTree();
            return;
        }

        Vec3d hit = new Vec3d(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
        boolean inWay = p.getBoundingBox().intersects(new Box(spot));
        double reach = p.getBlockInteractionRange();
        boolean ready = !inWay && p.getEyePos().distanceTo(hit) <= reach - 0.4 && p.isOnGround();

        if (!ready) {
            if (!plantWalking) {
                startWalkTo(mc, spot, true, false);
                plantWalking = true;
            }
            Walker.Status s = walker.tick(mc);
            if (s == Walker.Status.FAILED) {
                fail();
                walker.stop(mc);
                if (state != State.SELESAI) finishTree();
            } else if (s == Walker.Status.ARRIVED) {
                plantWalking = false;
            }
            return;
        }

        if (plantWalking) {
            walker.stop(mc);
            plantWalking = false;
        }
        InputHelper.releaseMovement(mc);

        if (!p.getMainHandStack().isOf(sap)) {
            InventoryHelper.moveToHotbar(mc, p, slot);
            return;
        }
        SmoothCamera.aimAt(p, hit);
        if (!SmoothCamera.aligned(p, 5.0f)) return;
        if (placeCooldown > 0) {
            placeCooldown--;
            return;
        }
        if (placeAttempts >= 4) {
            finishTree();
            return;
        }
        placeAttempts++;
        placeCooldown = AutoChopConfig.productive ? 3 : 6;
        BlockHitResult bhr = new BlockHitResult(hit, Direction.UP, spot.down(), false);
        mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, bhr);
        p.swingHand(Hand.MAIN_HAND);
    }
}
