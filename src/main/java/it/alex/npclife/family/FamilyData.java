package it.alex.npclife.family;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Dati familiari di un singolo NPC, salvati in NBT sull'entita' (come job/home
 * v1). La verita' sta sugli NPC: niente registro globale in v2.
 * UUID = chiave vera; nomi in cache per dialoghi/genealogia quando il parente
 * e' scaricato o morto. Campi assenti in NBT = adulto single senza parenti noti
 * (compatibilita' con mondi v1). Vedi design_famiglia.md §10.
 *
 * NBT: un solo compound {@code NpcFamily} sull'entita' (chiavi interne sotto).
 * Nessuna chiave collide con quelle v1 ({@code NpcJob}, {@code HomeX}, ...) ne'
 * con {@code NpcAffinity} di {@link Affinity}.
 */
public final class FamilyData {
    /** Tetto figli ricordati in NBT (anti-bloat; il tetto nascite e' in config). */
    public static final int MAX_REMEMBERED_CHILDREN = 16;

    /**
     * true quando eta'/tratti sono gia' stati assegnati (spawn adulto o
     * nascita). Distingue un NPC v1 mai inizializzato (da trattare come adulto
     * spawnato) da un bebe' con {@code ageDays=0}: senza questo flag
     * {@code ensureIdentity()} rischiava di ri-tirare l'eta' o dare il kit a
     * un neonato. Persistito come {@code Initialized}.
     */
    public boolean initialized = false;
    /** Nome proprio senza cognome ("" finche' non assegnato; v1: dal custom name). */
    public String firstName = "";
    /** Eta' in giorni di gioco vissuti (avanza solo a chunk caricato). */
    public double ageDays = 20;
    /** Cognome di famiglia, "" finche' single senza famiglia. */
    public String surname = "";

    public UUID partnerId = null;
    /**
     * Nome del partner in cache. Resta anche da vedovi (partnerId azzerato):
     * e' la memoria per i dialoghi ("vivevo con Giulia"), non una coppia attiva.
     */
    public String partnerName = "";
    /** Tick di gioco dell'unione (per stabilita' coppia). -1 = nessuna coppia. */
    public long coupleSinceTick = -1;
    /** Tick dell'ultimo figlio avuto (cooldown). -1 = nessuno. */
    public long lastChildTick = -1;

    /** Corteggiamento in corso (design §4): candidato e da quando. */
    public UUID courtshipPartnerId = null;
    public String courtshipPartnerName = "";
    public long courtshipSinceTick = -1;

    public final UUID[] parentIds = new UUID[2];
    public final String[] parentNames = {"", ""};
    /**
     * Nonni noti (genitori dei genitori, catturati alla nascita): servono a
     * escludere davvero nonno/nipote dal corteggiamento. Nello staging il
     * controllo era dichiarato ma non implementato (dati assenti).
     */
    public final UUID[] grandparentIds = new UUID[4];
    public final String[] grandparentNames = {"", "", "", ""};
    /** Genitore adottivo se orfano (design §5); i genitori di nascita restano in memoria. */
    public UUID adoptiveParentId = null;
    public String adoptiveParentName = "";

    public final List<UUID> childIds = new ArrayList<>();
    public final List<String> childNames = new ArrayList<>();

    /** Dove e' nato (centro campo), null se spawnato adulto. */
    public BlockPos birthCamp = null;
    /** Tratti innati 0..100 (tiro alla nascita, CreativeGenius.rollAtBirth). */
    public int creativity = 40;
    public int intelligence = 40;
    /** Genio creativo (~8%): in adolescenza inventa un lavoro nuovo (§14). */
    public boolean creativeGenius = false;
    /** Nuova professione inventata (nome enum), "" finche' non scelta. */
    public String inventedProfession = "";
    /**
     * Interessi infantili nati dal gioco (§15): un punteggio per dominio
     * (ChildhoodInterests.Interest.ordinal()). Tutti i bambini giocano e
     * accumulano interessi; da adulti restano come hobby/personalita'.
     */
    public final int[] childhoodInterests =
            new int[ChildhoodInterests.Interest.values().length];
    /** Giocattolo preferito/corrente (id oggetto, solo visuale in mano). */
    public String favoriteToy = "";
    /** Tick dell'ultimo regalo-giocattolo efficace (cooldown anti-farm). -1 = nessuno. */
    public long lastGiftTick = -1;

    /** Fine del lutto (tick di gioco), -1 = non in lutto. */
    public long griefUntilTick = -1;

    public LifeStage stage() {
        return LifeStage.fromAgeDays(ageDays);
    }

    public boolean hasPartner() {
        return partnerId != null;
    }

    public boolean isGrieving(long nowTick) {
        return griefUntilTick > nowTick;
    }

    /** Nome completo per dialoghi/nome visibile: "Marco Rossi" o "Marco". */
    public String fullName(String firstName) {
        String first = firstName == null ? "" : firstName;
        return surname == null || surname.isEmpty() ? first : first + " " + surname;
    }

    /** Nome completo usando il {@link #firstName} salvato. */
    public String fullName() {
        return fullName(firstName);
    }

    /** Interesse infantile dominante (hobby da adulto), null se nessuno emerge. */
    public ChildhoodInterests.Interest dominantInterest() {
        return ChildhoodInterests.dominant(childhoodInterests);
    }

    /** Professione inventata come enum, null se non scelta o valore ignoto. */
    public CreativeGenius.NewProfession profession() {
        if (inventedProfession == null || inventedProfession.isEmpty()) return null;
        try {
            return CreativeGenius.NewProfession.valueOf(inventedProfession);
        } catch (IllegalArgumentException e) {
            return null; // NBT di una versione futura / editato a mano: non crashare
        }
    }

    public void setProfession(CreativeGenius.NewProfession profession) {
        inventedProfession = profession == null ? "" : profession.name();
    }

    /** Registra un figlio (deduplicato, con tetto anti-bloat). */
    public void addChild(UUID childId, String childName) {
        if (childId == null) return;
        int existing = childIds.indexOf(childId);
        if (existing >= 0) {
            // childNames puo' essere piu' corta se le liste si sono desyncate.
            while (childNames.size() <= existing) childNames.add("");
            if (childName != null && !childName.isEmpty()) childNames.set(existing, childName);
            return;
        }
        if (childIds.size() >= MAX_REMEMBERED_CHILDREN) return;
        childIds.add(childId);
        childNames.add(childName == null ? "" : childName);
    }

    /**
     * Imposta genitori e nonni alla nascita, leggendo i nonni dai dati dei
     * due genitori (i loro {@code parentIds}). Da chiamare una sola volta,
     * alla creazione del bebe'.
     */
    public void setParents(UUID aId, String aName, FamilyData a,
                           UUID bId, String bName, FamilyData b) {
        parentIds[0] = aId;
        parentNames[0] = aName == null ? "" : aName;
        parentIds[1] = bId;
        parentNames[1] = bName == null ? "" : bName;
        FamilyData[] parents = {a, b};
        for (int p = 0; p < 2; p++) {
            for (int g = 0; g < 2; g++) {
                int slot = p * 2 + g;
                grandparentIds[slot] = parents[p] == null ? null : parents[p].parentIds[g];
                grandparentNames[slot] = parents[p] == null ? "" : safe(parents[p].parentNames[g]);
            }
        }
    }

    /** Azzera il corteggiamento (unione riuscita, rifiuto, partner sparito). */
    public void clearCourtship() {
        courtshipPartnerId = null;
        courtshipPartnerName = "";
        courtshipSinceTick = -1;
    }

    /**
     * Chiude la coppia attiva (morte/separazione) conservando nome e cognome
     * come memoria: il vedovo puo' formare una nuova coppia dopo il lutto.
     */
    public void clearPartner() {
        partnerId = null;
        coupleSinceTick = -1;
        clearCourtship();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static int clampTrait(int v) {
        return Math.max(0, Math.min(100, v));
    }

    // ---------- NBT ----------
    public void save(CompoundTag tag) {
        CompoundTag f = new CompoundTag();
        f.putBoolean("Initialized", initialized);
        f.putString("FirstName", safe(firstName));
        f.putDouble("AgeDays", ageDays);
        f.putString("Surname", safe(surname));
        if (partnerId != null) {
            f.putUUID("PartnerId", partnerId);
            f.putString("PartnerName", safe(partnerName));
        } else if (!safe(partnerName).isEmpty()) {
            // Vedovo: solo il nome in memoria, nessun PartnerId.
            f.putString("PartnerName", partnerName);
        }
        f.putLong("CoupleSince", coupleSinceTick);
        f.putLong("LastChild", lastChildTick);
        if (courtshipPartnerId != null) {
            f.putUUID("CourtshipId", courtshipPartnerId);
            f.putString("CourtshipName", safe(courtshipPartnerName));
            f.putLong("CourtshipSince", courtshipSinceTick);
        }
        for (int i = 0; i < 2; i++) {
            if (parentIds[i] != null) {
                f.putUUID("ParentId" + i, parentIds[i]);
                f.putString("ParentName" + i, safe(parentNames[i]));
            }
        }
        for (int i = 0; i < grandparentIds.length; i++) {
            if (grandparentIds[i] != null) {
                f.putUUID("GrandparentId" + i, grandparentIds[i]);
                f.putString("GrandparentName" + i, safe(grandparentNames[i]));
            }
        }
        if (adoptiveParentId != null) {
            f.putUUID("AdoptiveParentId", adoptiveParentId);
            f.putString("AdoptiveParentName", safe(adoptiveParentName));
        }
        ListTag kids = new ListTag();
        for (int i = 0; i < childIds.size(); i++) {
            CompoundTag kid = new CompoundTag();
            kid.putUUID("Id", childIds.get(i));
            kid.putString("Name", i < childNames.size() ? safe(childNames.get(i)) : "");
            kids.add(kid);
        }
        f.put("Children", kids);
        if (birthCamp != null) {
            f.putInt("BirthX", birthCamp.getX());
            f.putInt("BirthY", birthCamp.getY());
            f.putInt("BirthZ", birthCamp.getZ());
        }
        f.putInt("Creativity", creativity);
        f.putInt("Intelligence", intelligence);
        f.putBoolean("CreativeGenius", creativeGenius);
        f.putString("InventedProfession", safe(inventedProfession));
        f.putIntArray("ChildhoodInterests", childhoodInterests);
        f.putString("FavoriteToy", safe(favoriteToy));
        f.putLong("LastGiftTick", lastGiftTick);
        f.putLong("GriefUntil", griefUntilTick);
        tag.put("NpcFamily", f);
    }

    public void load(CompoundTag tag) {
        // Reset completo: load() su un oggetto gia' usato non deve lasciare
        // partner/genitori della vita precedente (lo staging li conservava).
        initialized = false;
        firstName = "";
        ageDays = 20;
        surname = "";
        partnerId = null;
        partnerName = "";
        coupleSinceTick = -1;
        lastChildTick = -1;
        clearCourtship();
        Arrays.fill(parentIds, null);
        Arrays.fill(parentNames, "");
        Arrays.fill(grandparentIds, null);
        Arrays.fill(grandparentNames, "");
        adoptiveParentId = null;
        adoptiveParentName = "";
        childIds.clear();
        childNames.clear();
        birthCamp = null;
        creativity = 40;
        intelligence = 40;
        creativeGenius = false;
        inventedProfession = "";
        Arrays.fill(childhoodInterests, 0);
        favoriteToy = "";
        lastGiftTick = -1;
        griefUntilTick = -1;

        if (!tag.contains("NpcFamily")) return; // mondo v1: adulto single da inizializzare
        CompoundTag f = tag.getCompound("NpcFamily");
        initialized = f.getBoolean("Initialized");
        firstName = f.getString("FirstName");
        // AgeDays assente in un compound parziale NON deve fare un bebe'
        // (getDouble di default ritorna 0): resta adulto finche' non inizializzato.
        if (f.contains("AgeDays")) {
            ageDays = Math.max(0.0, f.getDouble("AgeDays"));
            if (!Double.isFinite(ageDays)) ageDays = 20;
        }
        surname = f.getString("Surname");
        partnerName = f.getString("PartnerName");
        if (f.hasUUID("PartnerId")) {
            partnerId = f.getUUID("PartnerId");
        }
        coupleSinceTick = f.contains("CoupleSince") ? f.getLong("CoupleSince") : -1;
        lastChildTick = f.contains("LastChild") ? f.getLong("LastChild") : -1;
        if (f.hasUUID("CourtshipId")) {
            courtshipPartnerId = f.getUUID("CourtshipId");
            courtshipPartnerName = f.getString("CourtshipName");
            courtshipSinceTick = f.contains("CourtshipSince") ? f.getLong("CourtshipSince") : -1;
        }
        for (int i = 0; i < 2; i++) {
            if (f.hasUUID("ParentId" + i)) {
                parentIds[i] = f.getUUID("ParentId" + i);
                parentNames[i] = f.getString("ParentName" + i);
            }
        }
        for (int i = 0; i < grandparentIds.length; i++) {
            if (f.hasUUID("GrandparentId" + i)) {
                grandparentIds[i] = f.getUUID("GrandparentId" + i);
                grandparentNames[i] = f.getString("GrandparentName" + i);
            }
        }
        if (f.hasUUID("AdoptiveParentId")) {
            adoptiveParentId = f.getUUID("AdoptiveParentId");
            adoptiveParentName = f.getString("AdoptiveParentName");
        }
        ListTag kids = f.getList("Children", Tag.TAG_COMPOUND);
        for (int i = 0; i < kids.size() && childIds.size() < MAX_REMEMBERED_CHILDREN; i++) {
            CompoundTag kid = kids.getCompound(i);
            if (kid.hasUUID("Id")) {
                addChild(kid.getUUID("Id"), kid.getString("Name"));
            }
        }
        if (f.contains("BirthX") && f.contains("BirthY") && f.contains("BirthZ")) {
            birthCamp = new BlockPos(f.getInt("BirthX"), f.getInt("BirthY"), f.getInt("BirthZ"));
        }
        // Assenti in mondi precedenti: tratti medi, non genio, nessun interesse.
        if (f.contains("Creativity")) creativity = clampTrait(f.getInt("Creativity"));
        if (f.contains("Intelligence")) intelligence = clampTrait(f.getInt("Intelligence"));
        creativeGenius = f.getBoolean("CreativeGenius");
        inventedProfession = f.getString("InventedProfession");
        int[] saved = f.getIntArray("ChildhoodInterests");
        for (int i = 0; i < Math.min(saved.length, childhoodInterests.length); i++) {
            childhoodInterests[i] = Math.max(0, Math.min(1000, saved[i]));
        }
        favoriteToy = f.getString("FavoriteToy");
        lastGiftTick = f.contains("LastGiftTick") ? f.getLong("LastGiftTick") : -1;
        griefUntilTick = f.contains("GriefUntil") ? f.getLong("GriefUntil") : -1;
    }

    /** Cognomi italiani per nuove famiglie (v2 lista fissa, v3 generati). */
    public static final String[] SURNAMES = {
            "Rossi", "Russo", "Ferrari", "Greco", "Marino", "Moretti", "Conti",
            "Fabbri", "Rinaldi", "Caruso", "Leone", "Longo", "Gentile", "Martinelli",
            "Vitale", "Lombardi", "Serra", "Coppola", "De Santis", "D'Angelo"};

    /** Nomi per i bambini (riusa lo stile dei nomi v1). */
    public static final String[] CHILD_NAMES = {
            "Luca", "Sofia", "Marco", "Giulia", "Alessandro", "Chiara", "Matteo",
            "Elena", "Davide", "Francesca", "Simone", "Valentina", "Andrea",
            "Martina", "Fabio", "Laura", "Paolo", "Anna", "Stefano", "Maria"};
}
