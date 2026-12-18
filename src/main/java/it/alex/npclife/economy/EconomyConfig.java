package it.alex.npclife.economy;

/**
 * Default economia/business v2 base (design_economia.md §2, §10-11).
 * Adattata da staging_economia: aggiunti tetti anti-duplicazione, orari e
 * limiti di transazione. I valori veri arrivano da NpcLifeConfig tramite
 * l'hook descritto in integrazione_economia.patch.md (factory in
 * NpcLifeConfig.economyConfig()); qui restano solo i default, cosi' il
 * package economy compila anche prima dell'integrazione nei file condivisi.
 */
public final class EconomyConfig {
    public boolean economyEnabled = true;

    // --- Tetti strutturali (performance, design §11) ---
    public int maxBusinessesPerCamp = 4;
    /** v2: al massimo 1 dipendente usato dall'hook, tetto duro comunque 3. */
    public int maxEmployeesPerShop = 3;
    /** v3: filiali oltre la sede. Non usato in v2. */
    public int maxBranchesPerBusiness = 5;
    /** v3: carovane merci. Non usato in v2. */
    public int maxCaravansPerCamp = 2;

    // --- Capitali e salari (smeraldi veri, mai generati dal nulla) ---
    public int stallCapitalEmeralds = 8;        // capitale per bancarella
    public int shopCapitalEmeralds = 32;        // riserva per diventare negozio
    /** v3: capitale per filiale. Non usato in v2. */
    public int branchCapitalEmeralds = 64;
    public int baseDailySalary = 2;             // smeraldi/giorno dipendente
    public int entrepreneurTraitThreshold = 65; // tratto 0..100 per fondare
    public int bankruptcyGraceDays = 5;         // giorni in rosso prima di chiudere

    /**
     * Dotazione iniziale una tantum di un NPC nuovo ("risparmi di viaggio"),
     * assegnata una sola volta insieme al kit iniziale: e' l'unica immissione
     * di smeraldi nel sistema oltre a quelli del player, dichiarata e limitata.
     */
    public int startingWalletEmeralds = 6;
    /** Tetti anti-accumulo/anti-duplicazione: oltre, le transazioni si rifiutano. */
    public int maxWalletEmeralds = 128;
    public int maxCapitalEmeralds = 512;
    public int maxStockPerItem = 256;

    // --- Prezzi (design §2: movimento lento, 1 aggiornamento/giorno) ---
    public double priceStepPerDay = 0.15;       // max variazione prezzo/giorno
    /** Prezzo ingrosso = frazione del prezzo al dettaglio del pacco. */
    public double wholesaleFraction = 0.6;

    // --- Orari negozio (dayTime vanilla: 0=alba, 6000=mezzogiorno, 12000=tramonto) ---
    public long shopOpenDayTime = 0;
    public long shopCloseDayTime = 11000;       // sera: rientro a casa (come NpcEntity)
    public long innCloseDayTime = 13000;        // locanda: anche la sera

    // --- Limiti transazioni / tick (performance e anti-farm) ---
    /** Pausa minima tra due scambi col player sulla stessa impresa. */
    public int playerTradeCooldownTicks = 20;
    /** Pacchi per click: il player compra/vende 1 pacco alla volta. */
    public int maxBundlesPerPlayerTrade = 1;
    /** Pacchi per consegna del fornitore locale (al massimo 1 consegna/giorno). */
    public int supplierDeliveryBundles = 2;
    /** Conversioni di magazzino al giorno (es. 3 grano -> 1 pane). */
    public int processingPerDay = 8;
    /** Giorni di salario non pagato prima che il dipendente si licenzi. */
    public int unpaidDaysBeforeQuit = 3;

    private EconomyConfig() {}

    public static EconomyConfig defaults() { return new EconomyConfig(); }
}
