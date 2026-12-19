package net.minecraft.core;

import java.util.Objects;

/** STUB headless: posizione intera immutabile con equals/hashCode/distSqr. */
public class BlockPos {
    private final int x, y, z;

    public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
    public BlockPos immutable() { return this; }

    public double distSqr(BlockPos other) {
        double dx = x - other.x, dy = y - other.y, dz = z - other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    @Override public boolean equals(Object o) {
        return o instanceof BlockPos p && x == p.x && y == p.y && z == p.z;
    }
    @Override public int hashCode() { return Objects.hash(x, y, z); }
    @Override public String toString() { return "BlockPos{" + x + "," + y + "," + z + "}"; }
}
