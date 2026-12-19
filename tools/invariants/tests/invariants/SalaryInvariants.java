package invariants;

import it.alex.npclife.economy.BusinessData;
import it.alex.npclife.economy.EconomyConfig;
import it.alex.npclife.economy.EconomyService;
import it.alex.npclife.economy.NpcEconomyData;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static invariants.Harness.check;
import static invariants.Harness.checkEq;
import static invariants.Harness.probe;
import static invariants.Harness.section;

/**
 * Stipendi: mai doppi lo stesso giorno (idempotenza per giorno), niente
 * catch-up, conservazione cassa<->portafoglio, arretrati mai persi in
 * silenzio finche' il contratto esiste.
 */
public final class SalaryInvariants {
    private SalaryInvariants() {}

    private static BusinessData business(int capital) {
        BusinessData b = new BusinessData();
        b.sector = BusinessData.Sector.BAKERY;
        b.stage = BusinessData.Stage.SHOP;
        b.brandName = "Test";
        b.ownerId = UUID.randomUUID();
        b.campCenter = new BlockPos(0, 64, 0);
        b.shopPos = new BlockPos(2, 64, 2);
        b.capitalEmeralds = capital;
        return b;
    }

    public static void run() {
        section("Stipendi: assunzione");
        EconomyConfig cfg = EconomyConfig.defaults();
        BusinessData shop = business(100);
        UUID employeeId = UUID.randomUUID();
        NpcEconomyData employee = new NpcEconomyData();
        check("hire imposta entrambi i lati del contratto",
                EconomyService.hire(shop, employeeId, employee,
                        BusinessData.Role.CLERK, 2, 10, cfg)
                && shop.isEmployee(employeeId)
                && shop.id.equals(employee.employerBusinessId)
                && employee.dailySalary == 2
                && shop.employee(employeeId).lastPaidDay == 10);
        check("hire stesso NPC due volte nella stessa impresa rifiutato",
                !EconomyService.hire(shop, employeeId, employee,
                        BusinessData.Role.CLERK, 2, 10, cfg)
                && shop.employees.size() == 1);
        BusinessData otherShop = business(100);
        check("hire NPC gia' dipendente altrove rifiutato (un solo datore)",
                !EconomyService.hire(otherShop, employeeId, employee,
                        BusinessData.Role.CLERK, 2, 10, cfg)
                && otherShop.employees.isEmpty());
        NpcEconomyData ownerData = new NpcEconomyData();
        ownerData.ownedBusinessId = UUID.randomUUID();
        check("hire proprietario di un'impresa rifiutato",
                !EconomyService.hire(otherShop, UUID.randomUUID(), ownerData,
                        BusinessData.Role.CLERK, 2, 10, cfg));
        check("hire del proprietario nella propria impresa rifiutato",
                !EconomyService.hire(shop, shop.ownerId, new NpcEconomyData(),
                        BusinessData.Role.CLERK, 2, 10, cfg));
        check("hire salario 0/negativo rifiutato",
                !EconomyService.hire(otherShop, UUID.randomUUID(), new NpcEconomyData(),
                        BusinessData.Role.CLERK, 0, 10, cfg)
                && !EconomyService.hire(otherShop, UUID.randomUUID(), new NpcEconomyData(),
                        BusinessData.Role.CLERK, -2, 10, cfg));
        BusinessData closed = business(100);
        closed.stage = BusinessData.Stage.CLOSED;
        check("hire in impresa chiusa rifiutato",
                !EconomyService.hire(closed, UUID.randomUUID(), new NpcEconomyData(),
                        BusinessData.Role.CLERK, 2, 10, cfg));

        section("Stipendi: idempotenza giornaliera");
        Map<UUID, NpcEconomyData> dataById = Map.of(employeeId, employee);
        EconomyService.payDailySalaries(shop, dataById, 10, cfg);
        check("giorno di assunzione: nessuno stipendio (matura il giorno dopo)",
                employee.walletEmeralds == 0 && shop.capitalEmeralds == 100);
        EconomyService.payDailySalaries(shop, dataById, 11, cfg);
        check("giorno dopo: un salario, cassa->portafoglio conservato",
                employee.walletEmeralds == 2 && shop.capitalEmeralds == 98);
        for (int i = 0; i < 5; i++) {
            EconomyService.payDailySalaries(shop, dataById, 11, cfg);
        }
        check("payDailySalaries ripetuto lo stesso giorno: mai doppio stipendio",
                employee.walletEmeralds == 2 && shop.capitalEmeralds == 98);
        EconomyService.payDailySalaries(shop, dataById, 9, cfg);
        check("giorno nel passato: no-op", employee.walletEmeralds == 2);
        EconomyService.payDailySalaries(shop, dataById, 21, cfg);
        check("salto di 10 giorni: un solo salario, niente catch-up",
                employee.walletEmeralds == 4 && shop.capitalEmeralds == 96
                && shop.employee(employeeId).lastPaidDay == 21);
        check("payDailySalaries su impresa chiusa/null: no-op senza crash",
                EconomyService.payDailySalaries(closed, dataById, 99, cfg).isEmpty()
                && EconomyService.payDailySalaries(null, dataById, 99, cfg).isEmpty()
                && EconomyService.payDailySalaries(shop, null, 99, cfg).isEmpty());

        section("Stipendi: arretrati e casi limite");
        // Cassa insufficiente: pagamento parziale, resto dovuto, poi saldato.
        BusinessData poorShop = business(100);
        UUID poorId = UUID.randomUUID();
        NpcEconomyData poorEmployee = new NpcEconomyData();
        EconomyService.hire(poorShop, poorId, poorEmployee, BusinessData.Role.CLERK, 2, 0, cfg);
        // hire richiede una settimana di cassa: forziamo lo scenario post-assunzione.
        poorShop.capitalEmeralds = 1;
        Map<UUID, NpcEconomyData> poorData = Map.of(poorId, poorEmployee);
        EconomyService.payDailySalaries(poorShop, poorData, 1, cfg);
        BusinessData.EmployeeRecord poorRecord = poorShop.employee(poorId);
        check("cassa insufficiente: parziale pagato, resto in owedEmeralds, mai negativo",
                poorEmployee.walletEmeralds == 1 && poorShop.capitalEmeralds == 0
                && poorRecord.owedEmeralds == 1 && poorRecord.unpaidDays == 1);
        poorShop.capitalEmeralds = 10;
        EconomyService.payDailySalaries(poorShop, poorData, 2, cfg);
        check("arretrato saldato il giorno dopo insieme al salario (1+2)",
                poorEmployee.walletEmeralds == 4 && poorShop.capitalEmeralds == 7
                && poorRecord.owedEmeralds == 0 && poorRecord.unpaidDays == 0);

        // Portafoglio pieno: nessun torto del datore, arretrato conservato.
        BusinessData richShop = business(100);
        UUID richId = UUID.randomUUID();
        NpcEconomyData richEmployee = new NpcEconomyData();
        richEmployee.walletEmeralds = cfg.maxWalletEmeralds;
        EconomyService.hire(richShop, richId, richEmployee, BusinessData.Role.CLERK, 2, 0, cfg);
        Map<UUID, NpcEconomyData> richData = Map.of(richId, richEmployee);
        EconomyService.payDailySalaries(richShop, richData, 1, cfg);
        BusinessData.EmployeeRecord richRecord = richShop.employee(richId);
        check("portafoglio pieno: salario resta dovuto, unpaidDays non cresce",
                richEmployee.walletEmeralds == cfg.maxWalletEmeralds
                && richShop.capitalEmeralds == 100
                && richRecord.owedEmeralds == 2 && richRecord.unpaidDays == 0);
        richEmployee.spend(10);
        EconomyService.payDailySalaries(richShop, richData, 2, cfg);
        check("appena c'e' spazio: arretrato + salario pagati insieme",
                richEmployee.walletEmeralds == cfg.maxWalletEmeralds - 10 + 4
                && richRecord.owedEmeralds == 0);

        // Dipendente non caricato: in pausa, nessuna penalita', nessun catch-up.
        BusinessData pausedShop = business(100);
        UUID pausedId = UUID.randomUUID();
        NpcEconomyData pausedEmployee = new NpcEconomyData();
        EconomyService.hire(pausedShop, pausedId, pausedEmployee,
                BusinessData.Role.CLERK, 2, 0, cfg);
        EconomyService.payDailySalaries(pausedShop, Map.of(), 5, cfg);
        check("dipendente non caricato: lastPaidDay fermo, nessuna penalita'",
                pausedShop.employee(pausedId).lastPaidDay == 0
                && pausedShop.employee(pausedId).unpaidDays == 0
                && pausedShop.capitalEmeralds == 100);
        EconomyService.payDailySalaries(pausedShop, Map.of(pausedId, pausedEmployee), 6, cfg);
        check("al ritorno un solo salario, non i giorni in pausa",
                pausedEmployee.walletEmeralds == 2);

        // Dimissioni per salari non pagati.
        BusinessData bankrupt = business(100);
        UUID quitId = UUID.randomUUID();
        NpcEconomyData quitEmployee = new NpcEconomyData();
        EconomyService.hire(bankrupt, quitId, quitEmployee, BusinessData.Role.CLERK, 2, 0, cfg);
        bankrupt.capitalEmeralds = 0;
        Map<UUID, NpcEconomyData> quitData = Map.of(quitId, quitEmployee);
        List<UUID> quit = List.of();
        for (long day = 1; day <= cfg.unpaidDaysBeforeQuit; day++) {
            quit = EconomyService.payDailySalaries(bankrupt, quitData, day, cfg);
        }
        check("dopo unpaidDaysBeforeQuit giorni senza salario: dimissioni e contratto chiuso",
                quit.equals(List.of(quitId)) && !bankrupt.isEmployee(quitId)
                && !quitEmployee.isEmployed() && quitEmployee.dailySalary == 0);

        // endEmployment libera solo il contratto giusto.
        BusinessData shopA = business(100);
        BusinessData shopB = business(100);
        UUID moverId = UUID.randomUUID();
        NpcEconomyData mover = new NpcEconomyData();
        EconomyService.hire(shopA, moverId, mover, BusinessData.Role.CLERK, 2, 0, cfg);
        check("endEmployment su impresa sbagliata non libera il dipendente",
                !EconomyService.endEmployment(shopB, moverId, mover) && mover.isEmployed());
        check("endEmployment corretto rimuove record e libera l'NPC",
                EconomyService.endEmployment(shopA, moverId, mover)
                && !shopA.isEmployee(moverId) && !mover.isEmployed());

        section("Stipendi: fuzz conservazione");
        Random rng = new Random(7);
        String fuzzViolation = null;
        for (int trial = 0; trial < 200 && fuzzViolation == null; trial++) {
            BusinessData b = business(rng.nextInt(200));
            Map<UUID, NpcEconomyData> data = new HashMap<>();
            int employees = 1 + rng.nextInt(3);
            for (int i = 0; i < employees; i++) {
                UUID id = UUID.randomUUID();
                NpcEconomyData d = new NpcEconomyData();
                d.walletEmeralds = rng.nextInt(cfg.maxWalletEmeralds);
                // Record diretti: il fuzz copre anche contratti gia' esistenti.
                BusinessData.EmployeeRecord record = new BusinessData.EmployeeRecord(
                        id, BusinessData.Role.CLERK, 1 + rng.nextInt(5), 0);
                record.owedEmeralds = rng.nextInt(10);
                b.employees.add(record);
                d.employerBusinessId = b.id;
                data.put(id, d);
            }
            long moneyTotal = b.capitalEmeralds
                    + data.values().stream().mapToLong(d -> d.walletEmeralds).sum();
            long day = 0;
            for (int step = 0; step < 60; step++) {
                day += rng.nextInt(3); // giorni uguali, +1, +2: idempotenza inclusa
                if (rng.nextInt(10) == 0) {
                    // Vendita simulata: denaro esterno dichiarato, aggiorna il totale.
                    int income = rng.nextInt(20);
                    b.capitalEmeralds += income;
                    moneyTotal += income;
                }
                EconomyService.payDailySalaries(b, data, day, cfg);
                long nowTotal = b.capitalEmeralds
                        + data.values().stream().mapToLong(d -> d.walletEmeralds).sum();
                boolean negatives = b.capitalEmeralds < 0
                        || data.values().stream().anyMatch(d -> d.walletEmeralds < 0
                                || d.walletEmeralds > cfg.maxWalletEmeralds)
                        || b.employees.stream().anyMatch(e -> e.owedEmeralds < 0);
                if (nowTotal != moneyTotal || negatives) {
                    fuzzViolation = "trial=" + trial + " step=" + step + " day=" + day
                            + " totale atteso=" + moneyTotal + " ottenuto=" + nowTotal
                            + " capital=" + b.capitalEmeralds;
                    break;
                }
            }
        }
        check("fuzz 200 imprese x 60 giorni: denaro conservato, mai negativi/sopra tetto",
                fuzzViolation == null, String.valueOf(fuzzViolation));

        section("Stipendi: probe difesa in profondita'");
        // Record duplicato nella stessa impresa (hire/load lo impediscono, pay no).
        BusinessData dupShop = business(100);
        UUID dupId = UUID.randomUUID();
        NpcEconomyData dupEmployee = new NpcEconomyData();
        dupEmployee.employerBusinessId = dupShop.id;
        dupShop.employees.add(new BusinessData.EmployeeRecord(
                dupId, BusinessData.Role.CLERK, 2, 0));
        dupShop.employees.add(new BusinessData.EmployeeRecord(
                dupId, BusinessData.Role.CLERK, 2, 0));
        EconomyService.payDailySalaries(dupShop, Map.of(dupId, dupEmployee), 1, cfg);
        check("record dipendente duplicato: un solo stipendio al giorno",
                dupEmployee.walletEmeralds == 2);

        // Stesso NPC in due imprese (stato incoerente): entrambi pagano.
        BusinessData shop1 = business(100);
        BusinessData shop2 = business(100);
        UUID doubleId = UUID.randomUUID();
        NpcEconomyData doubleEmployee = new NpcEconomyData();
        EconomyService.hire(shop1, doubleId, doubleEmployee, BusinessData.Role.CLERK, 2, 0, cfg);
        shop2.employees.add(new BusinessData.EmployeeRecord(
                doubleId, BusinessData.Role.CLERK, 3, 0)); // record stantio/copiato
        Map<UUID, NpcEconomyData> doubleData = Map.of(doubleId, doubleEmployee);
        EconomyService.payDailySalaries(shop1, doubleData, 1, cfg);
        EconomyService.payDailySalaries(shop2, doubleData, 1, cfg);
        check("record in due imprese: paga solo il datore vero",
                doubleEmployee.walletEmeralds == 2);

        // Tetto interno sul dovuto: arretrato enorme + salario perde la differenza.
        BusinessData owedShop = business(0);
        UUID owedId = UUID.randomUUID();
        NpcEconomyData owedEmployee = new NpcEconomyData();
        owedEmployee.employerBusinessId = owedShop.id;
        BusinessData.EmployeeRecord owedRecord = new BusinessData.EmployeeRecord(
                owedId, BusinessData.Role.CLERK, 1000, 0);
        owedRecord.owedEmeralds = 100000; // tetto di load
        owedShop.employees.add(owedRecord);
        EconomyConfig patient = EconomyConfig.defaults();
        patient.unpaidDaysBeforeQuit = 100000;
        EconomyService.payDailySalaries(owedShop, Map.of(owedId, owedEmployee), 1, patient);
        check("dovuto arretrato+salario non troncato", owedRecord.owedEmeralds == 101000);
        checkEq("controllo probe: wallet resta 0 in tutti i casi limite sopra",
                0, owedEmployee.walletEmeralds);
    }
}
