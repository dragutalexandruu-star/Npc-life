package it.alex.npclife.client;

/**
 * Generatore procedurale deterministico di skin NPC in stile vanilla.
 *
 * <p>Formato: skin player classica 64x64 (braccia 4px), coerente con il
 * layer {@code ModelLayers.PLAYER} usato dal renderer e con
 * {@link net.minecraft.client.model.HumanoidModel} (layer base + hat;
 * jacket/sleeve/pants overlay non sono renderizzati da HumanoidModel,
 * quindi vestiti e accessori sono dipinti sul layer base e i capelli
 * voluminosi sul layer hat).</p>
 *
 * <p>Deterministico dal seme stabile dell'NPC (UUID, vedi
 * {@link NpcSkinTextures}): stesso NPC = stessa persona (pelle, capelli,
 * occhi, pantaloni, accessorio) in ogni sessione e su ogni client.
 * Cambiano solo cio' che deve cambiare con la vita: palette del top
 * secondo il mestiere (proxy attrezzo in mano) e colori vivaci da bambino,
 * barba solo da adulto. Niente asset esterni, niente dipendenze: solo
 * tabelle di colori vanilla-style e un RNG SplitMix64.</p>
 *
 * <p>Combinazioni teoriche per un adulto (scelte indipendenti):
 * pelle 8 x capelli 12 x acconciatura 8 x occhi 6 x barba/dettaglio viso
 * 5 (M) / 4 (F) x top nella palette mestiere 6 x pattern 6 x pantaloni 8
 * x stile pantaloni 4 x scarpe 5 x accessorio 8 x maniche 3 x accento 8
 * = circa 25,5 miliardi (M) / 20,4 miliardi (F), senza contare il rumore
 * per-pixel. In pratica ogni NPC ha una skin sua.</p>
 *
 * <p>Specchio Python per QA visiva/fallback: tools/npc_skin_preview.py
 * (tenere tabelle e ordine dei sorteggi allineati).</p>
 */
final class NpcSkinGenerator {

    static final int AGE_CHILD = 0;
    static final int AGE_TEEN = 1;
    static final int AGE_ADULT = 2;

    static final int JOB_BUILDER = 0;    // costruttore
    static final int JOB_GATHERER = 1;   // raccoglitore
    static final int JOB_MERCHANT = 2;   // mercante
    static final int JOB_EXPLORER = 3;   // esploratore
    static final int JOB_GENERIC = 4;

    // --- Tabelle colori (identiche allo specchio Python) ---
    private static final int[] SKIN = {
            0xF6D7B8, 0xEFC39B, 0xE3AC7E, 0xD19468,
            0xBC7A52, 0x9C5F3D, 0x7A452B, 0x5C3320};                       // 8
    private static final int[] HAIR = {
            0x1A1512, 0x2E1D12, 0x4A2E1B, 0x6B4226, 0x8A4B24, 0xB45F2A,
            0xD9B36A, 0xE8D29A, 0x7A6A58, 0x9A9A9A, 0xE8E8E8, 0x7A3320};   // 12
    private static final int[] HAIR_WEIGHTS = {3, 4, 4, 3, 2, 2, 2, 1, 2, 1, 1, 2};
    private static final int[] EYES = {
            0x3B2416, 0x1E1A16, 0x6B4A24, 0x3E6B3A, 0x3A5A8C, 0x5A6E7E};   // 6
    /** Top per mestiere: costruttore, raccoglitore, mercante, esploratore, generico. */
    private static final int[][] TOPS = {
            {0xC86A32, 0x8A5A34, 0xB09A72, 0x6B7248, 0x54626E, 0xA64E2E},
            {0x4E7A3A, 0x66713C, 0xC2A558, 0x74563A, 0x7E9678, 0x3E7268},
            {0x7A2E3E, 0x5E3E7A, 0x2E4470, 0x9A7434, 0x96323A, 0x6E4258},
            {0x2E6E72, 0x30445E, 0x9A8A62, 0x40543A, 0xA65A38, 0x62666E},
            {0x3E6EA6, 0xA64A42, 0x4E7A4A, 0x6E6E72, 0x7A5A40, 0x3E7A7E}};  // 6 ciascuno
    private static final int[] CHILD_TOPS = {
            0xC84A3E, 0xE08A3C, 0xE3C04A, 0x5FA653,
            0x3FA6A0, 0x4A7FC8, 0x8A5FB0, 0xD97AA6};                       // 8
    private static final int[] BOTTOMS = {
            0x3A4A6B, 0x3C3C40, 0x5A4230, 0x8A7A58,
            0x55603C, 0x262A36, 0xA08A68, 0x5E3038};                       // 8
    private static final int[] SHOES = {
            0x4A3220, 0x22201E, 0x8A6844, 0x5A5A5E, 0x5E2A26};             // 5
    private static final int[] ACCENTS = {
            0xE8DCC0, 0xD9A441, 0xA63A32, 0x2E7A76,
            0x6AA6C8, 0x5E8C46, 0x7A4A72, 0xD97A36};                       // 8

