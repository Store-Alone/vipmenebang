package com.example.autochop.mixin;

import com.example.autochop.util.SmoothCamera;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hook tiap frame render (bukan tiap tick) untuk kamera halus. */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void autochop$smoothCamera(boolean tick, CallbackInfo ci) {
        SmoothCamera.frame((MinecraftClient) (Object) this);
    }
}
