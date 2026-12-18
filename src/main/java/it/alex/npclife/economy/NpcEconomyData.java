package it.alex.npclife.economy;

import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

/**
 * Dati economici di un NPC (design_economia.md §2-3, §9): portafoglio in
 * smeraldi interi (slot logico dedicato, salvato in NBT dentro NpcEntity
 * tramite l'hook in integrazione_economia.patch.md), tratto imprenditoriale,
 * datore di lavoro/ruolo/salario, reputazione personale.
 *
 * Compatibilita' v1: tag senza chiavi Eco* = default (portafoglio 0, tratto
 * -1 = "da assegnare alla prima occasione", nessun datore). Le chiavi hanno
 * prefisso Eco per non collidere con quelle esistenti di NpcEntity.
 *
 * Tutti i movimenti di denaro sono tutto-o-niente: spend/earn ritornano
 * false senza mutare se il saldo o il tetto non lo permettono.
 */
public final class NpcEconomyData {
    public int walletEmeralds;
    /** 0..100; -1 = non ancora assegnato (NPC v1 o appena creato). */
    public int entrepreneurTrait = -1;
    public UUID employerBusinessId;         // null = non dipendente
    public BusinessData.Role role;          // valido solo se dipendente
    public int dailySalary;
    public int personalReputation;          // -100..100
    /** Cache dell'impresa posseduta; va sempre validata contro il registro. */
    public UUID ownedBusinessId;

    public boolean isEmployed() { return employerBusinessId != null; }

    public boolean canSpend(int amount) {
        return amount > 0 && walletEmeralds >= amount;
    }

    public boolean spend(int amount) {
        if (!canSpend(amount)) return false;
        walletEmeralds -= amount;
        return true;
    }

    public boolean canEarn(int amount, EconomyConfig cfg) {
        if (cfg == null || amount <= 0) return false;
        // Confronto senza somma: wallet+amount puo' andare in overflow con
        // valori NBT/config fuori scala e far passare un earn illegale.
        return walletEmeralds <= cfg.maxWalletEmeralds - amount;
    }

    /** Quanto puo' ancora ricevere il portafoglio (mai negativo). */
    public int walletRoom(EconomyConfig cfg) {
        if (cfg == null) return 0;
        return Math.max(0, cfg.maxWalletEmeralds - Math.max(0, walletEmeralds));
    }

    public boolean earn(int amount, EconomyConfig cfg) {
        if (!canEarn(amount, cfg)) return false;
        walletEmeralds += amount;
        return true;
    }

    public void clearEmployment() {
        employerBusinessId = null;
        role = null;
        dailySalary = 0;
    }

    // ---------- NBT dentro il tag entita' di NpcEntity ----------

    public void saveTo(CompoundTag tag) {
        tag.putInt("EcoWallet", walletEmeralds);
        tag.putInt("EcoTrait", entrepreneurTrait);
        tag.putInt("EcoSalary", dailySalary);
        tag.putInt("EcoReputation", personalReputation);
        if (employerBusinessId != null) tag.putUUID("EcoEmployer", employerBusinessId);
        if (role != null) tag.putString("EcoRole", role.name());
        if (ownedBusinessId != null) tag.putUUID("EcoOwnedBusiness", ownedBusinessId);
    }

    public void loadFrom(CompoundTag tag) {
        // Clamp difensivi: un NBT corrotto/manomesso non crea denaro.
        walletEmeralds = clamp(tag.getInt("EcoWallet"), 0, 100000);
        entrepreneurTrait = tag.contains("EcoTrait")
                ? clamp(tag.getInt("EcoTrait"), -1, 100) : -1;
        dailySalary = clamp(tag.getInt("EcoSalary"), 0, 1000);
        personalReputation = clamp(tag.getInt("EcoReputation"), -100, 100);
        employerBusinessId = tag.hasUUID("EcoEmployer") ? tag.getUUID("EcoEmployer") : null;
        ownedBusinessId = tag.hasUUID("EcoOwnedBusiness") ? tag.getUUID("EcoOwnedBusiness") : null;
        role = null;
        if (employerBusinessId != null && tag.contains("EcoRole")) {
            try {
                role = BusinessData.Role.valueOf(tag.getString("EcoRole"));
            } catch (IllegalArgumentException e) {
                role = BusinessData.Role.CLERK;
            }
        }
        if (employerBusinessId == null) dailySalary = 0;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
