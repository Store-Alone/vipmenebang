package com.example.autochop.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

public final class BlockBreaker {
    private BlockBreaker() {}

    /**
     * Arahkan kamera (halus) ke block, lalu TAHAN tombol serang (seperti pemain asli).
     * Tombol hanya ditahan kalau crosshair memang sedang tepat di block itu, jadi block lain
     * (daun, dll) tidak ikut hancur. Kecepatan menghancurkan = vanilla.
     * Mengembalikan true kalau tick ini tombol ditahan pada block yang dituju.
     */
    public static boolean work(MinecraftClient mc, ClientPlayerEntity p, BlockPos pos, float tolerance) {
        SmoothCamera.aimAt(p, pos.toCenterPos());
        boolean onTarget = mc.crosshairTarget instanceof BlockHitResult bhr
                && bhr.getType() == HitResult.Type.BLOCK
                && bhr.getBlockPos().equals(pos);
        if (mc.options != null) mc.options.attackKey.setPressed(onTarget);
        return onTarget;
    }

    /** Lepas tombol serang. */
    public static void release(MinecraftClient mc) {
        if (mc != null && mc.options != null) mc.options.attackKey.setPressed(false);
    }
}
