package com.example.autochop.safety;

import com.example.autochop.AutoChopConfig;
import com.example.autochop.util.InputHelper;
import com.example.autochop.util.InventoryHelper;
import com.example.autochop.util.SmoothCamera;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Hand;

/**
 * Lapar (<= ambang) -> makan terus tanpa jeda sampai kenyang (20) atau makanan habis,
 * lalu langsung kembali menebang. Selama makan kamera menengadah supaya klik kanan
 * tidak mengenai block yang bisa diinteraksi.
 */
public final class AutoEat {
    private static final int FULL = 20;

    private boolean eating;
    private int ticks;
    private int idle;
    private int failures;
    private int cooldown;

    /** true kalau sedang makan (task utama harus jeda tick ini). */
    public boolean tick(MinecraftClient mc, ClientPlayerEntity p) {
        if (!AutoChopConfig.autoEat) {
            if (eating) reset(mc);
            return false;
        }
        if (cooldown > 0) cooldown--;
        int food = p.getHungerManager().getFoodLevel();

        if (!eating) {
            if (cooldown > 0 || food > AutoChopConfig.eatBelowFood) return false;
            if (InventoryHelper.findFoodSlot(p.getInventory()) < 0) {
                cooldown = 200; // tidak ada makanan; coba lagi nanti
                return false;
            }
            eating = true;
            ticks = 0;
            idle = 0;
            failures = 0;
        }

        ticks++;
        if (food >= FULL || ticks > 800 || failures >= 3) {
            finish(mc, 40);
            return false; // kenyang: lanjut tebang di tick yang sama
        }

        InputHelper.releaseMovement(mc);
        SmoothCamera.aim(p, Float.NaN, -70.0f);

        if (!InventoryHelper.isGoodFood(p.getMainHandStack())) {
            int slot = InventoryHelper.findFoodSlot(p.getInventory());
            if (slot < 0) {
                finish(mc, 200); // makanan habis
                return false;
            }
            InventoryHelper.moveToHotbar(mc, p, slot);
            return true;
        }

        if (SmoothCamera.pitchError(p) > 25.0f) {
            mc.options.useKey.setPressed(false);
            return true; // tunggu kamera menengadah
        }

        if (p.isUsingItem()) {
            mc.options.useKey.setPressed(true);
            idle = 0;
            return true;
        }

        // tidak sedang makan: mulai item berikutnya langsung
        if (++idle > 4) {
            failures++;
            idle = 0;
        }
        mc.options.useKey.setPressed(false);
        if (mc.interactionManager != null) {
            mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        }
        mc.options.useKey.setPressed(true);
        return true;
    }

    private void finish(MinecraftClient mc, int nextCooldown) {
        eating = false;
        ticks = 0;
        cooldown = nextCooldown;
        if (mc.options != null) {
            mc.options.useKey.setPressed(false);
        }
    }

    public void reset(MinecraftClient mc) {
        eating = false;
        ticks = 0;
        idle = 0;
        failures = 0;
        cooldown = 0;
        if (mc.options != null) {
            mc.options.useKey.setPressed(false);
        }
    }
}
