# Pre-generazione a budget tempo + evoluzione lenta pre-scoperta

Data: 18/12/2026. Idea di Alex: pre-generare accampamenti sparsi già
spawnati intorno allo spawn, generando subito il terreno intorno a
ciascuno (caricamento più lento una volta, dopo meno fatica), farli
sviluppare **molto lentamente** prima della scoperta, e usare un
**budget tempo configurabile** per generare il più possibile intorno
ai campi senza rischiare crash o dischi pieni.

## In breve

- **Budget tempo**: default prudente **5 minuti** di generazione
  attiva per sessione, **massimo rigido 60 minuti** (scelta utente,
  solo con `hardwarePreset=manuale`). Allo scadere si ferma da sola:
  il mondo resta giocabile con quanto generato (generazione parziale
  = fallback normale, non un errore).
- **Priorità nel budget**: 1) campi pre-generati → 2) anelli di chunk
  intorno ai campi (raggio crescente, campo per campo) →
  3) collegamenti tra campi e spawn (**solo generazione dei chunk del
  percorso, nessuna strada fisica**) → 4) aree risorse sparse oltre
  gli anelli. Mai oltre `pregenMaxRadius` dallo spawn, solo overworld,
  solo con almeno un player online (a server vuoto il budget non si
  consuma).
- **Progresso**: bossbar per tutti i player (% budget, minuti rimasti,
  chunk/min misurati, chunk totali), messaggi periodici ogni 60s in
  chat agli operatori + log, comandi `/npc pregen stop|resume|status`
  (permesso 2). **Stop interrompe sempre** e persiste la pausa.
- **Preset hardware automatici** (scansione solo locale, nessun dato
  inviato): `hardwarePreset=auto|leggero|equilibrato|spinto|manuale`.

## Preset hardware

All'avvio la mod scannerizza, **solo in locale** (niente viene
inviato da nessuna parte): RAM allocata a Minecraft
(`Runtime.maxMemory/totalMemory`), RAM fisica via
`OperatingSystemMXBean` se disponibile, core CPU
(`availableProcessors`), disco libero sul volume di config/gioco
(`File.getUsableSpace`; durante la sessione si ricontrolla il volume
del mondo). Il preset `auto` è il fattore più debole: RAM Minecraft
<1,5 GB, core ≤2, RAM fisica <6 GB o disco libero <5 GB → **leggero**;
soglie intermedie → **equilibrato**; RAM ≥3 GB, core ≥5, RAM fisica
≥12 GB e disco ≥20 GB → **spinto**. Valori ignoti o estremi non fanno
mai crashare: si ricade sul preset più prudente.

Messaggio chiaro in log a ogni avvio e in chat al primo player che
entra: scansione, preset scelto, valori applicati e come cambiarli.

| Chiave gestita dal preset | Leggero | Equilibrato | Spinto |
|---|---|---|---|
| `pregenBudgetMinutes` | 3 | 5 | 15 |
| `pregenCamps` | 6 | 12 | 20 |
| `pregenMaxConcurrentChunks` | 1 | 3 | 6 |
| `pregenRingMaxRadiusChunks` | 3 | 6 | 8 |
| `pregenResourceMaxRadiusChunks` | 10 | 20 | 24 |
| `pregenMaxTotalChunks` | 2.000 | 10.000 | 15.000 |
| `activeAreaMaxCamps` / `activeAreaMaxChunks` | 1 / 9 | 1 / 18 | 2 / 18 |
| `activeAreaRadiusBlocks` | 8 | 12 | 16 |
| `maxNpcsPerCamp` / `preDiscoveryMaxPopulation` | 6 / 4 | 10 / 6 | 14 / 8 |
| `lodFarThinkTicks` | 200 | 100 | 60 |

Con un preset attivo queste chiavi vengono impostate dal preset a
ogni avvio (il file config le mostra aggiornate). Per personalizzarle
— incluso il budget fino a 60 minuti — mettere
`hardwarePreset=manuale`. Eccezione di sicurezza: uno **zero
esplicito** in config (`pregenCamps=0`, `pregenBudgetMinutes=0` o
`pregenMaxTotalChunks=0`) non viene mai riacceso dal preset.

