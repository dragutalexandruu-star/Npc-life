# Timer di vitalità morbido (scelta Alex, 2026-12-19)

Un NPC adulto sano che resta davvero fermo per giorni vissuti senza
completare nessuna azione si spegne. Versione morbida: protezioni forti,
mai morte per bug, blocco del sistema o obiettivo impossibile (lezione
della prova distante 2026-12-19: campo appena fondato congelato fino al
riavvio, un giorno intero solo +8 craftati, incarico lana bloccato).

## Come funziona

- Timer interno default **5 giorni Minecraft vissuti** (120.000 tick).
  Tempo solo vissuto: il timer avanza nel `tick()` dell'entità a chunk
  caricato, con il gap cappato a ogni think. Chunk scaricato = pausa,
  niente catch-up, niente avanzamento statistico a distanza.
- **Ogni azione completata ricarica in proporzione**, dai delta dei
  contatori `ActionMetrics` esistenti: blocchi rotti (mining/raccolta)
  e piazzati (costruzione) 1.800 tick ciascuno (~14 al giorno restano
  in pari), depositi/ritiri/craft per item con tetto per intervallo,
  posti imparati/ritorni/rotte riusate (esplorazione riuscita).
  Crediti espliciti: aiuto dato/ricevuto (cibo condiviso), commercio
  completato all'arrivo della carovana.
- **Progressi parziali contano**: movimento verso un obiettivo/viaggio
  (40 tick per blocco) e progresso parziale di mining ricaricano anche
  senza completamento. Lavori lunghi non vengono puniti per i
  completamenti tardivi.
- **Mangiare e dormire rallentano** il decadimento (pasto recente ×0,5,
  sonno ×0,25), non ricaricano da soli.
- **Sotto soglia** (default 20% = 1 giorno rimasto): l'NPC rallenta
  (passo ×0,85, critico ×0,7; in fuga no) e cerca aiuto/lavoro semplice
  raggiungibile, in ordine: drop vicini da raccogliere, deposito surplus
  in cassa, aiuto a/da un compagno affamato, cassa/casa, raccolta
  semplice legno/pietra, compagno sociale. Routine/mining in corso non
  vengono interrotti. Se l'obiettivo assegnato è impossibile, questo
  ripiego ha la precedenza sul lavoro diurno normale.
- Avvisi mai silenziosi: log a soglia bassa/critica/zero, messaggio ai
  giocatori vicini a critica e zero, stato in `/npc debug camp`
  (`vitalita=4.2g(84%) banda=OK`, con `protetto` / `bloccato-pausa`).
- Persistenza NBT (`NpcVitality`, grazia, avvisi). Vecchi save senza
  chiavi: timer pieno, mai zero.

## Protezioni (mai morte ingiusta)

La morte richiede **tutte** queste condizioni insieme, per l'intero
periodo di grazia a zero (default 0,5 giorni) dopo gli avvisi di soglia
bassa e critica; qualsiasi azione completata nel frattempo salva:

- adulto (mai bambini/teen/anziani), sano (salute ≥14, fame >6);
  malati/affamati, viaggiatori (migrazione/carovana) e campi
  pre-scoperta hanno un pavimento alla soglia bassa: rallentano e
  cercano aiuto, non si spengono;
- nessun lavoro lungo in corso (routine/cantiere/mining/combattimento:
  decadimento ×0,35 e pavimento);
- nessun obiettivo bloccato: incarico assegnato senza crediti da un
  giorno con timer basso = obiettivo impossibile → decadimento in
  pausa e ripiego su lavoro semplice. Se anche il lavoro semplice non
  si conclude in due minuti, pausa protettiva e riprova più tardi;
- lavoro semplice disponibile (casa/cassa/compagno): senza, pavimento;
- movimento reale recente: chi è immobile può essere congelato da un
  bug, quindi è protetto. La morte colpisce chi si muove ma non
  conclude nulla per giorni, non chi è fermo da un blocco.

Se la morte avviene: causa chiara in log, messaggio ai giocatori vicini,
messaggio di morte dedicato (`death.attack.npclife.vitality`, damage
type `npclife:vitality`), drop e lutto esistenti via `die()`.

## Config (`config/npclife.properties`, clamp sicuri)

| Chiave | Default | Clamp | Significato |
|---|---|---|---|
| `vitalityEnabled` | `true` | — | timer acceso/spento |
| `vitalityDays` | `5.0` | 1..30 | giorni vissuti di inattività totale |
| `vitalityLowFraction` | `0.20` | 0.05..0.5 | soglia bassa (rallenta + lavoro semplice) |
| `vitalityDeathEnabled` | `true` | — | `false`: si ferma alla soglia, mai morte |
| `vitalityGraceDays` | `0.5` | 0.25..5 | grazia a zero prima della morte |
| `vitalityCreditScale` | `1.0` | 0.25..4 | moltiplicatore crediti per azione |

Valori sporchi (NaN, fuori range) vengono clampati, mai crash.

## Codice e test

- `objective/VitalityTimer.java` — logica pura (bande, crediti, fattori,
  pavimenti, grazia, condizioni di morte), niente Minecraft.
- `NpcEntity.tickVitality` / `tickVitalityRecovery` — contesto vissuto,
  crediti da `ActionMetrics`, recupero, avvisi, morte con causa.
- `tools/vitality/TestVitalityTimer.java` — scenari puri: fermo 5 giorni
  + grazia, salvataggio da azione, lavoro quotidiano, tutte le
  protezioni, obiettivo bloccato in pausa, mangiare/dormire, progressi
  parziali, config sporca, niente catch-up.

## Limiti onesti

- Chi resta perfettamente immobile è trattato come possibile blocco e
  non muore da timer: è la scelta anti-bug, la morte richiede capacità
  di movimento dimostrata.
- Il recupero semplice non sblocca da solo un obiettivo impossibile del
  sistema obiettivi: aggira il problema per la vitalità (pausa +
  ripiego), la causa va fixata nel sistema obiettivi/pathfinding.
- Taratura crediti da verificare in gioco con `/npc debug camp` su
  qualche giorno: se chi lavora scende sotto soglia, alzare
  `vitalityCreditScale`.
