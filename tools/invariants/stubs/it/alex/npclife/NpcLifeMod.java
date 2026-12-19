package it.alex.npclife;

/** STUB headless: solo LOGGER (usato da CampRegistry/TradeRegistry.load). */
public final class NpcLifeMod {
    private NpcLifeMod() {}

    public static final class StubLogger {
        public void info(String message, Object... args) {}
        public void warn(String message, Object... args) {}
    }

    public static final StubLogger LOGGER = new StubLogger();
}
