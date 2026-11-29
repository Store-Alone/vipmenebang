package com.example.autochop.util;

import com.example.autochop.AutoChopConfig;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Kamera halus. Logika bot hanya menentukan SASARAN (yaw/pitch); putaran sebenarnya dilakukan
 * tiap FRAME render (dipanggil dari mixin) dengan peredam kritis (smooth damp), jadi gerakannya
 * tetap mulus di FPS berapa pun dan tidak patah per-tick (20x/detik).
 */
public final class SmoothCamera {
    private SmoothCamera() {}

    private static final float MAX_SPEED = 540.0f; // derajat / detik
    private static final float MOUSE_SCALE = 0.15f; // 1 unit "mouse" = 0,15 derajat

    private static final class Axis {
        float vel;

        /** Mengembalikan perubahan sudut untuk frame ini. err = sasaran - sekarang. */
        float step(float err, float smoothTime, float dt) {
            float omega = 2.0f / smoothTime;
            float x = omega * dt;
            float k = 1.0f / (1.0f + x + 0.48f * x * x + 0.235f * x * x * x);
            float maxChange = MAX_SPEED * smoothTime;
            float change = MathHelper.clamp(-err, -maxChange, maxChange);
            float target = -change;
            float temp = (vel + omega * change) * dt;
            vel = (vel - omega * temp) * k;
            float out = target + (change + temp) * k;
            // jangan melewati sasaran
            if ((err > 0.0f) == (out > err)) {
                out = err;
                vel = 0.0f;
            }
            return out;
        }
    }

    private static final Axis YAW = new Axis();
    private static final Axis PITCH = new Axis();

    private static boolean active;
    private static float targetYaw;
    private static float targetPitch;
    private static long lastNs;

    /** Set sasaran. Beri NaN pada yaw/pitch untuk mempertahankan sasaran sebelumnya. */
    public static void aim(ClientPlayerEntity p, float yaw, float pitch) {
        if (!active) {
            targetYaw = p.getYaw();
            targetPitch = p.getPitch();
            YAW.vel = 0.0f;
            PITCH.vel = 0.0f;
            lastNs = 0L;
            active = true;
        }
        if (!Float.isNaN(yaw)) targetYaw = yaw;
        if (!Float.isNaN(pitch)) targetPitch = MathHelper.clamp(pitch, -90.0f, 90.0f);
    }

    public static void aimAt(ClientPlayerEntity p, Vec3d point) {
        Vec3d eye = p.getEyePos();
        double dx = point.x - eye.x;
        double dy = point.y - eye.y;
        double dz = point.z - eye.z;
        double hz = Math.sqrt(dx * dx + dz * dz);
        float yaw = hz > 0.05 ? yawTo(dx, dz) : Float.NaN;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, hz));
        aim(p, yaw, pitch);
    }

    public static float yawTo(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
    }

    public static float yawError(ClientPlayerEntity p) {
        return Math.abs(MathHelper.wrapDegrees(targetYaw - p.getYaw()));
    }

    public static float pitchError(ClientPlayerEntity p) {
        return Math.abs(targetPitch - p.getPitch());
    }

    public static boolean aligned(ClientPlayerEntity p, float tolerance) {
        return yawError(p) < tolerance && pitchError(p) < tolerance;
    }

    public static void release() {
        active = false;
        YAW.vel = 0.0f;
        PITCH.vel = 0.0f;
        lastNs = 0L;
    }

    /** Dipanggil tiap frame render dari MinecraftClientMixin. */
    public static void frame(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        long now = System.nanoTime();
        if (!active || p == null || mc.currentScreen != null) {
            lastNs = 0L;
            YAW.vel = 0.0f;
            PITCH.vel = 0.0f;
            return;
        }
        if (lastNs == 0L) {
            lastNs = now;
            return;
        }
        float dt = (now - lastNs) / 1.0e9f;
        lastNs = now;
        if (dt <= 0.0f) return;
        dt = Math.min(dt, 0.05f);

        float st = Math.max(0.03f, AutoChopConfig.cameraSmoothSeconds());
        float dYaw = YAW.step(MathHelper.wrapDegrees(targetYaw - p.getYaw()), st, dt);
        float dPitch = PITCH.step(targetPitch - p.getPitch(), st, dt);
        if (dYaw == 0.0f && dPitch == 0.0f) return;

        // changeLookDirection = jalur yang sama dengan mouse: yaw/pitch dan nilai interpolasi
        // sebelumnya digeser bersamaan, sehingga kamera langsung halus tanpa tertinggal.
        p.changeLookDirection(dYaw / MOUSE_SCALE, dPitch / MOUSE_SCALE);
    }
}
