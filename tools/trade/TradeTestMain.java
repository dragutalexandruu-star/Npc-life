import it.alex.npclife.trade.BiomeSpecialty;
import it.alex.npclife.trade.TradeOpportunity;
import it.alex.npclife.trade.TradePricing;

import java.util.List;
import java.util.Map;

/**
 * Verifica headless del package trade (logica pura, solo JDK).
 * Eseguire con tools/trade/run_trade_tests.sh. Esce con codice != 0
 * (AssertionError) al primo controllo fallito; stampa anche l'esempio
 * numerico taiga <-> plains usato nel report.
 */
public final class TradeTestMain {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FALLITO: " + msg);
    }

    private static void near(double actual, double expected, double eps, String msg) {
        check(Double.isFinite(actual) && Math.abs(actual - expected) <= eps,
                msg + " (atteso ~" + expected + ", ottenuto " + actual + ")");
    }

    public static void main(String[] args) {
        var taiga = BiomeSpecialty.profileFor(BiomeSpecialty.Territory.TAIGA);
        var plains = BiomeSpecialty.profileFor(BiomeSpecialty.Territory.PLAINS);
        var desert = BiomeSpecialty.profileFor(BiomeSpecialty.Territory.DESERT);

        // --- Mappa bioma -> territorio ---
        check(BiomeSpecialty.territoryForBiomeId("minecraft:taiga")
                == BiomeSpecialty.Territory.TAIGA, "taiga");
        check(BiomeSpecialty.territoryForBiomeId("snowy_plains")
                == BiomeSpecialty.Territory.SNOW, "snowy_plains -> SNOW");
        check(BiomeSpecialty.territoryForBiomeId("minecraft:windswept_hills")
                == BiomeSpecialty.Territory.MOUNTAIN, "windswept_hills -> MOUNTAIN");
        check(BiomeSpecialty.territoryForBiomeId("minecraft:ocean")
                == BiomeSpecialty.Territory.COAST, "ocean -> COAST");
        check(BiomeSpecialty.territoryForBiomeId(null)
                == BiomeSpecialty.Territory.UNKNOWN, "null -> UNKNOWN");
        check(BiomeSpecialty.territoryForBiomeId("minecraft:nether_wastes")
                == BiomeSpecialty.Territory.UNKNOWN, "nether -> UNKNOWN (neutro)");

        // --- Ogni merce di ogni profilo ha prezzo base e pacco coerenti ---
        for (var p : BiomeSpecialty.allProfiles().values()) {
            for (String id : p.abundant()) {
                check(TradePricing.isKnownGood(id), "prezzo noto per abbondante " + id);
                check(!p.desired().contains(id), id + " non in entrambe le liste di " + p.territory());
            }
            for (String id : p.desired()) {
                check(TradePricing.isKnownGood(id), "prezzo noto per desiderata " + id);
            }
        }

        // --- Fattori di scarsita' ---
        near(BiomeSpecialty.scarcityFactor(taiga, "spruce_log"), 0.60, 1e-9, "abete in taiga abbondante");
        near(BiomeSpecialty.scarcityFactor(plains, "minecraft:spruce_log"), 1.70, 1e-9, "abete in pianura desiderato");
        near(BiomeSpecialty.scarcityFactor(plains, "minecraft:diamond"), 1.0, 1e-9, "merce neutra = 1");
        near(BiomeSpecialty.scarcityFactor(null, null), 1.0, 1e-9, "null = 1");

        // --- Prezzi locali taiga <-> plains ---
        near(TradePricing.localUnitPrice(taiga, "minecraft:spruce_log"), 0.30, 1e-9, "abete locale taiga");
        near(TradePricing.localUnitPrice(plains, "minecraft:spruce_log"), 0.85, 1e-9, "abete locale plains");
        near(TradePricing.localUnitPrice(plains, "minecraft:wheat"), 0.15, 1e-9, "grano locale plains");
        near(TradePricing.localUnitPrice(taiga, "minecraft:wheat"), 0.425, 1e-9, "grano locale taiga");

        // --- Distanza: monotona, asintotica, mai assurda ---
        near(TradePricing.distanceFactor(0), 1.0, 1e-9, "distanza 0 = 1");
        check(TradePricing.distanceFactor(1000) > 1.16
                && TradePricing.distanceFactor(1000) < 1.26, "1000 blocchi ~1.21");
        check(TradePricing.distanceFactor(1_000_000) <= 1.75, "tetto premio distanza 1.75");
        check(TradePricing.distanceFactor(Double.NaN) == 1.0, "NaN distanza -> 1");
        check(TradePricing.distanceFactor(-500) == 1.0, "distanza negativa -> 1");
        check(TradePricing.transportCostPerUnit(1_000_000)
                <= TradePricing.MAX_TRANSPORT_PER_UNIT, "tetto costo trasporto");

        // --- Cap moltiplicatore e input manomessi: mai NaN/infiniti/overflow ---
        double capped = TradePricing.unitPrice(0.5, 100.0, 1_000_000);
        near(capped, 2.0, 1e-9, "moltiplicatore ancorato a 4x base");
        check(Double.isFinite(TradePricing.unitPrice(Double.NaN, Double.NaN, Double.NaN)),
                "input NaN -> prezzo finito");
        check(Double.isFinite(TradePricing.unitPrice(Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)), "input infiniti -> prezzo finito");
        check(TradePricing.unitPrice(1e9, 1e9, 1e9) <= TradePricing.MAX_UNIT_PRICE,
                "tetto prezzo unitario");
        check(TradePricing.bundleEmeralds(1e9, Integer.MAX_VALUE)
                <= TradePricing.MAX_BUNDLE_EMERALDS, "tetto pacco smeraldi, niente overflow");
        check(TradePricing.bundleEmeralds(Double.NaN, 4) == 1, "pacco NaN -> 1");

        // --- Esempio numerico: rotta a 1000 blocchi taiga <-> plains ---
        double d = 1000;
        double spruceBuy = TradePricing.acquisitionUnitPrice(taiga, "minecraft:spruce_log");
        double spruceSell = TradePricing.deliveredUnitPrice(plains, "minecraft:spruce_log", d);
        double spruceProfit = TradePricing.profitPerUnit(taiga, plains, "minecraft:spruce_log", d);
        near(spruceBuy, 0.27, 1e-9, "acquisto abete taiga (ingrosso)");
        check(spruceSell > 0.98 && spruceSell < 1.08, "vendita abete plains a 1000 blocchi ~1.03: " + spruceSell);
        check(spruceProfit > 0.68 && spruceProfit < 0.80, "profitto abete/unita' ~0.74: " + spruceProfit);
        double wheatProfit = TradePricing.profitPerUnit(plains, taiga, "minecraft:wheat", d);
        check(wheatProfit > 0.32 && wheatProfit < 0.40, "profitto grano/unita' ~0.36: " + wheatProfit);
        // Direzione sbagliata: comprare dove e' caro per vendere dove e' abbondante perde.
        check(TradePricing.profitPerUnit(plains, taiga, "minecraft:spruce_log", d) < 0,
                "abete plains->taiga in perdita");
        check(TradePricing.barterRatio("minecraft:spruce_log", plains, "minecraft:wheat", d) > 5,
                "1 abete vale >5 grano in pianura");

        // --- Opportunita': surplus A = deficit B ---
        var campoTaiga = TradeOpportunity.Settlement.of("Campo Taiga", taiga,
                Map.of("minecraft:spruce_log", 160, "minecraft:sweet_berries", 80,
                        "minecraft:wheat", 4));
        var campoPlains = TradeOpportunity.Settlement.of("Campo Pianura", plains,
                Map.of("minecraft:wheat", 200, "minecraft:potato", 120,
                        "minecraft:spruce_log", 2));
        List<TradeOpportunity.Opportunity> andata =
                TradeOpportunity.evaluate(campoTaiga, campoPlains, d);
        check(!andata.isEmpty(), "rotte taiga->plains esistono");
        check(andata.get(0).itemId().equals("minecraft:spruce_log"),
                "migliore rotta taiga->plains = abete, ottenuto " + andata.get(0).itemId());
        // surplus abete = 160-32=128, deficit plains = 64-2=62 -> pacchi da 4 = 60
        check(andata.get(0).quantity() == 60,
                "quantita' min(surplus,deficit) a pacchi = 60, ottenuto " + andata.get(0).quantity());
        check(andata.get(0).totalProfit() > 40, "profitto viaggio abete > 40 smeraldi frazionari");

        List<TradeOpportunity.Opportunity> coppia =
                TradeOpportunity.evaluatePair(campoTaiga, campoPlains, d);
        check(coppia.stream().anyMatch(o -> o.itemId().equals("minecraft:wheat")
                && o.fromName().equals("Campo Pianura")), "ritorno plains->taiga col grano presente");
        for (int i = 1; i < coppia.size(); i++) {
            check(coppia.get(i - 1).score() >= coppia.get(i).score(), "ordinate per score");
        }
        for (var o : coppia) {
            check(o.profitPerUnit() >= TradeOpportunity.MIN_PROFIT_PER_UNIT,
                    "solo rotte sopra soglia profitto");
            check(o.quantity() <= TradeOpportunity.MAX_UNITS_PER_TRIP, "tetto quantita' viaggio");
        }

        // Nessun surplus/deficit -> nessuna rotta (niente commercio dal nulla).
        var vuoto1 = TradeOpportunity.Settlement.of("Vuoto1", taiga, Map.of());
        var pienoDeserto = TradeOpportunity.Settlement.of("Deserto", desert,
                Map.of("minecraft:sand", 500, "minecraft:cactus", 500));
        check(TradeOpportunity.evaluate(vuoto1, pienoDeserto, d).isEmpty(),
                "senza surplus nessuna rotta");
        check(TradeOpportunity.evaluate(null, null, d).isEmpty(), "null -> lista vuota");
        // Scorte manomesse enormi/negative non rompono ne' traboccano.
        var manomesso = TradeOpportunity.Settlement.of("Manomesso", taiga,
                Map.of("minecraft:spruce_log", Integer.MAX_VALUE, "minecraft:wheat", -50));
        check(manomesso.stockOf("minecraft:spruce_log")
                <= TradeOpportunity.MAX_STOCK_CONSIDERED, "scorte clampate");
        check(manomesso.stockOf("minecraft:wheat") == 0, "scorte negative -> 0");
        check(TradeOpportunity.best(manomesso, campoPlains, d) != null,
                "best() con scorte manomesse resta finito");

        // --- Stampa esempio per il report ---
        System.out.printf("%nEsempio taiga <-> plains, distanza %.0f blocchi (fattore distanza %.3f)%n",
                d, TradePricing.distanceFactor(d));
        System.out.printf("Abete taiga->plains: acquisto %.4f, vendita %.4f, trasporto %.4f, "
                        + "profitto/unita' %.4f, pacco x%d vendita %d smeraldi%n",
                spruceBuy, spruceSell, TradePricing.transportCostPerUnit(d), spruceProfit,
                TradePricing.bundleSize("minecraft:spruce_log"),
                TradePricing.bundleEmeralds(spruceSell, TradePricing.bundleSize("minecraft:spruce_log")));
        System.out.printf("Grano plains->taiga: acquisto %.4f, vendita %.4f, profitto/unita' %.4f%n",
                TradePricing.acquisitionUnitPrice(plains, "minecraft:wheat"),
                TradePricing.deliveredUnitPrice(taiga, "minecraft:wheat", d), wheatProfit);
        for (var o : coppia) {
            System.out.printf("  %s -> %s: %s x%d, profitto totale %.2f, margine %.0f%%%n",
                    o.fromName(), o.toName(), o.itemId(), o.quantity(),
                    o.totalProfit(), o.marginRatio() * 100);
        }
        System.out.println("\nOK: " + checks + " controlli superati.");
    }
}
