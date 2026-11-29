package com.example.autochop.task;

import net.minecraft.client.MinecraftClient;

public interface Task {
    String name();

    void start(MinecraftClient mc);

    void tick(MinecraftClient mc);

    boolean isDone();

    /** Dipanggil saat task dihentikan; harus melepas semua input. */
    default void stop(MinecraftClient mc) {}

    /** Alasan selesai (untuk pesan ke player), boleh null. */
    default String endReason() { return null; }
}
