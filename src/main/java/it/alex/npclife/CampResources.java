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
 *    alberelli, affioramento di pietra/carbone/ferro, minuscolo stagno),
 *    solo su aria libera sopra erba/terra, solo chunk gia' caricati,
 *    mai su costruzioni o blocchi artificiali, con tetto di blocchi.
 * Vale per ogni risorsa naturale essenziale presente e futura: aggiungerla
 * qui quando entra nel gioco.
 */
public final class CampResources {
    private CampResources() {}

    private static final int SCAN_RADIUS = 24;
    private static final int SEED_MIN_DIST = 6;
    private static final int SEED_MAX_DIST = 14;
    private static final int MAX_SEEDED_BLOCKS = 28;

    /** Punteggio risorse intorno a un sito candidato (solo chunk caricati). */
    public static int resourceScore(ServerLevel level, BlockPos center) {
        Counts c = scan(level, center);
        int score = 0;
        if (c.water > 0) score += 3;
        if (c.logs >= 4) score += 3; else if (c.logs > 0) score += 1;
        if (c.food > 0) score += 2;
        if (c.herbs > 0) score += 2;
        if (c.stone > 0) score += 1;
        if (c.coal > 0) score += 1;
        if (c.iron > 0) score += 1;
        return score;
    }

    /** Semina controllata delle risorse essenziali mancanti alla fondazione. */
    public static void ensureEssentialResources(ServerLevel level, BlockPos center) {
        Counts c = scan(level, center);
        int[] budget = {MAX_SEEDED_BLOCKS};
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
        if (c.stone == 0 || c.coal == 0 || c.iron == 0) {
            seedOutcrop(level, center, budget, c);
        }
        if (c.water == 0) {
            seedPond(level, center, budget);
        }
        int seeded = MAX_SEEDED_BLOCKS - budget[0];
        if (seeded > 0) {
            NpcLifeMod.LOGGER.info(
                    "NPC Life: risorse essenziali garantite vicino al campo {} ({} blocchi seminati)",
                    center.toShortString(), seeded);
        }
    }

    private static final class Counts {
        int water, logs, food, herbs, stone, coal, iron;
    }

    private static Counts scan(ServerLevel level, BlockPos center) {
        Counts c = new Counts();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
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
                    net.minecraft.world.level.block.Block block = state.getBlock();
                    if (block == Blocks.WATER) c.water++;
                    else if (block == NpcLifeItems.MEDICINAL_HERB_BLOCK) c.herbs++;
                    else if (block == Blocks.SWEET_BERRY_BUSH || block == Blocks.WHEAT
                            || block == Blocks.CARROTS || block == Blocks.POTATOES
                            || block == Blocks.BEETROOTS || block == Blocks.MELON
                            || block == Blocks.PUMPKIN) c.food++;
                    else if (block == Blocks.STONE || block == Blocks.COBBLESTONE
                            || block == Blocks.ANDESITE || block == Blocks.DIORITE
                            || block == Blocks.GRANITE) c.stone++;
                    else if (block == Blocks.COAL_ORE || block == Blocks.DEEPSLATE_COAL_ORE) c.coal++;
                    else if (block == Blocks.IRON_ORE || block == Blocks.DEEPSLATE_IRON_ORE) c.iron++;
                    else if (state.is(BlockTags.LOGS)) c.logs++;
                }
                // Early-exit a soglie saturate (score+ensure): risultato identico.
                if (c.water > 0 && c.logs >= 4 && c.food >= 2 && c.herbs >= 4
                        && c.stone > 0 && c.coal > 0 && c.iron > 0) return c;
            }
        }
        return c;
    }

    /** Posto libero per seminare: aria sopra erba/terra, chunk caricato, anello 6–14. */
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
        if (!level.getBlockState(pos).isAir()) return null;
        return pos;
    }

    private static void seedPlants(ServerLevel level, BlockPos center, int[] budget,
                                   int wanted, BlockState plant) {
        int placed = 0;
        for (int attempt = 0; attempt < 40 && placed < wanted && budget[0] > 0; attempt++) {
            BlockPos pos = seedSpot(level, center, attempt + placed * 7);
            if (pos == null) continue;
            if (plant.canSurvive(level, pos)) {
                level.setBlock(pos, plant, 3);
                placed++;
                budget[0]--;
            }
        }
    }

    /** Piccolo affioramento roccioso: pietra con carbone e un ferro accessibili. */
    private static void seedOutcrop(ServerLevel level, BlockPos center, int[] budget, Counts c) {
        for (int attempt = 0; attempt < 40 && budget[0] >= 4; attempt++) {
            BlockPos base = seedSpot(level, center, attempt + 13);
            if (base == null) continue;
            BlockState[] blocks = {
                    Blocks.STONE.defaultBlockState(),
                    c.coal == 0 ? Blocks.COAL_ORE.defaultBlockState() : Blocks.STONE.defaultBlockState(),
                    c.iron == 0 ? Blocks.IRON_ORE.defaultBlockState() : Blocks.STONE.defaultBlockState(),
                    Blocks.STONE.defaultBlockState()};
            int[][] offsets = {{0, 0, 0}, {1, 0, 0}, {0, 0, 1}, {0, 1, 0}};
            boolean ok = true;
            for (int[] o : offsets) {
                BlockPos p = base.offset(o[0], o[1], o[2]);
                if (!level.hasChunk(p.getX() >> 4, p.getZ() >> 4)
                        || !level.getBlockState(p).isAir()) { ok = false; break; }
            }
            if (!ok) continue;
            for (int i = 0; i < offsets.length; i++) {
                level.setBlock(base.offset(offsets[i][0], offsets[i][1], offsets[i][2]), blocks[i], 3);
                budget[0]--;
            }
            return;
        }
    }

    /** Minuscolo stagno 2×2 solo su prato piatto libero: acqua per campi futuri. */
    private static void seedPond(ServerLevel level, BlockPos center, int[] budget) {
        for (int attempt = 0; attempt < 40 && budget[0] >= 4; attempt++) {
            BlockPos base = seedSpot(level, center, attempt + 29);
            if (base == null) continue;
            boolean ok = true;
            for (int dx = 0; dx <= 1 && ok; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos p = base.offset(dx, 0, dz);
                    if (!level.hasChunk(p.getX() >> 4, p.getZ() >> 4)
                            || !level.getBlockState(p).isAir()
                            || !level.getBlockState(p.below()).is(Blocks.GRASS_BLOCK)) {
                        ok = false;
                        break;
                    }
                }
            }
            if (!ok) continue;
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos p = base.offset(dx, 0, dz);
                    level.setBlock(p.below(), Blocks.DIRT.defaultBlockState(), 3);
                    level.setBlock(p, Blocks.WATER.defaultBlockState(), 3);
                    budget[0]--;
                }
            }
            return;
        }
    }
}
