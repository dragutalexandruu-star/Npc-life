package it.alex.npclife;

import it.alex.npclife.items.MedicinalHerbBlock;
import it.alex.npclife.items.NpcLifeItems;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Garanzia risorse essenziali (regola Alex, 18/12/2026): nessun campo o
 * villaggio condannato perche' una risorsa chiave non craftabile e'
 * introvabile vicino. Due leve:
 * 1) scelta del sito: tra i punti idonei si preferisce quello con piu'
 *    risorse vere intorno (acqua, legno, cibo, erbe, pietra/minerali);
 * 2) semina controllata alla fondazione: cio' che manca entro ~14 blocchi
 *    viene seminato in piccola quantita' (erbe medicinali, bacche,
 *    alberelli, affioramento di pietra/carbone/ferro),
 *    sopra erba/terra naturale, solo chunk gia' caricati,
 *    mai su costruzioni o blocchi artificiali, con tetto di blocchi.
 *    Come per la costruzione del campo, la cella di semina puo' contenere
 *    piante sostituibili naturali (erba alta/bassa, fiori, arbusti):
 *    vengono rimosse prima di seminare, altrimenti in un prato la semina
 *    falliva tutti i tentativi perche' la superficie MOTION_BLOCKING punta
 *    proprio alla cella occupata dalla pianta (stesso bug del campo).
 *    Per pietra/carbone/ferro la garanzia conta solo blocchi minabili
 *    esposti entro 16 blocchi; sotto soglia (8/2/2) viene seminato un
 *    affioramento naturale completo fuori dal recinto.
 * Vale per ogni risorsa naturale essenziale presente e futura: aggiungerla
 * qui quando entra nel gioco.
 */
public final class CampResources {
    private CampResources() {}

    private static final int SCAN_RADIUS = 24;
    private static final int SEED_MIN_DIST = 9;
    private static final int SEED_MAX_DIST = 14;
    private static final int MAX_SEEDED_BLOCKS = 28;
    // Garanzia minerali: solo blocchi minabili ESPOSTI entro 16 blocchi
    // (pietra sepolta o granito/andesite/diorite non danno cobblestone e
    // non fanno partire la progressione: non contano). Soglie = quanto
    // semina l'affioramento: 8 stone (piccone di pietra + margine),
    // 2 carbone, 2 ferro.
    private static final int MINEABLE_SCAN_RADIUS = 16;
    private static final int GUARANTEED_STONE = 8;
    private static final int GUARANTEED_COAL = 2;
    private static final int GUARANTEED_IRON = 2;

    /** Punteggio risorse intorno a un sito candidato (solo chunk caricati). */
    public static int resourceScore(ServerLevel level, BlockPos center) {
        Counts c = scan(level, center);
        int score = 0;
        if (c.water > 0) score += 3;
        if (c.logs >= 4) score += 3; else if (c.logs > 0) score += 1;
        if (c.food > 0) score += 2;
        if (c.herbs > 0) score += 2;
        // Solo minabili esposti entro 16: 3 stone esposte = piccone possibile.
        if (c.stone >= 3) score += 1;
        if (c.coal > 0) score += 1;
        if (c.iron > 0) score += 1;
        return score;
    }

    /** Semina controllata delle risorse essenziali mancanti alla fondazione. */
    public static void ensureEssentialResources(ServerLevel level, BlockPos center) {
        Counts c = scan(level, center);
        int[] budget = {MAX_SEEDED_BLOCKS};
        // Affioramento per primo: footprint piu' grande e progressione
        // critica; le piante seminate dopo evitano le sue celle da sole.
        if (c.stone < GUARANTEED_STONE || c.coal < GUARANTEED_COAL
                || c.iron < GUARANTEED_IRON) {
            seedOutcrop(level, center, budget);
        }
        if (c.herbs < 4) {
            seedPlants(level, center, budget, 7,
                    NpcLifeItems.MEDICINAL_HERB_BLOCK.defaultBlockState()
                            .setValue(MedicinalHerbBlock.AGE, MedicinalHerbBlock.MAX_AGE));
        }
        if (c.food < 2) {
            seedPlants(level, center, budget, 3,
                    Blocks.SWEET_BERRY_BUSH.defaultBlockState());
        }
        if (c.logs < 4) {
            seedPlants(level, center, budget, 4,
                    Blocks.OAK_SAPLING.defaultBlockState());
        }
        // Niente pozze aperte seminate (playtest: trappola senza senso).
        // L'acqua del campo e' contenuta (calderone nel recinto); il sito
        // viene scelto vicino ad acqua vera dal punteggio risorse.
        int seeded = MAX_SEEDED_BLOCKS - budget[0];
        if (seeded > 0) {
            NpcLifeMod.LOGGER.info(
                    "NPC Life: risorse essenziali garantite vicino al campo {} ({} blocchi seminati)",
                    center.toShortString(), seeded);
        }
    }

    private static final class Counts {
        int water, logs, food, herbs;
        /** Solo minabili esposti entro 16 blocchi (vedi scanExposedMineables). */
        int stone, coal, iron;
    }

