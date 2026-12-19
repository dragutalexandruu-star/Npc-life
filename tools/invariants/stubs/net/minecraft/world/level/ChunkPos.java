package net.minecraft.world.level;

/** STUB headless: packing chunk come vanilla (x basso, z alto). */
public class ChunkPos {
    public static long asLong(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }
}
