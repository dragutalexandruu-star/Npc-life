package it.alex.npclife;

import it.alex.npclife.brain.SpatialMemory;
import it.alex.npclife.culture.CultureProfile;
import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.objective.LeaderBoard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Registro persistente degli accampamenti (salvato col mondo, data/npclife_camps.dat).
 * Serve a: non generare campi troppo vicini tra loro, sapere quali sono stati
 * scoperti dal player (e quando per ultimo, per l'area attiva) e quali chunk
 * stiamo tenendo caricati NOI (proprieta' dei forceload, separata da quelli
 * messi dal player con /forceload).
 *
 * Compatibilita' NBT v1: tag senza "LastDiscovered" ricade sulla creazione
 * (se scoperto), tag senza "OwnedForcedChunks" ricostruisce la proprieta'
 * dai vecchi campi forced (3x3 intorno al centro, come faceva la v1).
 * Compatibilita' v2 (pre-generazione): tag senza "Pregenerated" = campo da
 * esplorazione (false), senza "PregenAttempts"/"PregenExhaustedForTarget"
 * = nessun tentativo ancora. Un downgrade a v2 ignora i tag nuovi: i campi
 * pre-generati restano semplici campi non scoperti (vita in pausa finche'
 * il player non li trova), nessun dato perso.
 *
 * Sessione pre-generazione a budget tempo (vedi PREGEN.md): fase, cursore
 * deterministico, secondi di budget consumati, pausa manuale/watchdog e
 * totale chunk richiesti sono persistiti qui e salvati spesso (ogni ~30s
 * e a ogni stop/fine fase). Chiusura o crash: si riprende dal cursore,
 * senza rigenerare da capo e senza azzerare il budget. Tag assenti
 * (mondi vecchi) = sessione mai partita: fase campi, budget pieno.
 */
public class CampRegistry extends SavedData {
    /** Tetto rigido campi registrati: oltre, niente nuove fondazioni. */
    public static final int MAX_REGISTERED_CAMPS = 64;

    public static class Camp {
        public final BlockPos center;
        public boolean discovered;
        /** true se il campo e' selezionato per l'area attiva (chunk forzati da noi). */
        public boolean forced;
        /** true se fondato dalla pre-generazione intorno allo spawn: finche'
         *  non scoperto vive molto lentamente a rotazione (vedi PREGEN.md). */
        public boolean pregenerated;
        public final long createdGameTime;
        /** Ultima volta che un player e' stato vicino al campo scoperto.
         *  L'area attiva segue il campo scoperto/visitato piu' di recente. */
        public long lastDiscoveredGameTime;
        /** Cultura leggera del campo (design_cultura.md): tratti derivati,
         *  colore/vessillo, cronaca, feste. Tag NBT "Culture" nel campo:
         *  assente nei mondi precedenti = profilo da derivare, nessun
         *  dato vecchio toccato; un downgrade ignora il tag. */
        public CultureProfile culture = new CultureProfile();
        /** Cancello recinto (ingresso noto campo); null mondi vecchi, derivato/backfill. */
        public BlockPos gatePos = null;
        /** Claim letti persistenti: UUID NPC -> testa letto. Capacita' 2 (coppia). */
        public final java.util.Map<UUID, BlockPos> bedClaims = new java.util.LinkedHashMap<>();
        /** Bacheca spaziale del campo (memoria separata condivisa, richiesta
         *  Alex 2026-12-19): luoghi tipizzati scoperti dai compagni (mining,
         *  legno, cibo, acqua, deposito, pericolo, commercio, portali) e
         *  rotte percorse. Tag NBT "SpatialBoard" nel campo: assente nei
         *  mondi precedenti = bacheca vuota, downgrade ignora il tag. */
        public SpatialMemory spatialBoard = new SpatialMemory(SpatialMemory.Caps.campBoard());
        /** Ultimo tick di avanzamento decadimento bacheca (transiente):
         *  il tempo della bacheca avanza solo mentre qualcuno del campo
         *  vive a chunk caricati, con delta cappato: niente catch-up. */
        public long spatialBoardLastAdvanceTick = -1;
        /** Leader del campo (richiesta Alex 2026-12-22): unico lavoro
         *  evoluzione villaggio + sopravvivenza cittadini delegando.
         *  Stato in LeaderBoard puro (elezione/vice/successione/
         *  assegnazioni), persistito tag "LeaderBoard"; nomi cache per
         *  debug/dialogo a leader scaricato. Tag assente = elezione lazy. */
        public LeaderBoard leaderBoard = new LeaderBoard();
        public String leaderName = "";
        public String viceName = "";
        /** Transiente: ultimo tick avanzamento orologio vissuto leader. */
        public long leaderLastAdvanceTick = -1;

        Camp(BlockPos center, boolean discovered, boolean forced, boolean pregenerated,
             long createdGameTime, long lastDiscoveredGameTime) {
            this.center = center.immutable();
            this.discovered = discovered;
            this.forced = forced;
            this.pregenerated = pregenerated;
            this.createdGameTime = createdGameTime;
            this.lastDiscoveredGameTime = lastDiscoveredGameTime;
        }

        Camp(BlockPos center, boolean discovered, boolean forced,
             long createdGameTime, long lastDiscoveredGameTime) {
            this(center, discovered, forced, false, createdGameTime, lastDiscoveredGameTime);
        }

        Camp(BlockPos center, boolean discovered, boolean forced, long createdGameTime) {
            this(center, discovered, forced, createdGameTime,
                    discovered ? createdGameTime : 0L);
        }
    }

    private static final SavedData.Factory<CampRegistry> FACTORY =
            new SavedData.Factory<>(CampRegistry::new, CampRegistry::load, null);

    private final List<Camp> camps = new ArrayList<>();
    private final List<BusinessData> businesses = new ArrayList<>();
    /** Chunk (packed ChunkPos) forzati da NOI per l'area attiva. Persistiti:
     *  al riavvio sappiamo cosa rilasciare senza toccare i /forceload del player. */
    private final Set<Long> ownedForcedChunks = new LinkedHashSet<>();
    /** Tombstone morti/spariti: distingue morto da chunk scaricato. */
    private final java.util.Map<UUID, Long> deadNpcDays = new java.util.LinkedHashMap<>();
    public static final int MAX_DEAD_NPCS = 256;
    /** Tentativi di candidato pre-generazione iniziati in questo mondo
     *  (persistito: un mondo tutto oceano non deve generare chunk a ogni
     *  riavvio cercando terreno che non c'e'). */
    private int pregenAttempts = 0;
    /** Se >0: pre-generazione esaurita per questo target di config (troppi
     *  tentativi falliti o registro pieno). Alzare pregenCamps oltre questo
     *  valore riattiva i tentativi. */
    private int pregenExhaustedForTarget = 0;

    // --- Stato sessione pre-generazione a budget (persistito, vedi PREGEN.md) ---
    /** Fasi in ordine di priorita'. */
    public static final int PREGEN_PHASE_CAMPS = 0;
    public static final int PREGEN_PHASE_RINGS = 1;
    public static final int PREGEN_PHASE_LINKS = 2;
    public static final int PREGEN_PHASE_RESOURCES = 3;
    public static final int PREGEN_PHASE_DONE = 4;
    /** Fase corrente (0 campi, 1 anelli, 2 collegamenti, 3 risorse, 4 finito). */
    private int pregenPhase = PREGEN_PHASE_CAMPS;
    /** true = fermata da /npc pregen stop o dal watchdog (disco/memoria):
     *  resta ferma anche dopo riavvio finche' non arriva un resume. */
    private boolean pregenPaused = false;
    /** Secondi di generazione attiva consumati in questa sessione-budget.
     *  Persistiti: riavvii/crash non regalano tempo nuovo. */
    private long pregenBudgetUsedSeconds = 0;
    /** Chunk totali richiesti dalla pre-generazione in questo mondo
     *  (tutte le sessioni): confrontato col tetto assoluto di config. */
    private long pregenChunksRequested = 0;
    /** Cursore deterministico della fase corrente (anelli/risorse:
     *  raggio+indice; collegamenti: coppia+passo). Salvato spesso:
     *  dopo un crash si ripete al massimo l'ultimo lotto, mai tutto. */
    private int pregenCursorA = 0;
    private int pregenCursorB = 0;
    private int pregenCursorC = 0;

    public List<BusinessData> businesses() { return businesses; }

    public void addBusiness(BusinessData business) {
        businesses.add(business);
        setDirty();
    }

    public boolean removeBusiness(BusinessData business) {
        boolean removed = businesses.remove(business);
        if (removed) setDirty();
        return removed;
    }

    /**
     * Pulizia record: imprese chiuse senza cassa ne' scorte non contengono
     * piu' nulla da conservare (niente denaro/merci da perdere), si rimuovono
     * dal registro cosi' non si accumulano per sempre. Ritorna quante.
     */
    public int pruneClosedEmptyBusinesses() {
        int before = businesses.size();
        businesses.removeIf(b -> !b.isOpen() && b.capitalEmeralds <= 0 && b.stock.isEmpty());
        int removed = before - businesses.size();
        if (removed > 0) setDirty();
        return removed;
    }

    public BusinessData businessById(UUID id) {
        return EconomyService.byId(businesses, id);
    }

    public BusinessData businessByOwner(UUID ownerId) {
        return EconomyService.byOwner(businesses, ownerId);
    }

    /** Da chiamare dopo ogni mutazione di un'impresa (cassa, scorte, contratti). */
    public void businessChanged() { setDirty(); }

    /** Da chiamare dopo ogni mutazione culturale di un campo (profilo/cronaca/festa). */
    public void cultureChanged() { setDirty(); }

    /** Da chiamare dopo ogni mutazione della bacheca spaziale di un campo. */
    public void spatialBoardChanged() { setDirty(); }

    /** Da chiamare dopo elezione/assegnazioni leader (persistenza). */
    public void leaderChanged() { setDirty(); }

    /**
     * Avanza il decadimento della bacheca col tempo vissuto del campo:
     * chiamato dai pensieri degli NPC del campo (chunk caricati), delta
     * cappato a 400 tick per chiamata cosi' un campo rimasto scaricato
     * a lungo non decade di colpo al ritorno (niente catch-up).
     */
    public void advanceSpatialBoard(Camp camp, long nowTick) {
        if (camp == null) return;
        if (camp.spatialBoardLastAdvanceTick < 0) {
            camp.spatialBoardLastAdvanceTick = nowTick;
            return;
        }
        long delta = Math.max(0, Math.min(400, nowTick - camp.spatialBoardLastAdvanceTick));
        if (delta < 20) return;
        camp.spatialBoardLastAdvanceTick = nowTick;
        if (camp.spatialBoard.placeCount() == 0 && camp.spatialBoard.routeCount() == 0) return;
        camp.spatialBoard.advanceLivedDays(delta / 24000.0);
        if (delta >= 100) setDirty();
    }

    public static CampRegistry get(ServerLevel level) {
        // Registro unico overworld: NPC in Nether/End non creano registri vuoti.
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "npclife_camps");
    }

    public void recordDeadNpc(UUID id, long day) {
        if (id == null) return;
        deadNpcDays.put(id, Math.max(0, day));
        while (deadNpcDays.size() > MAX_DEAD_NPCS) {
            UUID oldest = deadNpcDays.entrySet().stream()
                    .min(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse(null);
            if (oldest == null) break;
            deadNpcDays.remove(oldest);
        }
        setDirty();
    }

    public boolean isDeadNpc(UUID id) { return id != null && deadNpcDays.containsKey(id); }

    public List<Camp> camps() { return camps; }

    /** Registra un campo; null se il tetto di {@link #MAX_REGISTERED_CAMPS} e' pieno. */
    public Camp addCamp(BlockPos center, long gameTime) {
        return addCamp(center, gameTime, false);
    }

    /** Come {@link #addCamp(BlockPos, long)}, con flag pre-generazione. */
    public Camp addCamp(BlockPos center, long gameTime, boolean pregenerated) {
        for (Camp existing : camps) {
            if (existing.center.equals(center)) return existing; // niente doppioni
        }
        if (camps.size() >= MAX_REGISTERED_CAMPS) return null;
        Camp camp = new Camp(center, false, false, pregenerated, gameTime, 0L);
        camps.add(camp);
        setDirty();
        return camp;
    }

    /** Quanti campi pre-generati esistono gia' (scoperti o no: il target
     *  di config conta i campi fondati, non quelli ancora da scoprire). */
    public int pregeneratedCount() {
        int count = 0;
        for (Camp camp : camps) if (camp.pregenerated) count++;
        return count;
    }

    public int pregenAttempts() { return pregenAttempts; }

    /** Registra l'inizio di un tentativo candidato (prima di generare chunk). */
    public void recordPregenAttempt() {
        pregenAttempts++;
        setDirty();
    }

    public int pregenExhaustedForTarget() { return pregenExhaustedForTarget; }

    public void markPregenExhausted(int target) {
        if (pregenExhaustedForTarget != target) {
            pregenExhaustedForTarget = target;
            setDirty();
        }
    }

    // ---------- Stato sessione pre-generazione ----------

    public int pregenPhase() { return pregenPhase; }

    /** Cambia fase e azzera il cursore (transizione di priorita'). */
    public void setPregenPhase(int phase) {
        int clamped = Math.max(PREGEN_PHASE_CAMPS, Math.min(PREGEN_PHASE_DONE, phase));
        if (pregenPhase != clamped || pregenCursorA != 0 || pregenCursorB != 0 || pregenCursorC != 0) {
            pregenPhase = clamped;
            pregenCursorA = 0;
            pregenCursorB = 0;
            pregenCursorC = 0;
            setDirty();
        }
    }

    public boolean pregenPaused() { return pregenPaused; }

    public void setPregenPaused(boolean paused) {
        if (pregenPaused != paused) {
            pregenPaused = paused;
            setDirty();
        }
    }

    public long pregenBudgetUsedSeconds() { return pregenBudgetUsedSeconds; }

    /** Aggiorna i secondi consumati (chiamato ~1 volta/secondo attivo). */
    public void setPregenBudgetUsedSeconds(long seconds) {
        long clamped = Math.max(0, seconds);
        if (pregenBudgetUsedSeconds != clamped) {
            pregenBudgetUsedSeconds = clamped;
            setDirty();
        }
    }

    public long pregenChunksRequested() { return pregenChunksRequested; }

    /** Conta chunk richiesti (prima di aggiungere il ticket: anche un
     *  crash subito dopo li conteggia, il tetto assoluto resta onesto). */
    public void addPregenChunksRequested(long count) {
        if (count > 0) {
            pregenChunksRequested += count;
            setDirty();
        }
    }

    public int pregenCursorA() { return pregenCursorA; }
    public int pregenCursorB() { return pregenCursorB; }
    public int pregenCursorC() { return pregenCursorC; }

    public void setPregenCursor(int a, int b, int c) {
        if (pregenCursorA != a || pregenCursorB != b || pregenCursorC != c) {
            pregenCursorA = a;
            pregenCursorB = b;
            pregenCursorC = c;
            setDirty();
        }
    }

    public boolean isTooCloseToExistingCamp(BlockPos pos, int minDistance) {
        long minSqr = (long) minDistance * minDistance;
        for (Camp camp : camps) {
            long dx = camp.center.getX() - pos.getX();
            long dz = camp.center.getZ() - pos.getZ();
            if (dx * dx + dz * dz < minSqr) return true;
        }
        return false;
    }

    public Camp campNear(BlockPos pos, int radius) {
        Camp best = null;
        long bestSqr = (long) radius * radius;
        for (Camp camp : camps) {
            long dx = camp.center.getX() - pos.getX();
            long dz = camp.center.getZ() - pos.getZ();
            long d = dx * dx + dz * dz;
            if (d <= bestSqr) { bestSqr = d; best = camp; }
        }
        return best;
    }

    /**
     * Segna il campo scoperto e aggiorna l'ultimo passaggio del player
     * (l'area attiva segue l'ultimo campo scoperto/visitato). Il chiamante
     * limita la frequenza degli aggiornamenti per non sporcare il salvataggio.
     */
    public void markDiscovered(Camp camp, long gameTime) {
        boolean changed = false;
        if (!camp.discovered) {
            camp.discovered = true;
            changed = true;
        }
        if (gameTime > camp.lastDiscoveredGameTime) {
            camp.lastDiscoveredGameTime = gameTime;
            changed = true;
        }
        if (changed) setDirty();
    }

    public void markDiscovered(Camp camp) {
        markDiscovered(camp, Math.max(camp.lastDiscoveredGameTime, camp.createdGameTime));
    }

    public void setGate(Camp camp, BlockPos gate) {
        BlockPos imm = gate == null ? null : gate.immutable();
        if (imm == null ? camp.gatePos != null : !imm.equals(camp.gatePos)) {
            camp.gatePos = imm; setDirty();
        }
    }
    public boolean claimBed(Camp camp, UUID npc, BlockPos head) {
        if (camp == null || npc == null || head == null) return false;
        long holders = camp.bedClaims.entrySet().stream()
            .filter(e -> e.getValue().equals(head) && !e.getKey().equals(npc)).count();
        if (holders >= 2) return false;
        BlockPos prev = camp.bedClaims.put(npc, head.immutable());
        if (!head.equals(prev)) setDirty();
        return true;
    }
    public void releaseBed(Camp camp, UUID npc) {
        if (camp != null && npc != null && camp.bedClaims.remove(npc) != null) setDirty();
    }
    public void markForced(Camp camp, boolean forced) {
        if (camp.forced != forced) {
            camp.forced = forced;
            setDirty();
        }
    }

    // ---------- Proprieta' chunk forzati (area attiva) ----------

    /** Copia dei chunk forzati da noi (packed ChunkPos). */
    public Set<Long> ownedForcedChunks() {
        return new LinkedHashSet<>(ownedForcedChunks);
    }

    public boolean addOwnedForcedChunk(long packedChunkPos) {
        if (!ownedForcedChunks.contains(packedChunkPos) && ownedForcedChunks.size() >= 64) return false;
        boolean added = ownedForcedChunks.add(packedChunkPos);
        if (added) setDirty();
        return added;
    }

    public boolean removeOwnedForcedChunk(long packedChunkPos) {
        boolean removed = ownedForcedChunks.remove(packedChunkPos);
        if (removed) setDirty();
        return removed;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("DataVersion", 1);
        ListTag dead = new ListTag();
        for (var e : deadNpcDays.entrySet()) { CompoundTag d = new CompoundTag(); d.putUUID("Id", e.getKey()); d.putLong("Day", e.getValue()); dead.add(d); }
        tag.put("DeadNpcs", dead);
        ListTag list = new ListTag();
        for (Camp camp : camps) {
            CompoundTag c = new CompoundTag();
            c.putInt("X", camp.center.getX());
            c.putInt("Y", camp.center.getY());
            c.putInt("Z", camp.center.getZ());
            c.putBoolean("Discovered", camp.discovered);
            c.putBoolean("Forced", camp.forced);
            c.putBoolean("Pregenerated", camp.pregenerated);
            c.putLong("Created", camp.createdGameTime);
            c.putLong("LastDiscovered", camp.lastDiscoveredGameTime);
            c.put("Culture", camp.culture.save());
            if (camp.gatePos != null) {
                c.putInt("GateX", camp.gatePos.getX());
                c.putInt("GateY", camp.gatePos.getY());
                c.putInt("GateZ", camp.gatePos.getZ());
            }
            ListTag claims = new ListTag();
            for (var e : camp.bedClaims.entrySet()) {
                CompoundTag cl = new CompoundTag();
                cl.putUUID("Npc", e.getKey());
                cl.putInt("X", e.getValue().getX());
                cl.putInt("Y", e.getValue().getY());
                cl.putInt("Z", e.getValue().getZ());
                claims.add(cl);
            }
            c.put("BedClaims", claims);
            if (camp.spatialBoard.placeCount() > 0 || camp.spatialBoard.routeCount() > 0) {
                c.put("SpatialBoard", BrainNbt.toTag(camp.spatialBoard.toMap()));
            }
            if (camp.leaderBoard.leaderId() != null) {
                c.put("LeaderBoard", BrainNbt.toTag(camp.leaderBoard.toMap()));
                c.putString("LeaderName", camp.leaderName == null ? "" : camp.leaderName);
                c.putString("ViceName", camp.viceName == null ? "" : camp.viceName);
            }
            list.add(c);
        }
        tag.put("Camps", list);
        tag.putInt("PregenAttempts", pregenAttempts);
        tag.putInt("PregenExhaustedForTarget", pregenExhaustedForTarget);
        tag.putInt("PregenPhase", pregenPhase);
        tag.putBoolean("PregenPaused", pregenPaused);
        tag.putLong("PregenBudgetUsedSeconds", pregenBudgetUsedSeconds);
        tag.putLong("PregenChunksRequested", pregenChunksRequested);
        tag.putInt("PregenCursorA", pregenCursorA);
        tag.putInt("PregenCursorB", pregenCursorB);
        tag.putInt("PregenCursorC", pregenCursorC);
        long[] owned = ownedForcedChunks.stream().mapToLong(Long::longValue).sorted().toArray();
        tag.putLongArray("OwnedForcedChunks", owned);
        ListTag biz = new ListTag();
        for (BusinessData business : businesses) {
            biz.add(business.save(registries));
        }
        tag.put("Businesses", biz);
        return tag;
    }

    public static CampRegistry load(CompoundTag tag, HolderLookup.Provider registries) {
        CampRegistry registry = new CampRegistry();
        ListTag list = tag.getList("Camps", Tag.TAG_COMPOUND);
        // Tetto in lettura: un salvataggio corrotto non blocca l'ingresso.
        for (int i = 0; i < Math.min(list.size(), MAX_REGISTERED_CAMPS * 4); i++) {
            CompoundTag c = list.getCompound(i);
            boolean discovered = c.getBoolean("Discovered");
            long created = c.getLong("Created");
            // v1: niente LastDiscovered -> la creazione fa da ultimo passaggio noto.
            long lastDiscovered = c.contains("LastDiscovered")
                    ? c.getLong("LastDiscovered")
                    : (discovered ? created : 0L);
            Camp camp = new Camp(
                    new BlockPos(c.getInt("X"), c.getInt("Y"), c.getInt("Z")),
                    discovered,
                    c.getBoolean("Forced"),
                    c.getBoolean("Pregenerated"), // assente in v1/v2: false
                    created,
                    lastDiscovered);
            // Cultura: tag assente (mondi precedenti) = profilo vuoto da derivare.
            if (c.contains("Culture", Tag.TAG_COMPOUND)) {
                camp.culture = CultureProfile.load(c.getCompound("Culture"));
            }
            if (c.contains("GateX")) camp.gatePos = new BlockPos(
                    c.getInt("GateX"), c.getInt("GateY"), c.getInt("GateZ"));
            // Bacheca spaziale: tag assente (mondi precedenti) = vuota.
            if (c.contains("SpatialBoard", Tag.TAG_COMPOUND)) {
                camp.spatialBoard = SpatialMemory.fromMap(
                        BrainNbt.fromTag(c.getCompound("SpatialBoard")),
                        SpatialMemory.Caps.campBoard());
            }
            if (c.contains("LeaderBoard", Tag.TAG_COMPOUND)) {
                camp.leaderBoard = LeaderBoard.fromMap(
                        BrainNbt.fromTag(c.getCompound("LeaderBoard")));
                camp.leaderName = c.getString("LeaderName");
                camp.viceName = c.getString("ViceName");
            }
            ListTag claims = c.getList("BedClaims", Tag.TAG_COMPOUND);
            for (int j = 0; j < Math.min(claims.size(), 128); j++) {
                CompoundTag cl = claims.getCompound(j);
                if (cl.hasUUID("Npc")) camp.bedClaims.putIfAbsent(cl.getUUID("Npc"),
                        new BlockPos(cl.getInt("X"), cl.getInt("Y"), cl.getInt("Z")));
            }
            // Dedupe per centro (salvataggi vecchi/manomessi): fonde i flag.
            Camp duplicate = null;
            for (Camp existing : registry.camps) {
                if (existing.center.equals(camp.center)) { duplicate = existing; break; }
            }
            if (duplicate == null) {
                registry.camps.add(camp);
            } else {
                duplicate.discovered |= camp.discovered;
                duplicate.forced |= camp.forced;
                duplicate.pregenerated |= camp.pregenerated;
                duplicate.lastDiscoveredGameTime = Math.max(
                        duplicate.lastDiscoveredGameTime, camp.lastDiscoveredGameTime);
                // Doppione: resta il profilo culturale inizializzato (cronaca inclusa).
                if (!duplicate.culture.initialized && camp.culture.initialized) {
                    duplicate.culture = camp.culture;
                }
                if (duplicate.gatePos == null) duplicate.gatePos = camp.gatePos;
                if (duplicate.spatialBoard.placeCount() == 0
                        && camp.spatialBoard.placeCount() > 0) {
                    duplicate.spatialBoard = camp.spatialBoard;
                }
                camp.bedClaims.forEach(duplicate.bedClaims::putIfAbsent);
                if (duplicate.leaderBoard.leaderId() == null
                        && camp.leaderBoard.leaderId() != null) {
                    duplicate.leaderBoard = camp.leaderBoard;
                    duplicate.leaderName = camp.leaderName;
                    duplicate.viceName = camp.viceName;
                }
            }
        }
        registry.pregenAttempts = Math.max(0, tag.getInt("PregenAttempts")); // assente v1/v2: 0
        registry.pregenExhaustedForTarget = Math.max(0, tag.getInt("PregenExhaustedForTarget"));
        // Stato sessione: tag assenti (mondi vecchi) = mai partita. Valori
        // fuori range (salvataggi manomessi) vengono clampati, mai fidati.
        registry.pregenPhase = Math.max(PREGEN_PHASE_CAMPS,
                Math.min(PREGEN_PHASE_DONE, tag.getInt("PregenPhase")));
        registry.pregenPaused = tag.getBoolean("PregenPaused");
        registry.pregenBudgetUsedSeconds = Math.max(0, tag.getLong("PregenBudgetUsedSeconds"));
        registry.pregenChunksRequested = Math.max(0, tag.getLong("PregenChunksRequested"));
        registry.pregenCursorA = Math.max(0, tag.getInt("PregenCursorA"));
        registry.pregenCursorB = Math.max(0, tag.getInt("PregenCursorB"));
        registry.pregenCursorC = Math.max(0, tag.getInt("PregenCursorC"));
        // Cap campi registrati anche in lettura: restano scoperti, poi
        // pre-generati (hanno NPC/terreno investiti), poi recenti.
        if (registry.camps.size() > MAX_REGISTERED_CAMPS) {
            List<Camp> byPriority = new ArrayList<>(registry.camps);
            byPriority.sort(Comparator
                    .comparing((Camp camp) -> !camp.discovered)
                    .thenComparing(camp -> !camp.pregenerated)
                    .thenComparing(Comparator.comparingLong(
                            (Camp camp) -> camp.lastDiscoveredGameTime).reversed())
                    .thenComparing(Comparator.comparingLong(
                            (Camp camp) -> camp.createdGameTime).reversed()));
            Set<Camp> keep = new HashSet<>(byPriority.subList(0, MAX_REGISTERED_CAMPS));
            int dropped = registry.camps.size() - MAX_REGISTERED_CAMPS;
            registry.camps.removeIf(camp -> !keep.contains(camp));
            NpcLifeMod.LOGGER.warn("NPC Life: registro campi oltre il tetto ({}), "
                    + "rimossi {} campi non scoperti/vecchi dal registro", MAX_REGISTERED_CAMPS, dropped);
        }
        if (tag.contains("OwnedForcedChunks")) {
            long[] owned = tag.getLongArray("OwnedForcedChunks");
            for (int i = 0; i < Math.min(owned.length, 64); i++) {
                registry.ownedForcedChunks.add(owned[i]);
            }
        } else {
            // v1: i chunk forzati erano il 3x3 intorno ai campi forced.
            // Li rivendichiamo come nostri cosi' l'area attiva puo' rilasciarli
            // invece di lasciarli forzati per sempre.
            for (Camp camp : registry.camps) {
                if (!camp.forced) continue;
                int cx = camp.center.getX() >> 4;
                int cz = camp.center.getZ() >> 4;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        registry.ownedForcedChunks.add(ChunkPos.asLong(cx + dx, cz + dz));
                    }
                }
            }
        }
        ListTag dead = tag.getList("DeadNpcs", Tag.TAG_COMPOUND);
        for (int i = 0; i < Math.min(dead.size(), MAX_DEAD_NPCS); i++) {
            CompoundTag d = dead.getCompound(i);
            if (d.hasUUID("Id")) registry.deadNpcDays.putIfAbsent(d.getUUID("Id"), Math.max(0, d.getLong("Day")));
        }
        ListTag biz = tag.getList("Businesses", Tag.TAG_COMPOUND);
        Set<UUID> seenBusinessIds = new HashSet<>();
        for (int i = 0; i < Math.min(biz.size(), 256); i++) {
            BusinessData business;
            try {
                business = BusinessData.load(biz.getCompound(i), registries);
            } catch (RuntimeException e) {
                NpcLifeMod.LOGGER.warn("NPC Life: impresa {} illeggibile nel salvataggio, saltata", i, e);
                continue;
            }
            if (business.id != null && !seenBusinessIds.add(business.id)) continue; // doppione
            registry.businesses.add(business);
        }
        return registry;
    }
}
