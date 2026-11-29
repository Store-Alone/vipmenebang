package com.example.autochop.path;

import com.example.autochop.AutoChopConfig;
import com.example.autochop.util.BlockBreaker;
import com.example.autochop.util.InventoryHelper;
import com.example.autochop.util.InputHelper;
import com.example.autochop.util.SmoothCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Mengikuti jalur lewat tombol input. Arah hadap ditentukan lewat SmoothCamera (halus per frame),
 * daun yang menghalangi langkah berikutnya dihancurkan dulu.
 */
public final class PathFollower {
    private List<BlockPos> path = List.of();
    private int index;
    private boolean clearing;
    private int clearTicks;

    public void setPath(List<BlockPos> p, BlockPos feet) {
        path = p;
        index = (!p.isEmpty() && p.get(0).equals(feet)) ? 1 : 0;
        clearTicks = 0;
    }

    public void clear() {
        path = List.of();
        index = 0;
        clearing = false;
        clearTicks = 0;
    }

    public boolean hasPath() { return !path.isEmpty(); }

    public boolean isFinished() { return index >= path.size(); }

    /** True selama tick terakhir dipakai untuk menghancurkan daun penghalang. */
    public boolean isClearing() { return clearing; }

    /** True kalau salah satu dari 3 node di depan sudah tidak valid (terhalang). */
    public boolean nextBlocked(NavGrid grid) {
        int end = Math.min(path.size(), index + 3);
        for (int j = index; j < end; j++) {
            if (!grid.valid(path.get(j))) return true;
        }
        return false;
    }

    public void tick(MinecraftClient mc, ClientPlayerEntity p) {
        tick(mc, p, false);
    }

    public void tick(MinecraftClient mc, ClientPlayerEntity p, boolean keepLook) {
        BlockPos feet = p.getBlockPos();
        advance(p, feet);
        clearing = false;
        if (isFinished()) {
            InputHelper.releaseMovement(mc);
            return;
        }

        BlockPos t = path.get(index);

        // 1) daun di jalan (hanya kalau tidak ada jalur lain): berhenti, hancurkan, lanjut
        if (AutoChopConfig.breakLeaves && mc.world != null) {
            BlockPos ob = leafObstacle(mc.world, p, feet, t);
            if (ob != null) {
                InputHelper.releaseMovement(mc);
                clearing = true;
                if (AutoChopConfig.hoeForLeaves && !p.getMainHandStack().isIn(ItemTags.HOES)) {
                    int hs = InventoryHelper.findBestToolSlot(p.getInventory(), ItemTags.HOES);
                    if (hs >= 0) {
                        InventoryHelper.moveToHotbar(mc, p, hs); // ganti ke cangkul dulu
                        return;
                    }
                }
                BlockBreaker.work(mc, p, ob, 14.0f);
                if (++clearTicks > 120) {
                    BlockBreaker.release(mc);
                    clear(); // tak bisa dihancurkan: minta Walker cari jalur baru
                }
                return;
            }
        }
        clearTicks = 0;
        BlockBreaker.release(mc);

        // 2) arah jalan
        double dx = t.getX() + 0.5 - p.getX();
        double dz = t.getZ() + 0.5 - p.getZ();
        double horiz = Math.hypot(dx, dz);

        boolean forward;
        boolean back = false;
        boolean left = false;
        boolean right = false;
        float yawErr = 0.0f;

        if (keepLook) {
            // kamera dipakai untuk menebang: gerak lewat tombol relatif terhadap arah hadap sekarang
            forward = false;
            if (horiz > 0.12) {
                double yr = Math.toRadians(p.getYaw());
                double fx = -Math.sin(yr);
                double fz = Math.cos(yr);
                double rx = -Math.cos(yr);
                double rz = -Math.sin(yr);
                double fc = (dx * fx + dz * fz) / horiz;
                double rc = (dx * rx + dz * rz) / horiz;
                forward = fc > 0.35;
                back = fc < -0.35;
                right = rc > 0.35;
                left = rc < -0.35;
            }
        } else {
            if (horiz > 0.12) {
                SmoothCamera.aim(p, SmoothCamera.yawTo(dx, dz), 8.0f);
            } else {
                SmoothCamera.aim(p, Float.NaN, 8.0f);
            }
            yawErr = SmoothCamera.yawError(p);
            forward = horiz > 0.12 && yawErr < 40.0f;
        }

        boolean jump = false;
        if (p.isTouchingWater()) {
            jump = t.getY() >= feet.getY();
        } else if (t.getY() > feet.getY() && p.isOnGround() && horiz < 1.6) {
            jump = true; // lompat hanya kalau node berikutnya lebih tinggi
        }

        boolean sprint = !keepLook && AutoChopConfig.productive
                && forward && !jump && yawErr < 10.0f
                && p.isOnGround() && !p.isTouchingWater()
                && path.size() - index > 3
                && p.getHungerManager().getFoodLevel() > 6;

        GameOptions o = mc.options;
        o.forwardKey.setPressed(forward);
        o.jumpKey.setPressed(jump);
        o.backKey.setPressed(back);
        o.leftKey.setPressed(left);
        o.rightKey.setPressed(right);
        o.sneakKey.setPressed(false);
        o.sprintKey.setPressed(sprint);
    }

    /** Daun pertama yang menghalangi langkah ke node t (badan, kepala, ruang lompat, sudut diagonal). */
    private BlockPos leafObstacle(ClientWorld w, ClientPlayerEntity p, BlockPos feet, BlockPos t) {
        List<BlockPos> cells = new ArrayList<>(8);
        cells.add(t);
        cells.add(t.up());
        if (t.getY() > feet.getY()) cells.add(feet.up(2));
        int dx = t.getX() - feet.getX();
        int dz = t.getZ() - feet.getZ();
        if (dx != 0 && dz != 0) {
            cells.add(feet.add(dx, 0, 0));
            cells.add(feet.add(dx, 1, 0));
            cells.add(feet.add(0, 0, dz));
            cells.add(feet.add(0, 1, dz));
        }
        double reach = p.getBlockInteractionRange() - 0.5;
        for (BlockPos c : cells) {
            if (w.getBlockState(c).isIn(BlockTags.LEAVES)
                    && p.getEyePos().distanceTo(c.toCenterPos()) < reach) {
                return c;
            }
        }
        return null;
    }

    private void advance(ClientPlayerEntity p, BlockPos feet) {
        // lewati node yang sudah dicapai (dekat pusat block)
        while (index < path.size()) {
            BlockPos t = path.get(index);
            double dx = t.getX() + 0.5 - p.getX();
            double dz = t.getZ() + 0.5 - p.getZ();
            boolean flat = index == 0 || t.getY() == path.get(index - 1).getY();
            double radius = flat ? 0.5 : 0.35;
            boolean center = Math.hypot(dx, dz) < radius && Math.abs(p.getY() - t.getY()) < 1.2;
            boolean landed = index > 0
                    && t.getY() < path.get(index - 1).getY()
                    && feet.equals(t)
                    && (p.isOnGround() || p.isTouchingWater());
            if (center || landed) {
                index++;
            } else {
                break;
            }
        }
        // kalau sudah berada di node yang lebih jauh (mis. terdorong), loncat ke sana
        for (int j = Math.min(path.size() - 1, index + 2); j > index; j--) {
            if (path.get(j).equals(feet)) {
                index = j + 1;
                break;
            }
        }
    }
}
