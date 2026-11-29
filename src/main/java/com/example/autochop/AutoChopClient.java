package com.example.autochop;

import com.example.autochop.gui.AutoChopScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class AutoChopClient implements ClientModInitializer {
    public static final String MOD_ID = "autochop";

    private static KeyBinding toggleKey;
    private static KeyBinding guiKey;
    private static KeyBinding panicKey;

    @Override
    public void onInitializeClient() {
        AutoChopConfig.load();

        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));

        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autochop.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, category));
        guiKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autochop.gui", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, category));
        panicKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autochop.panic", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_END, category));

        ClientTickEvents.END_CLIENT_TICK.register(AutoChopClient::onTick);
        ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> AutoChopBot.INSTANCE.stop(client, "Terputus dari server", false));
    }

    private static void onTick(MinecraftClient mc) {
        AutoChopBot bot = AutoChopBot.INSTANCE;
        while (panicKey.wasPressed()) {
            bot.panic(mc);
        }
        while (toggleKey.wasPressed()) {
            if (mc.currentScreen == null) bot.toggle(mc);
        }
        while (guiKey.wasPressed()) {
            if (mc.currentScreen == null && mc.player != null) {
                mc.setScreen(new AutoChopScreen());
            }
        }
        bot.tick(mc);
    }
}
