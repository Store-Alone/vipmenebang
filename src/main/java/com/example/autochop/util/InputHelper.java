package com.example.autochop.util;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;

public final class InputHelper {
    private InputHelper() {}

    public static void releaseMovement(MinecraftClient mc) {
        GameOptions o = mc.options;
        if (o == null) return;
        o.forwardKey.setPressed(false);
        o.backKey.setPressed(false);
        o.leftKey.setPressed(false);
        o.rightKey.setPressed(false);
        o.jumpKey.setPressed(false);
        o.sneakKey.setPressed(false);
        o.sprintKey.setPressed(false);
    }

    public static void releaseAll(MinecraftClient mc) {
        releaseMovement(mc);
        GameOptions o = mc.options;
        if (o == null) return;
        o.attackKey.setPressed(false);
        o.useKey.setPressed(false);
    }
}
