# Analisi esterna applicata — filtrata dalla visione di Alex

Data: 2026-12-19. Regola: prendere solo ciò che rafforza NPC intelligenti e mondo vivo graduale. Niente semplificazione dell'intelligenza, niente catch-up statistico finto, niente 20 nuove funzioni: coordinare e rendere solido ciò che esiste.

## Preso e applicato

1. **Coordinamento prima delle nuove funzioni**: audit paralleli su stato/serializzazione, refactor, decisione/memoria, invarianti (`audit_esterna/01..04`).
2. **Stato statico e cambio mondo**: reset watchdog/pregen completato; watchdog estratto in `ServerWatchdog` (prima separazione responsabilità di `CampManager`, 2088→2018 righe) con reset unico.
3. **Serializzazione più solida**:
   - registri campi/commercio sempre nello storage overworld: NPC nel Nether/End non creano registri vuoti né perdono imprese/rotte;
   - `DataVersion=1` in NPC, campi, imprese, rotte;
   - tombstone persistente NPC morti/partiti (max 256): partner/corteggiamento/genitore adottivo lontani vengono chiusi con lutto, senza simulare chi è in chunk scaricato;
   - fornitore morto rimosso da mappa+singolo (`removeSupplier`), stessa istanza al reload;
   - pasto in corso persistito (cibo, attrezzo precedente, tick restanti): niente pasto gratis al reload;
   - load NPC idempotente: inventario azzerato e slot preservati (compatibile col vecchio formato), job/home/food resettati, builds/houses clampati;
   - domanda impresa con giorno (`DemandDay`): una lunga pausa non diventa "ieri";
   - carovana con `groupId`+capo gruppo persistiti, avvio rifiutato se già in viaggio/migrazione o destinazione uguale; solo il capo scambia e conta rotta/relazione/viaggi; rotta solo se entrambi i campi esistono e entro distanza config; guardie dimensione overworld per commercio.
4. **Decisione centrale**: nuove classi pure `brain/` (candidati, contesto, motore utility con impegno/interruzione/ripresa/backoff, memoria esperienze) collegate in `NpcBrainComponent`. A ogni pensiero l'NPC valuta fame, sicurezza, famiglia, viaggio, lavoro, riposo, sociale con urgenza/costi/rischi/memoria; la cascata esistente resta esecutore/fallback. Famiglia critica (figlio affamato) interrompe lavoro/mining diurno; mining resta checkpoint riprendibile. Orologi solo vissuti (delta clampato 400 tick): chunk scaricato = pausa, mai catch-up.
5. **Memoria esperienze che influenza**: luoghi risorse riusciti/vuoti, pericoli da combattimento, aiuto dato/ricevuto (cibo condiviso e ai figli), esiti lavoro/abilità/preferenze; bias e pericolo noto entrano nei candidati. Persistenza limitata e difensiva via `BrainNbt` (mappe primitive, tetti, tipi ignoti ignorati).
6. **Test automatici invarianti**: `tools/invariants/` (228 controlli), `tools/brain/` (132), commercio biomi (166). Le 11 probe note sono diventate asserzioni del comportamento corretto: stipendi non doppi e solo datore vero, dovuto non troncato, niente auto-acquisti, cassa negativa clampata, niente auto-rotte, tetto chunk forzati in memoria, NaN età difensivo, canCourt stesso oggetto rifiutato, drift negativo no-op, save null-safe.

## Scartato / rimandato e perché

- **Avanzamento statistico lontano / catch-up**: scartato, viola la visione "vita vera graduale o pausa".
- **Riscrittura totale, Brain vanilla, ECS**: scartati; refactor incrementale con facciate stabili.
- **Divisione completa NpcEntity/CampManager in un colpo**: rimandata a fasi (piano in `audit_esterna/02_refactor.md`); applicate ora estrazione watchdog + componente cervello, perché una mega-estrazione non verificabile in gioco rischiava regressioni silenziose.
- **Ottimizzazione solo alla fine**: scartata come ordine; performance resta vincolo a ogni fase, senza ridurre complessità.
- **Nuove funzioni di società/città/guerre/criminalità**: non aggiunte in questo giro; restano design/staging per v3/v4.

## Rischi residui onesti

- Il cervello è collegato e decide, ma i pesi vanno tarati in gioco vero con Alex: compilazione e test puri non provano che le scelte "sembrino vive".
- Atomicità entity↔SavedData in caso di crash tra salvataggi: mitigata (tombstone, versioni, clamp), non transazionale.
- NPC fuori overworld: registri protetti e commercio bloccato, ma home/business con dimensione resta decisione di design per Alex.
- Tempi futuri anomali in NBT manipolati: parzialmente clampati, non tutti i timer hanno sanitizzazione lazy.
- Performance MSPT sul PC di Alex ancora da misurare con spark in gioco.
