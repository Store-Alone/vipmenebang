package com.example.autochop;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;

/**
 * Area kotak sejajar sumbu X/Z dunia: pusat +- radiusX / radiusZ.
 * Tinggi: dari BELOW blok di bawah sampai ABOVE blok di atas pusat.
 * Objek ini immutable: area "terkunci" cukup menyimpan satu instance.
 */
public final class AreaSelection {
    public static final int BELOW = 32;
    public static final int ABOVE = 64;

    private final int minX, maxX, minY, maxY, minZ, maxZ;
    private final BlockPos center;

    private AreaSelection(BlockPos center, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        this.center = center;
        this.minX = minX;
        this.maxX = maxX;
        this.minY = minY;
        this.maxY = maxY;
        this.minZ = minZ;
        this.maxZ = maxZ;
    }

    /** Area persegi panjang di sekitar titik c: X = c +- rx, Z = c +- rz. */
    public static AreaSelection square(BlockPos c, ClientWorld w, int rx, int rz) {
        int bottom = w.getBottomY();
        int top = bottom + w.getHeight() - 1;
        int mnY = Math.max(bottom, c.getY() - BELOW);
        int mxY = Math.min(top, c.getY() + ABOVE);
        return new AreaSelection(c, c.getX() - rx, c.getX() + rx, mnY, mxY, c.getZ() - rz, c.getZ() + rz);
    }

    public boolean contains(BlockPos p) {
        return p.getX() >= minX && p.getX() <= maxX
                && p.getZ() >= minZ && p.getZ() <= maxZ
                && p.getY() >= minY && p.getY() <= maxY;
    }

    public BlockPos center() { return center; }

    public int minX() { return minX; }
    public int maxX() { return maxX; }
    public int minY() { return minY; }
    public int maxY() { return maxY; }
    public int minZ() { return minZ; }
    public int maxZ() { return maxZ; }

    public String describe() {
        return "X " + minX + ".." + maxX + ", Z " + minZ + ".." + maxZ
                + ", Y " + minY + ".." + maxY;
    }
}
