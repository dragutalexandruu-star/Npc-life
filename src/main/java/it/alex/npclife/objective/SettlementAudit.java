package it.alex.npclife.objective;

import java.util.Map;

/**
 * Fotografia dell'insediamento: cosa c'e' davvero (persone, letti, scorte
 * in cassa e inventari, strutture, dimensioni). Base del motore obiettivi:
 * prima inventario, poi decisione di cosa manca. Puro, testabile.
 */
public record SettlementAudit(int population, int adults, int bedsClaimed,
        int bedsPlaced, int food, int wood, int stone, int iron, int wool,
        int toolsStonePlus, int houses, int chests, int benches,
        boolean fenceClosed, boolean gateKnown, int radius) {

    public Map<String, Double> metrics() {
        return Map.of(
                "beds", (double) Math.max(bedsClaimed, Math.min(bedsPlaced, population)),
                "population", (double) Math.max(1, population),
                "food", (double) food, "wood", (double) wood,
                "stone", (double) stone, "tools", (double) toolsStonePlus,
                "house", houses > 0 ? 1.0 : 0.0);
    }

    public String summary() {
        return "pop=" + population + " adulti=" + adults
                + " letti=" + bedsClaimed + "/" + bedsPlaced
                + " cibo=" + food + " legno=" + wood + " pietra=" + stone
                + " ferro=" + iron + " lana=" + wool
                + " utensiliPietra+=" + toolsStonePlus
                + " case=" + houses + " casse=" + chests + " banchi=" + benches
                + " recinto=" + (fenceClosed ? "chiuso" : "aperto?")
                + " cancello=" + (gateKnown ? "noto" : "?")
                + " raggio=" + radius;
    }
}