    // Parti del modello: {u, v, larghezza, altezza, profondita'} nel layout 64x64.
    private static final int[] HEAD = {0, 0, 8, 8, 8};
    private static final int[] HAT = {32, 0, 8, 8, 8};
    private static final int[] BODY = {16, 16, 8, 12, 4};
    private static final int[] R_ARM = {40, 16, 4, 12, 4};
    private static final int[] L_ARM = {32, 48, 4, 12, 4};
    private static final int[] R_LEG = {0, 16, 4, 12, 4};
    private static final int[] L_LEG = {16, 48, 4, 12, 4};

    // Facce di un box UV.
    private static final int TOP = 0, BOTTOM = 1, WEST = 2, FRONT = 3, EAST = 4, BACK = 5;
    private static final double[] FACE_SHADE = {1.06, 0.70, 0.82, 1.00, 0.82, 0.92};

    private NpcSkinGenerator() {
    }

    /**
     * Genera la skin 64x64 come pixel ARGB (alpha 255 sul layer base,
     * trasparente sull'hat dove non ci sono capelli/accessori).
     * Costo: ~4k pixel, chiamato una volta per NPC visibile (cache LRU).
     */
    static int[] generate(long seed, boolean female, int age, int job) {
        Rng rng = new Rng(seed);
        int skin = SKIN[rng.next(8)];
        int hairIdx = weightedHair(rng);
        if (age == AGE_CHILD && (hairIdx == 9 || hairIdx == 10)) {
            hairIdx = hairIdx == 9 ? 2 : 6; // niente grigio/bianco da bambini
        }
        int hair = HAIR[hairIdx];
        int hairStyle = rng.next(8);
        int eye = EYES[rng.next(6)];
        int faceDetail = rng.next(20); // barba %5 (M) / dettaglio viso %4 (F, bimbi)
        int topIdx = rng.next(24);
        int pattern = rng.next(6);
        int bottom = BOTTOMS[rng.next(8)];
        int bottomStyle = rng.next(4);
        int shoe = SHOES[rng.next(5)];
        int accessory = rng.next(8);
        int sleeve = rng.next(3);
        int accent = ACCENTS[rng.next(8)];
        int safeJob = job >= 0 && job < TOPS.length ? job : JOB_GENERIC;
        int top = age == AGE_CHILD ? CHILD_TOPS[topIdx % 8] : TOPS[safeJob][topIdx % 6];

        Canvas c = new Canvas(seed);
        int skinDark = shade(skin, 0.82);
        int hairDark = shade(hair, 0.78);

        // ---------- testa ----------
        c.fillBox(HEAD, skin);
        drawHair(c, female, hairStyle, hair, hairDark);
        int brow = (hairIdx == 9 || hairIdx == 10) ? shade(hair, 0.62) : hairDark;
        for (int bx : new int[]{1, 2, 5, 6}) c.facePx(HEAD, FRONT, bx, 3, brow);
        c.facePx(HEAD, FRONT, 1, 4, 0xF4F4F4);
        c.facePx(HEAD, FRONT, 2, 4, eye);
        c.facePx(HEAD, FRONT, 5, 4, eye);
        c.facePx(HEAD, FRONT, 6, 4, 0xF4F4F4);
        if (female) { // ciglia
            c.facePx(HEAD, FRONT, 0, 3, 0x2A2018);
            c.facePx(HEAD, FRONT, 7, 3, 0x2A2018);
        }
        c.facePx(HEAD, FRONT, 3, 5, skinDark);
        c.facePx(HEAD, FRONT, 4, 5, skinDark);
        int mouth = blend(skinDark, 0x9A4A42, female ? 0.55 : 0.25);
        c.facePx(HEAD, FRONT, 3, 6, mouth);
        c.facePx(HEAD, FRONT, 4, 6, mouth);
        if (((seed >> 7) & 1L) != 0L) { // angoli del sorriso
            c.facePx(HEAD, FRONT, 2, 6, skinDark);
            c.facePx(HEAD, FRONT, 5, 6, skinDark);
        }
        drawFaceDetail(c, female, age, faceDetail, hair, hairDark, skin, mouth);
        drawHairOverlay(c, female, hairStyle, hair, hairDark);

        // ---------- torso ----------
        c.fillBox(BODY, top);
        drawPattern(c, pattern, top, accent);
        c.faceRect(BODY, FRONT, 3, 0, 2, 1, skin, false); // collo
        if ((female && (hairStyle == 0 || hairStyle == 5))
                || (!female && hairStyle == 7)) { // capelli lunghi sulla schiena
            int rows = female && hairStyle == 0 ? 6 : 5;
            c.faceRect(BODY, BACK, 0, 0, 8, rows, hair, true);
            c.faceRect(BODY, BACK, 0, rows, 8, 1, hairDark, true);
        }
        if (female && hairStyle == 2) { // coda
            c.faceRect(BODY, BACK, 3, 0, 2, 8, hair, true);
            c.facePx(BODY, BACK, 3, 8, hairDark);
            c.facePx(BODY, BACK, 4, 8, hairDark);
        }
        if (female && hairStyle == 4) { // treccia
            for (int i = 0; i < 9; i++) {
                c.faceRect(BODY, BACK, 5, i, 2, 1, i % 2 == 0 ? hair : hairDark, true);
            }
        }
        if (female && hairStyle == 7) { // codine
            c.faceRect(BODY, BACK, 1, 0, 2, 5, hair, true);
            c.faceRect(BODY, BACK, 5, 0, 2, 5, hair, true);
        }

        // ---------- braccia ----------
        int sleeveRows = sleeve == 0 ? 10 : sleeve == 1 ? 4 : 1; // lunga/corta/smanicata
        int sleeveColor = pattern == 5 ? accent : top;
        for (int[] arm : new int[][]{R_ARM, L_ARM}) {
            c.fillBox(arm, skin);
            for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                c.faceRect(arm, face, 0, 0, 4, sleeveRows, sleeveColor, true);
                if (sleeveRows > 1) { // polsino accento
                    c.faceRect(arm, face, 0, sleeveRows - 1, 4, 1, accent, false);
                }
            }
            c.faceRect(arm, TOP, 0, 0, 4, 4, sleeveColor, true);
            c.faceRect(arm, BOTTOM, 0, 0, 4, 4, skinDark, false);
        }

