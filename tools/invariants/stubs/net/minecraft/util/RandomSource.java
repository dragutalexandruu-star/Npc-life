package net.minecraft.util;

import java.util.Random;

/**
 * STUB headless: stessa superficie usata dalle classi reali (nextInt(bound),
 * nextDouble, create/create(seed)). Sotto c'e' java.util.Random: i test che
 * dipendono da un seme verificano determinismo (stesso seme = stesso esito),
 * non i valori esatti del RNG Mojang.
 */
public interface RandomSource {
    int nextInt(int bound);
    double nextDouble();

    static RandomSource create() { return wrap(new Random()); }
    static RandomSource create(long seed) { return wrap(new Random(seed)); }

    private static RandomSource wrap(Random random) {
        return new RandomSource() {
            @Override public int nextInt(int bound) { return random.nextInt(bound); }
            @Override public double nextDouble() { return random.nextDouble(); }
        };
    }
}