## Come funziona

### Fasi e generazione

1. **Campi**: un candidato alla volta, un chunk alla volta (ticket
   nostro `npclife_pregen`, raggio 0, generazione asincrona vanilla
   sui worker thread). Posizioni in anello intorno allo spawn
   (`pregenMinDistanceFromSpawn`–`pregenMaxRadius`, default
   320–2400 blocchi), settori angolari per slot, distanza minima tra
   campi, pre-filtro bioma via noise (niente oceano/fiume/spiaggia,
   senza generare nulla), controllo terreno precoce sul solo chunk
   centrale (se non idoneo si abbandona avendo generato 1 chunk, non
   9), controllo pieno a generazione completa + niente NPC/villager/
   player sul posto. Fondazione come gli altri campi (tenda, falò,
   2–4 NPC che si conoscono) con flag `pregenerated`. Tetto tentativi
   candidato persistito (12/campo): un mondo tutto oceano non genera
   chunk a ogni riavvio. Funziona anche su mondi esistenti v1/v2.
2. **Anelli**: quadrati di chunk intorno a ogni campo, raggio
   crescente (raggio 2 = perimetro del 5×5, … fino a
   `pregenRingMaxRadiusChunks`, default 6 = area 13×13 chunk ≈
   208×208 blocchi per campo). Tutti i campi a raggio 2 prima del
   raggio 3, ecc. Lotti piccoli: al massimo
   `pregenMaxConcurrentChunks` ticket in volo (default preset 3,
   tetto rigido 8), ticket rilasciato appena il chunk è pronto
   (si scarica e si salva su disco una volta sola).
3. **Collegamenti**: albero di copertura minimo (MST) tra campi
   pre-generati e spawn, un chunk alla volta lungo le linee. Solo
   generazione terreno: nessuna strada/sentiero fisico viene piazzato.
4. **Aree risorse**: perimetri sparsi (un chunk ogni due) oltre gli
   anelli fino a `pregenResourceMaxRadiusChunks`. Ultima priorità:
   spesso il budget finisce prima, ed è voluto.

Il cursore di ogni fase è deterministico e persistito: stop, chiusura
o crash riprendono da lì. Al massimo gli ultimi chunk in volo (≤8)
possono restare da generare (piccoli buchi negli anelli, mai
corruzione) oppure risultare già generati e salvati da vanilla. Il
candidato campo interrotto resta sospeso in memoria: `resume`
riprende lo stesso campo senza sprecare tentativi.

### Budget, ripresa, comandi

- Il tempo consumato (tempo reale attivo: player online, non in
  pausa, watchdog non in cooldown duro) è **persistito nel registro**:
  chiudere o crashare non regala budget nuovo.
- `/npc pregen stop` — interrompe sempre, rilascia i ticket, nasconde
  la bossbar, persiste la pausa (resta ferma anche dopo riavvio).
- `/npc pregen resume` — toglie la pausa e riprende dal cursore; se il
  budget era esaurito concede esplicitamente un nuovo budget
  (scelta utente). Non supera mai tetto chunk né soglia disco.
- `/npc pregen status` — fase, % budget, minuti rimasti, campi,
  chunk richiesti/tetto, stima disco, velocità misurata chunk/min,
  raggio anelli stimato col budget residuo, periodo tick, memoria,
  disco libero, livello watchdog, preset e scansione hardware.
- Alzare `pregenCamps` in config riapre la fase campi (anche a piano
  in corso: i campi hanno priorità); alzare il budget allunga la
  sessione corrente.

### Sicurezza anti-crash (watchdog e limiti)

- **Mai blocco lungo del main thread**: qui si aggiungono ticket
  asincroni e si fa polling leggero; tentativi di salto chunk
  limitati per tick; se l'handler pregen supera 15 ms lo segnala in
  log e rallenta le richieste.