        // ---------- gambe ----------
        boolean skirt = female && bottomStyle == 3 && age != AGE_CHILD;
        int pantRows = skirt ? 7 : bottomStyle == 1 ? 6 : bottomStyle == 3 ? 9 : 10;
        for (int[] leg : new int[][]{R_LEG, L_LEG}) {
            c.fillBox(leg, skin);
            for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                c.faceRect(leg, face, 0, 0, 4, pantRows, bottom, true);
                if (bottomStyle == 2 && (face == WEST || face == EAST)) {
                    c.faceRect(leg, face, 1, 0, 1, pantRows, accent, false);
                }
                if (bottomStyle == 3 && !skirt) { // risvolto
                    c.faceRect(leg, face, 0, 9, 4, 1, shade(bottom, 1.25), false);
                }
                c.faceRect(leg, face, 0, 10, 4, 2, shoe, true);
                c.faceRect(leg, face, 0, 11, 4, 1, shade(shoe, 0.75), false);
            }
            c.faceRect(leg, TOP, 0, 0, 4, 4, bottom, true);
            c.faceRect(leg, BOTTOM, 0, 0, 4, 4, shade(shoe, 0.6), false);
        }
        if (skirt) { // orlo della gonna sul torso
            for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                int w = face == FRONT || face == BACK ? 8 : 4;
                c.faceRect(BODY, face, 0, 11, w, 1, bottom, true);
            }
        }

        drawAccessory(c, accessory, accent);
        return c.px;
    }

    private static int weightedHair(Rng rng) {
        int total = 0;
        for (int w : HAIR_WEIGHTS) total += w;
        int roll = rng.next(total);
        int idx = 0;
        while (roll >= HAIR_WEIGHTS[idx]) {
            roll -= HAIR_WEIGHTS[idx];
            idx++;
        }
        return idx;
    }

    private static void drawPattern(Canvas c, int pattern, int top, int accent) {
        switch (pattern) {
            case 1 -> { // banda sul petto
                for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                    int w = face == FRONT || face == BACK ? 8 : 4;
                    c.faceRect(BODY, face, 0, 3, w, 2, accent, true);
                }
            }
            case 2 -> { // riga centrale
                c.faceRect(BODY, FRONT, 3, 0, 2, 12, accent, true);
                c.faceRect(BODY, BACK, 3, 0, 2, 12, shade(accent, 0.9), true);
            }
            case 3 -> { // quadri
                int plaid = blend(top, accent, 0.55);
                for (int face : new int[]{FRONT, BACK}) {
                    for (int x : new int[]{1, 4, 6}) {
                        c.faceRect(BODY, face, x, 0, 1, 12, plaid, false);
                    }
                    for (int y : new int[]{2, 6, 10}) {
                        c.faceRect(BODY, face, 0, y, 8, 1, plaid, false);
                    }
                }
                for (int face : new int[]{WEST, EAST}) {
                    c.faceRect(BODY, face, 1, 0, 1, 12, plaid, false);
                    for (int y : new int[]{2, 6, 10}) {
                        c.faceRect(BODY, face, 0, y, 4, 1, plaid, false);
                    }
                }
            }
            case 4 -> { // bottoni + colletto
                int dark = shade(top, 0.55);
                for (int y = 1; y < 12; y += 2) {
                    c.facePx(BODY, FRONT, 3, y, dark);
                    c.facePx(BODY, FRONT, 4, y, dark);
                }
                c.faceRect(BODY, FRONT, 2, 0, 1, 2, accent, false);
                c.faceRect(BODY, FRONT, 5, 0, 1, 2, accent, false);
                c.faceRect(BODY, BACK, 0, 0, 8, 1, accent, false);
            }
            case 5 -> { // due toni: sprone accento
                for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                    int w = face == FRONT || face == BACK ? 8 : 4;
                    c.faceRect(BODY, face, 0, 0, w, 3, accent, true);
                }
            }
            default -> { // tinta unita: colletto accento
                c.faceRect(BODY, FRONT, 2, 0, 1, 1, accent, false);
                c.faceRect(BODY, FRONT, 5, 0, 1, 1, accent, false);
                c.faceRect(BODY, BACK, 0, 0, 8, 1, accent, false);
                c.faceRect(BODY, WEST, 0, 0, 4, 1, accent, false);
                c.faceRect(BODY, EAST, 0, 0, 4, 1, accent, false);
            }
        }
        for (int face : new int[]{FRONT, BACK, WEST, EAST}) { // orlo inferiore
            int w = face == FRONT || face == BACK ? 8 : 4;
            c.faceRect(BODY, face, 0, 11, w, 1, shade(top, 0.8), true);
        }
    }

    private static void drawFaceDetail(Canvas c, boolean female, int age, int detail,
                                       int hair, int hairDark, int skin, int mouth) {
        if (age == AGE_CHILD || female) {
            int d = detail % 4;
            if (d == 1 || d == 3) { // lentiggini
                int freckle = blend(skin, 0x8A5A34, 0.6);
                int[][] spots = {{1, 5}, {2, 5}, {5, 5}, {6, 5}, {3, 4}, {4, 4}};
                for (int[] s : spots) {
                    if ((s[0] + s[1]) % 2 == 0) c.facePx(HEAD, FRONT, s[0], s[1], freckle);
                }
            }
            if (d == 2 || d == 3) { // rossore
                int blush = blend(skin, 0xD97A72, 0.45);
                c.faceRect(HEAD, FRONT, 0, 5, 2, 1, blush, false);
                c.faceRect(HEAD, FRONT, 6, 5, 2, 1, blush, false);
            }
            return;
        }
        int beard = detail % 5;
        if (age == AGE_TEEN && beard > 1) beard = (beard == 2 || beard == 4) ? 1 : 0;
        switch (beard) {
            case 1 -> { // barba incolta
                int stubble = blend(skin, hair, 0.55);
                for (int x = 0; x < 8; x++) {
                    for (int y = 6; y <= 7; y++) {
                        if ((x * 3 + y * 5) % 3 != 0) c.facePx(HEAD, FRONT, x, y, stubble);
                    }
                }
                int side = blend(skin, hair, 0.5);
                c.faceRect(HEAD, WEST, 0, 7, 8, 1, side, false);
                c.faceRect(HEAD, EAST, 0, 7, 8, 1, side, false);
            }
            case 2 -> { // barba piena
                c.faceRect(HEAD, FRONT, 0, 5, 2, 3, hair, true);
                c.faceRect(HEAD, FRONT, 6, 5, 2, 3, hair, true);
                c.faceRect(HEAD, FRONT, 0, 7, 8, 1, hair, true);
                c.faceRect(HEAD, FRONT, 2, 5, 4, 1, hair, false); // baffi
                c.facePx(HEAD, FRONT, 2, 6, hair);
                c.facePx(HEAD, FRONT, 5, 6, hair);
                c.facePx(HEAD, FRONT, 3, 6, mouth);
                c.facePx(HEAD, FRONT, 4, 6, mouth);
                for (int face : new int[]{WEST, EAST, BACK}) {
                    c.faceRect(HEAD, face, 0, 5, 8, 3, hair, true);
                }
            }
            case 3 -> { // pizzetto
                c.faceRect(HEAD, FRONT, 2, 5, 4, 1, hair, false);
                c.faceRect(HEAD, FRONT, 2, 6, 1, 2, hair, true);
                c.faceRect(HEAD, FRONT, 5, 6, 1, 2, hair, true);
                c.faceRect(HEAD, FRONT, 3, 7, 2, 1, hair, false);
                c.facePx(HEAD, FRONT, 3, 6, mouth);
                c.facePx(HEAD, FRONT, 4, 6, mouth);
            }
            case 4 -> c.faceRect(HEAD, FRONT, 2, 5, 4, 1, hairDark, false); // baffi
            default -> {
                // niente barba
            }
        }
    }

    private static void drawHair(Canvas c, boolean female, int style, int hair, int hairDark) {
        if (!female) {
            if (style == 4) { // mohawk
                c.faceRect(HEAD, TOP, 3, 0, 2, 8, hair, true);
                c.faceRect(HEAD, FRONT, 3, 0, 2, 2, hair, false);
                c.faceRect(HEAD, BACK, 3, 0, 2, 5, hair, true);
                return;
            }
            if (style == 5) { // calvo con corona
                for (int face : new int[]{WEST, EAST, BACK}) {
                    c.faceRect(HEAD, face, 0, 2, 8, 3, hair, true);
                }
                return;
            }
            c.faceRect(HEAD, TOP, 0, 0, 8, 8, hair, true);
            int fringe = style == 1 ? 1 : 2;
            c.faceRect(HEAD, FRONT, 0, 0, 8, fringe, hair, true);
            if (style == 2) { // frangia a punte
                for (int x : new int[]{0, 2, 4, 6}) c.facePx(HEAD, FRONT, x, 2, hair);
                c.facePx(HEAD, FRONT, 3, 3, hair);
            }
            if (style == 3) c.faceRect(HEAD, FRONT, 0, 2, 5, 1, hair, false); // riga
            if (style == 6) { // ricci
                for (int x = 0; x < 8; x += 2) {
                    c.facePx(HEAD, FRONT, x, 2, x % 4 == 0 ? hair : hairDark);
                }
            }
            int side = switch (style) {
                case 0, 3 -> 3;
                case 1 -> 2;
                case 2 -> 4;
                case 6 -> 5;
                default -> 8; // 7 lungo
            };
            c.faceRect(HEAD, WEST, 0, 0, 8, side, hair, true);
            c.faceRect(HEAD, EAST, 0, 0, 8, style == 3 ? side - 1 : side, hair, true);
            int back = switch (style) {
                case 0, 3 -> 4;
                case 1 -> 3;
                case 2 -> 5;
                case 6 -> 6;
                default -> 8;
            };
            c.faceRect(HEAD, BACK, 0, 0, 8, back, hair, true);
            if (style == 7) { // ciocche frontali lunghe
                c.faceRect(HEAD, FRONT, 0, 2, 1, 5, hair, true);
                c.faceRect(HEAD, FRONT, 7, 2, 1, 5, hair, true);
            }
            return;
        }
        // femminile
        c.faceRect(HEAD, TOP, 0, 0, 8, 8, hair, true);
        if (style == 6) { // pixie
            c.faceRect(HEAD, FRONT, 0, 0, 8, 2, hair, true);
            c.faceRect(HEAD, FRONT, 0, 2, 6, 1, hair, false);
            c.faceRect(HEAD, WEST, 0, 0, 8, 5, hair, true);
            c.faceRect(HEAD, EAST, 0, 0, 8, 3, hair, true);
            c.faceRect(HEAD, BACK, 0, 0, 8, 4, hair, true);
            return;
        }
        int fringe = style == 1 || style == 7 ? 3 : 2;
        c.faceRect(HEAD, FRONT, 0, 0, 8, fringe, hair, true);
        int side = switch (style) {
            case 0, 5, 7 -> 8;
            case 1 -> 7;
            case 2 -> 4;
            case 3 -> 3;
            default -> 5; // 4 treccia
        };
        int back = switch (style) {
            case 0, 5 -> 8;
            case 1 -> 7;
            case 2, 3 -> 4;
            case 7 -> 6;
            default -> 6; // 4 treccia
        };
        c.faceRect(HEAD, WEST, 0, 0, 8, side, hair, true);
        c.faceRect(HEAD, EAST, 0, 0, 8, side, hair, true);
        c.faceRect(HEAD, BACK, 0, 0, 8, back, hair, true);
        if (style == 0 || style == 5) { // ciocche frontali
            c.faceRect(HEAD, FRONT, 0, 2, 1, 6, hair, true);
            c.faceRect(HEAD, FRONT, 7, 2, 1, 6, hair, true);
        }
        if (style == 4) c.faceRect(HEAD, FRONT, 7, 2, 1, 4, hair, true);
        if (style == 2) c.faceRect(HEAD, BACK, 3, 4, 2, 4, hair, true); // base coda
        if (style == 5) { // onde: bordo irregolare
            for (int x = 1; x < 8; x += 2) c.facePx(HEAD, BACK, x, 7, hairDark);
        }
    }

    private static void drawHairOverlay(Canvas c, boolean female, int style,
                                        int hair, int hairDark) {
        if (!female && style == 5) return; // calvo: niente volume
        if (!female && style == 4) { // mohawk rialzato
            c.faceRect(HAT, TOP, 3, 0, 2, 8, hair, true);
            c.faceRect(HAT, FRONT, 3, 0, 2, 1, hair, false);
            c.faceRect(HAT, BACK, 3, 0, 2, 4, hair, true);
            return;
        }
        c.faceRect(HAT, TOP, 0, 0, 8, 8, hair, true);
        if (female && style == 3) { // chignon
            c.faceRect(HAT, TOP, 2, 5, 4, 3, hairDark, true);
            c.faceRect(HAT, BACK, 2, 0, 4, 2, hairDark, true);
        }
        boolean longHair = (female && (style == 0 || style == 1 || style == 5 || style == 7))
                || (!female && style == 7);
        int sideRows = longHair ? 6 : (female || style == 2 || style == 6) ? 3 : 2;
        if (!female && style == 1) sideRows = 1;
        c.faceRect(HAT, WEST, 0, 0, 8, sideRows, hair, true);
        c.faceRect(HAT, EAST, 0, 0, 8, sideRows, hair, true);
        c.faceRect(HAT, BACK, 0, 0, 8, sideRows + 1, hair, true);
        c.faceRect(HAT, FRONT, 0, 0, 8, 1, hair, true);
        if (female && (style == 1 || style == 7)) {
            c.faceRect(HAT, FRONT, 0, 1, 8, 1, hair, true);
        }
        if (!female && style == 2) {
            for (int x : new int[]{1, 3, 5}) c.facePx(HAT, FRONT, x, 1, hair);
        }
    }

    private static void drawAccessory(Canvas c, int accessory, int accent) {
        switch (accessory) {
            case 1 -> { // cappellino
                int cap = shade(accent, 0.85);
                c.faceRect(HAT, TOP, 0, 0, 8, 8, cap, true);
                for (int face : new int[]{WEST, EAST, BACK, FRONT}) {
                    c.faceRect(HAT, face, 0, 0, 8, 2, cap, true);
                }
                c.faceRect(HAT, FRONT, 1, 2, 6, 1, shade(cap, 0.75), false); // visiera
            }
            case 2 -> { // fascia
                for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                    c.faceRect(HAT, face, 0, 1, 8, 1, accent, false);
                }
            }
            case 3 -> { // sciarpa
                for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                    int w = face == FRONT || face == BACK ? 8 : 4;
                    c.faceRect(BODY, face, 0, 0, w, 2, accent, true);
                }
                c.faceRect(BODY, FRONT, 5, 2, 2, 4, accent, true);
                c.faceRect(BODY, FRONT, 5, 6, 2, 1, shade(accent, 0.7), false);
            }
            case 4 -> { // grembiule
                int canvas = 0xE3D7BE;
                c.faceRect(BODY, FRONT, 1, 3, 6, 9, canvas, true);
                c.faceRect(BODY, FRONT, 1, 0, 1, 3, shade(canvas, 0.85), false);
                c.faceRect(BODY, FRONT, 6, 0, 1, 3, shade(canvas, 0.85), false);
                c.faceRect(BODY, FRONT, 2, 8, 4, 1, accent, false); // tasca
                c.faceRect(BODY, FRONT, 2, 9, 4, 2, shade(canvas, 0.92), true);
                c.faceRect(BODY, BACK, 0, 7, 8, 1, shade(canvas, 0.85), false);
            }
            case 5 -> { // cintura
                for (int face : new int[]{FRONT, BACK, WEST, EAST}) {
                    int w = face == FRONT || face == BACK ? 8 : 4;
                    c.faceRect(BODY, face, 0, 10, w, 1, 0x4A3220, false);
                }
                c.faceRect(BODY, FRONT, 3, 10, 2, 1, 0xD9A441, false); // fibbia
            }
            case 6 -> { // occhiali
                int frame = 0x2E2A26;
                for (int x : new int[]{0, 3, 4, 7}) c.facePx(HAT, FRONT, x, 4, frame);
                c.faceRect(HAT, FRONT, 1, 3, 2, 1, frame, false);
                c.faceRect(HAT, FRONT, 5, 3, 2, 1, frame, false);
                c.faceRect(HAT, FRONT, 1, 5, 2, 1, frame, false);
                c.faceRect(HAT, FRONT, 5, 5, 2, 1, frame, false);
                c.faceRect(HAT, WEST, 0, 4, 8, 1, frame, false);
                c.faceRect(HAT, EAST, 0, 4, 8, 1, frame, false);
            }
            case 7 -> { // ciondolo
                c.facePx(BODY, FRONT, 2, 1, 0x3A342C);
                c.facePx(BODY, FRONT, 5, 1, 0x3A342C);
                c.faceRect(BODY, FRONT, 3, 2, 2, 2, accent, false);
                c.facePx(BODY, FRONT, 3, 2, shade(accent, 1.3));
            }
            default -> {
                // nessun accessorio
            }
        }
    }

    private static int shade(int rgb, double factor) {
        int r = Math.min(255, (int) (((rgb >> 16) & 255) * factor));
        int g = Math.min(255, (int) (((rgb >> 8) & 255) * factor));
        int b = Math.min(255, (int) ((rgb & 255) * factor));
        return (r << 16) | (g << 8) | b;
    }

    private static int blend(int a, int b, double t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return (r << 16) | (g << 8) | bl;
    }

    /** RNG SplitMix64: stabile tra sessioni/client, nessuna allocazione. */
    private static final class Rng {
        private long state;

        Rng(long seed) {
            this.state = seed;
        }

        int next(int bound) {
            state += 0x9E3779B97F4A7C15L;
            long z = state;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z = z ^ (z >>> 31);
            return (int) ((z >>> 11) % bound);
        }
    }

    /** Tela 64x64 ARGB con helper per box UV del layout skin player. */
    private static final class Canvas {
        final int[] px = new int[64 * 64];
        private final long seed;

        Canvas(long seed) {
            this.seed = seed;
        }

        private int noise(int x, int y) {
            long z = seed ^ (x * 374761393L + y * 668265263L);
            z += 0x9E3779B97F4A7C15L;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            z = z ^ (z >>> 31);
            return (int) Long.remainderUnsigned(z, 13) - 6;
        }

        void set(int x, int y, int rgb, boolean noise) {
            if (x < 0 || x >= 64 || y < 0 || y >= 64) return;
            if (noise) {
                int d = noise(x, y);
                int r = Math.max(0, Math.min(255, ((rgb >> 16) & 255) + d));
                int g = Math.max(0, Math.min(255, ((rgb >> 8) & 255) + d));
                int b = Math.max(0, Math.min(255, (rgb & 255) + d));
                rgb = (r << 16) | (g << 8) | b;
            }
            px[y * 64 + x] = 0xFF000000 | rgb;
        }

        void rect(int x, int y, int w, int h, int rgb, boolean noise) {
            for (int yy = y; yy < y + h; yy++) {
                for (int xx = x; xx < x + w; xx++) set(xx, yy, rgb, noise);
            }
        }

        /** Coordinate {x, y, w, h} della faccia nel layout skin. */
        private int[] faceCoords(int[] part, int face) {
            int u = part[0], v = part[1], w = part[2], h = part[3], d = part[4];
            return switch (face) {
                case TOP -> new int[]{u + d, v, w, d};
                case BOTTOM -> new int[]{u + d + w, v, w, d};
                case WEST -> new int[]{u, v + d, d, h};
                case FRONT -> new int[]{u + d, v + d, w, h};
                case EAST -> new int[]{u + d + w, v + d, d, h};
                default -> new int[]{u + d + w + d, v + d, w, h}; // BACK
            };
        }

        void fillBox(int[] part, int rgb) {
            for (int face = 0; face < 6; face++) {
                int[] f = faceCoords(part, face);
                rect(f[0], f[1], f[2], f[3], shade(rgb, FACE_SHADE[face]), true);
            }
        }

        void faceRect(int[] part, int face, int dx, int dy, int w, int h,
                      int rgb, boolean noise) {
            int[] f = faceCoords(part, face);
            rect(f[0] + dx, f[1] + dy, w, h, shade(rgb, FACE_SHADE[face]), noise);
        }

        void facePx(int[] part, int face, int dx, int dy, int rgb) {
            int[] f = faceCoords(part, face);
            set(f[0] + dx, f[1] + dy, shade(rgb, FACE_SHADE[face]), false);
        }
    }
}
