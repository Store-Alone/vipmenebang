package com.example.autochop;

public final class AutoChopStats {
    private AutoChopStats() {}

    public static int logs;
    public static int trees;
    public static int saplings;
    public static long startMs;

    public static void reset() {
        logs = 0;
        trees = 0;
        saplings = 0;
        startMs = System.currentTimeMillis();
    }
}