- **Pacing adattivo**: intervallo base `pregenChunkIntervalTicks`
  (default 20); a server sano scende fino a 2 tick per usare il
  budget, sotto pressione sale ×4/×20. Concorrenza ridotta a 1
  (livello 1) o 0 (livello 2).
- **Watchdog MSPT/memoria**: periodo tick misurato (EMA; ~50 ms =
  sano) e heap usato. Livello 1 (>60 ms o memoria >88%): pregen
  rallentata, area attiva dimezzata. Livello 2 (>90 ms o memoria
  >95%): niente nuove richieste pregen (il budget non si consuma),
  area attiva minima (1 campo, ≤9 chunk, rotazione pre-scoperta
  ferma). Memoria >97% sostenuta per 30s: pausa persistita, si
  riparte solo con `resume` dopo aver liberato RAM.
- **Disco**: controllo spazio libero sul volume del mondo all'avvio
  sessione e ogni 30s; avviso se non copre stima piano + riserva;
  **stop in pausa persistita** sotto `pregenMinFreeDiskMb`
  (default 1024 MB). Stima disco in log/chat/status
  (chunk pieno + dipendenze ≈ 20–40 KB effettivi per chunk).
- **Tetto assoluto chunk**: `pregenMaxTotalChunks` (default preset
  equilibrato 10.000, max config 30.000) conta tutti i chunk
  richiesti in questo mondo, tutte le sessioni sommate. `resume`
  non lo supera: va alzato in config. Niente generazione infinita.
- **Salvataggi frequenti**: stato sessione (fase, cursore, budget
  usato, pausa, chunk richiesti) in `CampRegistry`, salvato su disco
  ogni ~30s, a ogni cambio fase, stop/resume e chiusura pulita.
- **Fallback parziale**: budget finito, disco pieno, memoria piena,
  stop manuale o crash lasciano sempre un mondo giocabile con quanto
  già generato; i campi fondati restano, gli anelli parziali sono
  solo terreno già generato in più.

### Adattamento alla velocità misurata