    private static Counts scan(ServerLevel level, BlockPos center) {
        Counts c = new Counts();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        outer:
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx += 2) {
            for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz += 2) {
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                if (!level.hasChunk(x >> 4, z >> 4)) continue; // mai generare/caricare
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                for (int dy = -6; dy <= 4; dy++) {
                    pos.set(x, y + dy, z);
                    BlockState state = level.getBlockState(pos);
                    // Identita' di blocco prima del tag: stesse categorie,
                    // niente catene is() per i blocchi comuni (terra/erba/aria).
                    // Pietra/carbone/ferro NON si contano qui: sepolti o in
                    // varianti non utili (granito ecc.) non garantiscono nulla.
                    net.minecraft.world.level.block.Block block = state.getBlock();
                    if (block == Blocks.WATER) c.water++;
                    else if (block == NpcLifeItems.MEDICINAL_HERB_BLOCK) c.herbs++;
                    else if (block == Blocks.SWEET_BERRY_BUSH || block == Blocks.WHEAT
                            || block == Blocks.CARROTS || block == Blocks.POTATOES
                            || block == Blocks.BEETROOTS || block == Blocks.MELON
                            || block == Blocks.PUMPKIN) c.food++;
                    else if (state.is(BlockTags.LOGS)) c.logs++;
                }
                // Early-exit a soglie saturate: risultato identico.
                if (c.water > 0 && c.logs >= 4 && c.food >= 2 && c.herbs >= 4) break outer;
            }
        }
        scanExposedMineables(level, center, c);
        return c;
    }

    /**
     * Conta solo pietra/carbone/ferro davvero minabili vicino al campo:
     * entro 16 blocchi in orizzontale, nello strato superficiale della
     * colonna ed ESPOSTI (almeno una faccia verso aria o pianta
     * sostituibile: parete di roccia, affioramento, bordo di scavo).
     * Pietra sepolta sotto terra, granito/andesite/diorite (non danno
     * cobblestone per gli attrezzi di pietra) e cobblestone di strutture
     * non contano come garanzia. Conteggio cappato alle soglie garantite.
     */
    private static void scanExposedMineables(ServerLevel level, BlockPos center, Counts c) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dx = -MINEABLE_SCAN_RADIUS; dx <= MINEABLE_SCAN_RADIUS; dx++) {
            for (int dz = -MINEABLE_SCAN_RADIUS; dz <= MINEABLE_SCAN_RADIUS; dz++) {
                if (dx * dx + dz * dz > MINEABLE_SCAN_RADIUS * MINEABLE_SCAN_RADIUS) continue;
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                if (!level.hasChunk(x >> 4, z >> 4)) continue; // mai generare/caricare
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                for (int dy = -6; dy <= 4; dy++) {
                    pos.set(x, y + dy, z);
                    net.minecraft.world.level.block.Block block =
                            level.getBlockState(pos).getBlock();
                    boolean stone = block == Blocks.STONE || block == Blocks.DEEPSLATE;
                    boolean coal = block == Blocks.COAL_ORE
                            || block == Blocks.DEEPSLATE_COAL_ORE;
                    boolean iron = block == Blocks.IRON_ORE
                            || block == Blocks.DEEPSLATE_IRON_ORE;
                    if (!stone && !coal && !iron) continue;
                    if (stone && c.stone >= GUARANTEED_STONE) continue;
                    if (coal && c.coal >= GUARANTEED_COAL) continue;
                    if (iron && c.iron >= GUARANTEED_IRON) continue;
                    if (!isExposed(level, pos)) continue;
                    if (stone) c.stone++;
                    else if (coal) c.coal++;
                    else c.iron++;
                }
                if (c.stone >= GUARANTEED_STONE && c.coal >= GUARANTEED_COAL
                        && c.iron >= GUARANTEED_IRON) return;
            }
        }
    }

    /** Esposto = una faccia verso aria o pianta sostituibile, chunk caricati. */
    private static boolean isExposed(ServerLevel level, BlockPos pos) {
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] d : dirs) {
            BlockPos neighbor = pos.offset(d[0], d[1], d[2]);
            if (!level.hasChunkAt(neighbor)) continue;
            BlockState state = level.getBlockState(neighbor);
            if (state.isAir() || CampManager.isClearablePlant(state)) return true;
        }
        return false;
    }

    /**
     * Posto per seminare: erba/terra naturale sotto, cella libera o con
     * pianta sostituibile naturale (da rimuovere), spazio sopra libero o
     * sostituibile (metà alta di erba/fiori alti), chunk caricato,
     * anello 9-14. Mai costruzioni, coltivazioni, fluidi o block entity:
     * l'allowlist e' la stessa della costruzione del campo.
     */
    private static BlockPos seedSpot(ServerLevel level, BlockPos center, int attempt) {
        double angle = (attempt * 2.39996) % (Math.PI * 2); // spirale dorata: sparso ma deterministico
        int dist = SEED_MIN_DIST + (attempt % (SEED_MAX_DIST - SEED_MIN_DIST + 1));
        int x = center.getX() + (int) Math.round(Math.cos(angle) * dist);
        int z = center.getZ() + (int) Math.round(Math.sin(angle) * dist);
        if (!level.hasChunk(x >> 4, z >> 4)) return null;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (Math.abs(y - center.getY()) > 4) return null;
        BlockPos pos = new BlockPos(x, y, z);
        BlockState ground = level.getBlockState(pos.below());
        if (!ground.is(Blocks.GRASS_BLOCK) && !ground.is(Blocks.DIRT)
                && !ground.is(Blocks.COARSE_DIRT) && !ground.is(Blocks.PODZOL)) return null;
        if (!isFreeOrClearable(level, pos) || !isFreeOrClearable(level, pos.above())) return null;
        return pos;
    }

    /** Cella aria o pianta sostituibile naturale rimovibile (mai artificiale). */
    private static boolean isFreeOrClearable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return state.isAir() || CampManager.isClearablePlant(state);
    }

    /** Rimuove la pianta sostituibile in cella, se presente (mai altro). */
    private static void clearIfClearable(ServerLevel level, BlockPos pos) {
        if (level.hasChunkAt(pos) && CampManager.isClearablePlant(level.getBlockState(pos))) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void seedPlants(ServerLevel level, BlockPos center, int[] budget,
                                   int wanted, BlockState plant) {
        int placed = 0;
        for (int attempt = 0; attempt < 40 && placed < wanted && budget[0] > 0; attempt++) {
            BlockPos pos = seedSpot(level, center, attempt + placed * 7);
            if (pos == null) continue;
            if (plant.canSurvive(level, pos)) {
                // Via erba/fiori sostituibili (anche la metà alta sopra),
                // poi la pianta seminata occupa la cella preparata.
                clearIfClearable(level, pos.above());
                clearIfClearable(level, pos);
                level.setBlock(pos, plant, 3);
                placed++;
                budget[0]--;
            }
        }
    }

    /**
     * Affioramento roccioso naturale a montagnola (3x3 irregolare, 3 livelli):
     * 8 stone + 2 coal ore + 2 iron ore, tutti esposti e minabili, fuori dal
     * recinto. Prima erano 4 blocchi con al massimo 2 cobblestone ricavabili:
     * nemmeno un piccone di pietra (ne servono 3), garanzia finta.
     * Celle libere o con piante sostituibili (rimosse), celle a terra solo
     * su supporto naturale pieno: mai sopra o dentro costruzioni del player.
     */
    private static void seedOutcrop(ServerLevel level, BlockPos center, int[] budget) {
        // {dx, dy, dz, tipo} tipo: 0=stone, 1=coal ore, 2=iron ore.
        int[][] shape = {
                {0, 0, 0, 0}, {1, 0, 0, 1}, {2, 0, 0, 0},
                {0, 0, 1, 0}, {1, 0, 1, 2}, {2, 0, 1, 0},
                {1, 0, 2, 0},
                {0, 1, 0, 0}, {1, 1, 0, 0}, {1, 1, 1, 1}, {2, 1, 1, 2},
                {1, 2, 0, 0}};
        if (budget[0] < shape.length) return; // mai affioramento sotto soglia
        for (int attempt = 0; attempt < 40; attempt++) {
            BlockPos base = seedSpot(level, center, attempt + 13);
            if (base == null) continue;
            boolean ok = true;
            for (int[] o : shape) {
                BlockPos cell = base.offset(o[0], o[1], o[2]);
                // Fuori dal recinto (raggio 7) con almeno un blocco di margine.
                long distX = cell.getX() - center.getX();
                long distZ = cell.getZ() - center.getZ();
                if (distX * distX + distZ * distZ < 64) { ok = false; break; }
                // Cella aria o pianta sostituibile (erba alta inclusa):
                // prima richiedeva aria libera e in prato non seminava mai.
                if (!isFreeOrClearable(level, cell)) { ok = false; break; }
                // Le celle a terra devono poggiare su supporto naturale
                // pieno: niente pietre sospese sul bordo di una buca e
                // niente affioramento sopra costruzioni del giocatore.
                // (Le celle sopra poggiano sui blocchi dell'affioramento.)
                if (o[1] == 0 && !CampManager.isNaturalSupport(
                        level.getBlockState(cell.below()))) { ok = false; break; }
            }
            if (!ok) continue;
            // Pulizia vegetazione sostituibile nelle celle e subito sopra
            // (meta' alte di erba/fiori alti), poi la montagnola.
            for (int[] o : shape) {
                BlockPos cell = base.offset(o[0], o[1], o[2]);
                clearIfClearable(level, cell.above());
                clearIfClearable(level, cell);
            }
            for (int[] o : shape) {
                BlockState block = o[3] == 1 ? Blocks.COAL_ORE.defaultBlockState()
                        : o[3] == 2 ? Blocks.IRON_ORE.defaultBlockState()
                        : Blocks.STONE.defaultBlockState();
                level.setBlock(base.offset(o[0], o[1], o[2]), block, 3);
                budget[0]--;
            }
            return;
        }
        NpcLifeMod.LOGGER.warn(
                "NPC Life: nessun posto sicuro per l'affioramento vicino al campo {}",
                center.toShortString());
    }

}
