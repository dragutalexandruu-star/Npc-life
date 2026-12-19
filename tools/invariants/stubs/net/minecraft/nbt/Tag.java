package net.minecraft.nbt;

/**
 * STUB per test headless (tools/invariants): replica solo la superficie API
 * usata dalle classi reali compilate qui, con la semantica vanilla rilevante
 * (default 0/""/false per chiavi assenti o di tipo sbagliato). NON e' codice
 * di gioco e non deve mai finire nel jar della mod.
 */
public interface Tag {
    byte TAG_END = 0;
    byte TAG_BYTE = 1;
    byte TAG_SHORT = 2;
    byte TAG_INT = 3;
    byte TAG_LONG = 4;
    byte TAG_FLOAT = 5;
    byte TAG_DOUBLE = 6;
    byte TAG_BYTE_ARRAY = 7;
    byte TAG_STRING = 8;
    byte TAG_LIST = 9;
    byte TAG_COMPOUND = 10;
    byte TAG_INT_ARRAY = 11;
    byte TAG_LONG_ARRAY = 12;

    byte getId();
}