La velocità reale (chunk completati/minuto, ultimo minuto) viene
misurata e mostrata in bossbar/status; da essa e dal budget residuo
si stima il **raggio anelli raggiungibile** (es. "raggio stimato
~4 chunk / 64 blocchi"), così le aspettative si adattano alla
macchina vera invece che a numeri fissi. La generazione stessa è
naturalmente adattiva: budget finito = ci si ferma dove si è arrivati,
in ordine di priorità.

## Evoluzione lenta pre-scoperta

Mai tutti i campi attivi insieme:

- **Rotazione round-robin**: nell'area attiva entra **un solo** campo
  pre-generato non scoperto alla volta, turno `preDiscoveryTurnTicks`
  (default 1200 tick = 60s), slot deterministico sul tempo di gioco.
  Con 12 campi il ciclo è ~12 minuti (ogni campo vive ~8% del tempo);
  con 20 (spinto) ~20 minuti (~5%). Il campo scoperto più recente ha
  priorità: la rotazione usa solo il budget chunk rimasto.
- **Ritmo NPC scalato**: `preDiscoverySpeedFactor` (default 0,15)
  scala intervallo di pensiero (tetto 400 tick) e timer di
  costruzione/raccolta, ricalcolato a ogni pensiero dal registro.
- **Raccolta lenta vera**: da lontano e al ritmo lento gli NPC
  raccolgono davvero e craftano, circa un'azione a turno.
- **Tetti bassi pre-scoperta**: popolazione, case e piccole
  costruzioni limitati (vedi config/preset); economia, arrivi e
  migrazione spenti prima della scoperta. Relazioni/corteggiamento
  avanzano lentamente.
- **Alla scoperta** (raggio 40): ritmo normale immediato, messaggio
  dedicato, area attiva da ultimo campo scoperto.

## Config (config/npclife.properties)

| Chiave | Default | Range | Significato |
|---|---|---|---|
| `hardwarePreset` | auto | auto/leggero/equilibrato/spinto/manuale | Preset hardware (vedi sopra) |
| `pregenBudgetMinutes` | 5 | 0–60 | Budget minuti/sessione (0 = nessuna) |
| `pregenCamps` | 12 | 0–30 | Campi da pre-generare (0 = spento) |
| `pregenMinDistanceFromSpawn` | 320 | 128–4096 | Distanza minima dallo spawn |
| `pregenMaxRadius` | 2400 | 256–8192 | Raggio massimo (mai generare oltre) |
| `pregenChunksPerCamp` | 9 | 1–10 | Chunk pieni per campo (9 = 3×3) |
| `pregenChunkIntervalTicks` | 20 | 2–1200 | Pacing base (adattivo 2–1200) |
| `pregenMaxConcurrentChunks` | 4* | 1–8 | Ticket in volo (lotti piccoli) |
| `pregenRingMaxRadiusChunks` | 6 | 1–16 | Raggio anelli intorno ai campi |
| `pregenResourceMaxRadiusChunks` | 20 | 2–32 | Raggio aree risorse sparse |
| `pregenMaxTotalChunks` | 10000 | 0–30000 | Tetto assoluto chunk/mondo |
| `pregenMinFreeDiskMb` | 1024 | 256–10240 | Disco libero minimo, sotto = pausa |
| `pregenBossbar` | true | — | Bossbar di progresso |
| `preDiscoverySpeedFactor` | 0.15 | 0.01–1.0 | Ritmo vita pre-scoperta |
| `preDiscoveryTurnTicks` | 1200 | 200–12000 | Durata turno rotazione (tick) |
| `preDiscoveryMaxPopulation` | 6 | 1–12 | Tetto popolazione pre-scoperta |
| `preDiscoveryMaxHousesPerBuilder` | 1 | 0–6 | Tetto case/costruttore pre-scoperta |
| `preDiscoveryMaxBuildsPerNpc` | 12 | 0–80 | Tetto piccole costruzioni/NPC |

\* default manuale 4; i preset impostano 1/3/6. Le chiavi gestite dal
preset (tabella sopra) valgono così solo con `hardwarePreset=manuale`
o come base prima dell'applicazione del preset.

## Quanti chunk/raggio sono realistici (stime oneste)

Velocità sostenuta tipica con ticket asincroni e watchdog attivo:
**PC medio ~100–350 chunk/min** (equilibrato, 3 in volo), lento/
leggero ~40–150/min (1 in volo), veloce/spinto ~250–600/min
(6 in volo). Dipende da CPU, disco (SSD vs HDD), biomi/strutture,
altri player che esplorano. La velocità vera la leggi in bossbar.

Piano equilibrato (12 campi): campi 108 chunk; anelli fino a raggio 6
altri 1.920 (totale ~2.028, area 13×13 chunk per campo);
collegamenti MST ~300–700; risorse sparse oltre: migliaia, tagliate
da budget/tetto.

| Budget | Chunk totali stimati (PC medio) | Dove si arriva | Disco stimato |
|---|---|---|---|
| 3 min (leggero, 6 campi) | ~150–450 | campi + anelli raggio 2–3 | ~3–18 MB |
| **5 min (default equilibrato)** | ~500–1.750 | campi fatti, anelli raggio ~3–5 | ~10–70 MB |
| 15 min (spinto, 20 campi) | ~3.750–9.000 | anelli raggio ~5–8, forse collegamenti | ~75–360 MB |
| 30 min (manuale) | ~3.000–10.000 (tetto) | anelli completi + collegamenti + risorse parziali (raggio ~10–16) | ~60–400 MB |
| 60 min (manuale, max) | tetto 10.000 quasi sempre prima | come 30 min, risorse più larghe se tetto alzato | ~200–400 MB al tetto |

- **Disco**: 20–40 KB effettivi/chunk (pieno compresso 10–25 KB +
  dipendenze parziali vanilla intorno). Al tetto equilibrato
  (10.000) sono ~200–400 MB: è il motivo del tetto e della soglia
  disco. Il piano completo risorse equilibrato (raggio 20 sparso)
  supererebbe il tetto: viene tagliato, in ordine di priorità.
- **Non** è una pre-generazione tipo Chunky dell'intero anello
  (π·2400² ≈ 70.000 chunk): sono isole intorno ai campi + linee di
  collegamento. Viaggiare altrove genera terreno come sempre.
- **Tick/memoria a regime**: finita la sessione restano al massimo
  area attiva scoperta + 1 campo in rotazione (≤18 chunk forzati col
  budget default), come prima. Durante la generazione: ≤8 chunk in
  volo + candidato campo (≤10 tenuti).
- Campi vicino al bordo `pregenMaxRadius` hanno anelli troncati dal
  raggio massimo (mai generare oltre, promessa mantenuta).

**Limiti e rischi residui**

- Terreno ostile (oceano, montagne): candidati scartati, tetto
  tentativi persistito; possono nascere meno campi del target.
- Mondo esistente: controllo artificiali sul centro campo (raggio
  12), ma una base lontana dallo spawn potrebbe ritrovarsi un campo
  vicino; `pregenCamps=0` prima di aggiornare se non lo vuoi. Gli
  anelli/collegamenti generano solo terreno: su chunk già generati
  (base compresa) il ticket li carica e basta, non modifica nulla.
- Downgrade a versioni vecchie: tag nuovi ignorati, campi
  pre-generati = normali campi non scoperti, nessun dato perso.
- La bossbar mostra % del budget tempo, non del piano totale: a
  budget finito si ferma anche se il piano non è completo (voluto).

## QA checklist (da verificare in gioco)

Base:

- [ ] Mondo nuovo: log scansione hardware + preset, chat al primo
      player, bossbar con %/minuti/chunk-min, nessun freeze evidente
- [ ] `/npc pregen status` coerente con bossbar; senza permesso 2 i
      comandi non sono disponibili
- [ ] Budget 5 min: allo scadere messaggio chiaro, bossbar sparisce,
      mondo giocabile; `resume` concede nuovo budget e continua
      dalla fase/cursore giusti (non ricomincia dai campi)
- [ ] `/forceload query` (o F3): mai più di ~18 chunk forzati da noi
      a regime; durante pregen solo lotti piccoli in volo

Interruzione/ripresa:

- [ ] `stop` durante campi, anelli e collegamenti: ticket rilasciati,
      pausa persistita; chiudi e riapri il mondo: resta in pausa
- [ ] `resume` dopo stop: stesso candidato campo / stesso cursore,
      niente doppioni di campi, budget non azzerato (se non esaurito)
- [ ] Chiudi il mondo a metà sessione (senza stop): alla riapertura
      riprende fase/cursore/budget residuo, al massimo piccoli buchi
      negli anelli
- [ ] Simula crash (kill del processo) a metà anelli: mondo si apre,
      registro coerente, ripresa senza rigenerare tutto
- [ ] Budget esaurito a metà anelli: anelli parziali restano, campi
      scopribili e vivi a rotazione come prima

Memoria/disco/hardware estremi:

- [ ] RAM minuscola assegnata a Minecraft (es. 1 GB) o 1 core:
      preset leggero in log/chat, generazione lenta ma nessun crash
- [ ] Disco quasi pieno (o `pregenMinFreeDiskMb` altissimo in
      manuale): avviso, poi pausa persistita sotto soglia; libera
      spazio + `resume` riparte
- [ ] Memoria sotto pressione (molti chunk/player): watchdog livello
      1/2 in log, pacing rallenta, area attiva si riduce, poi torna
      normale da solo; memoria critica sostenuta → pausa + messaggio
- [ ] `hardwarePreset=manuale` con budget 60: valori tuoi rispettati;
      `pregenCamps=0` con preset auto: pregen resta spenta
- [ ] Tetto chunk basso in manuale (es. 200): stop al tetto con
      messaggio, `resume` non lo supera
- [ ] Mondo v1/v2 esistente: carica, pregen parte nell'anello spawn,
      nessun campo dentro la base, stato sessione nuovo pulito
