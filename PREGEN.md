# Pre-generazione accampamenti + evoluzione lenta pre-scoperta

Data: 18/12/2026. Idea di Alex: alla creazione/caricamento del mondo
pre-generare accampamenti sparsi già spawnati, generando subito ~10 chunk
attorno a ciascuno (caricamento più lento, dopo meno fatica), e farli
sviluppare **molto lentamente** prima della scoperta. Implementazione
prudente: default **12 campi**, non 30 (regolabile 0–30 in config).

## Come funziona

1. **Generazione progressiva in background** (`CampManager.tickPregen`):
   - Un candidato alla volta, **un chunk alla volta**: ticket nostro
     (`npclife_pregen`, raggio 0) sul chunk da generare, generazione
     asincrona vanilla sui worker thread, pacing `pregenChunkIntervalTicks`
     (default 20 tick = max 1 chunk/secondo). Mai blocco del server thread
     per minuti, mai richieste a raffica.
   - Posizioni in **anello intorno allo spawn del mondo**
     (`pregenMinDistanceFromSpawn`–`pregenMaxRadius`, default 320–2400
     blocchi), settori angolari per slot (campi sparsi, non a grappolo),
     distanza minima tra campi come gli altri (`campMinDistanceBetweenCamps`,
     default 256). Mai oltre il raggio config (margine 64 blocchi: anche i
     chunk di dipendenza generati da vanilla restano dentro), rispetto del
     bordo del mondo, **solo overworld**, solo con player online.
   - **Pre-filtro bioma senza generare nulla** (noise biome: niente
     oceano/fiume/spiaggia), poi controllo terreno sul solo chunk centrale
     (riusa la logica `surfaceSpot`: suolo, aria, cielo, pendenza, niente
     blocchi artificiali/block entity nel raggio 12): se non idoneo si
     abbandona avendo generato **1 chunk, non 9**. A generazione completa
     controllo pieno di nuovo + niente NPC/villager/player sul posto
     (niente pop-in, niente campi dentro basi/villaggi).
   - Fondazione come gli altri campi (tenda, falò, 2–4 NPC che si conoscono)
     ma con flag `pregenerated` nel registro (`CampRegistry`, NBT
     compatibile v1/v2: tag assente = campo da esplorazione). Ticket
     rilasciati: i chunk si scaricano e **si salvano su disco una volta
     sola**; al riavvio il registro sa quanti campi esistono e quanti
     tentativi sono stati spesi (tetto 12 tentativi/campo, persistito:
     un mondo tutto oceano non genera chunk a ogni riavvio).
   - Funziona anche su **mondi esistenti** v1/v2: al primo avvio con la
     nuova versione, con un player online, i campi nascono nell'anello
     intorno allo spawn (minimo 320 blocchi dallo spawn, controllo
     artificiali sul posto).

2. **Evoluzione lenta pre-scoperta** (mai tutti i campi attivi insieme):
   - **Rotazione round-robin**: nell'area attiva entra **un solo** campo
     pre-generato non scoperto alla volta, turno `preDiscoveryTurnTicks`
     (default 1200 tick = 60s), slot deterministico sul tempo di gioco
     (equo, sopravvive ai riavvii). Con 12 campi il ciclo è ~12 minuti:
     ogni campo vive ~8% del tempo. Con 30 campi ciclo ~30 minuti (~3%).
   - Il campo scoperto più recente ha **priorità**: la rotazione usa solo
     il budget chunk rimasto (default: 9 chunk scoperto + 9 rotazione =
     18 = `activeAreaMaxChunks`). Se il budget non basta (es. 2 campi
     scoperti attivi), la rotazione aspetta.
   - **Ritmo NPC scalato**: `preDiscoverySpeedFactor` (default 0.15) scala
     intervallo di pensiero (con tetto 400 tick per non inceppare
     fame/notte/invecchiamento) e timer di costruzione/raccolta. Il fattore
     è ricalcolato a ogni pensiero dal registro (`NpcEntity.refreshLifeSpeedFactor`):
     lento solo se home è un campo pre-generato non scoperto.
   - **Raccolta lenta vera**: da lontano e al ritmo lento gli NPC raccolgono
     davvero (legno/pietra, stessi guardrail anti-griefing/chunk caricati)
     e craftano, circa un'azione a turno: risorse e qualche struttura
     crescono a gocce, non dal nulla.
   - **Tetti bassi pre-scoperta**: popolazione `preDiscoveryMaxPopulation`
     (default 6, nascite incluse), case `preDiscoveryMaxHousesPerBuilder`
     (default 1 per costruttore), piccole costruzioni/piante
     `preDiscoveryMaxBuildsPerNpc` (default 12). Economia, arrivi di
     viandanti e migrazione in uscita sono **spenti** prima della scoperta
     (già solo-campi-scoperti / bloccati al ritmo lento). Relazioni e
     corteggiamento invece avanzano (affinità fondatori 30, soglia coppia
     60, +2/giorno circa: coppia dopo ~2 settimane di gioco, se il cibo
     basta anche un bambino — il cibo è il collo di bottiglia vero).
   - **Alla scoperta** (`checkDiscovery` esistente, raggio 40): NPC
     svegliati subito a ritmo normale, messaggio dedicato, e il campo
     diventa l'ultimo scoperto per l'area attiva normale. Da lì in poi
     arrivi, economia e crescita normali.

## Config (config/npclife.properties)

| Chiave | Default | Range | Significato |
|---|---|---|---|
| `pregenCamps` | 12 | 0–30 | Campi da pre-generare (0 = spento) |
| `pregenMinDistanceFromSpawn` | 320 | 128–4096 | Distanza minima dallo spawn |
| `pregenMaxRadius` | 2400 | 256–8192 | Raggio massimo (mai generare oltre) |
| `pregenChunksPerCamp` | 9 | 1–10 | Chunk pieni per campo (9 = 3×3) |
| `pregenChunkIntervalTicks` | 20 | 5–1200 | Pacing: 1 chunk ogni X tick |
| `preDiscoverySpeedFactor` | 0.15 | 0.01–1.0 | Ritmo vita pre-scoperta |
| `preDiscoveryTurnTicks` | 1200 | 200–12000 | Durata turno rotazione (tick) |
| `preDiscoveryMaxPopulation` | 6 | 1–12 | Tetto popolazione pre-scoperta |
| `preDiscoveryMaxHousesPerBuilder` | 1 | 0–6 | Tetto case/costruttore pre-scoperta |
| `preDiscoveryMaxBuildsPerNpc` | 12 | 0–80 | Tetto piccole costruzioni/NPC |

## Costi e benefici onesti

**Benefici**
- Esplorando nell'anello intorno allo spawn trovi campi **già vissuti**
  (relazioni, qualche struttura/risorsa, magari una coppia), non tende
  appena piantate né città già fatte.
- I 3×3 chunk di ogni campo sono già generati e salvati: arrivando lì
  niente generazione al volo del campo stesso.

**Costi (stime, PC modesto)**
- **Chunk pieni**: default 12×9 = **108 chunk**; idea originale 30×10 =
  **300 chunk** (30×9 = 270 con il nostro default per campo). In più,
  per ogni campo vanilla genera un anello di chunk di dipendenza a status
  parziale intorno al 3×3 (fino a ~16 chunk toccati, salvati più leggeri).
- **Tempo**: solo il pacing (1 chunk/s) fa 108s per il default e 270s
  per 30 campi; con la generazione vera (chunk isolati, dipendenze,
  eventuali candidati scartati) in pratica **alcuni minuti** per 12 campi,
  **5–20+ minuti** per 30, di più se stai esplorando/generando altro
  contemporaneamente. È lavoro in background: il gioco resta giocabile,
  ma i worker thread di generazione sono condivisi con l'esplorazione.
- **Disco**: chunk pieno overworld compresso ~10–25 KB a seconda di
  grotte/strutture → 108 chunk ≈ **1–3 MB**, 270–300 chunk ≈ **3–8 MB**,
  più le dipendenze (ordine di grandezza: altri ~0,5–2 MB per 12 campi,
  ~1–5 MB per 30). Totale default: pochi MB. Non è il disco il problema,
  è il tempo di generazione iniziale.
- **Tick/memoria a regime**: **non** 108/270 chunk attivi. A regime al
  massimo 1 campo scoperto + 1 in rotazione forzati (≤18 chunk entity
  ticking col budget default), come prima più un campo lento. Durante la
  generazione al massimo 10 chunk pieni tenuti dal candidato in corso.
- **Non** è una pre-generazione tipo Chunky: l'anello intero
  (π·2400² ≈ 18 milioni di blocchi ≈ 70.000 chunk) **non** viene
  generato; solo isole 3×3 ai campi. Viaggiare tra un campo e l'altro
  genera terreno come sempre.

**Limiti e rischi residui**
- Solo anello intorno allo spawn: oltre `pregenMaxRadius` restano i campi
  da esplorazione di sempre.
- Terreno ostile (oceano, montagne, mondo vuoto/superflat strano): i
  candidati vengono scartati, tetto tentativi persistito; possono nascere
  meno campi del target (log chiaro quando succede). Alzare
  `pregenCamps` riattiva i tentativi.
- `activeAreaEnabled=false` (o budget chunk troppo basso) = niente
  rotazione: i campi pre-generati restano congelati fino alla scoperta.
- Con `pregenChunksPerCamp < 9` il controllo strutture artificiali copre
  solo i chunk generati: rischio (piccolo) di campo vicino a costruzioni
  nel chunk accanto. Default 9 = controllo completo.
- Mondo esistente: il controllo artificiali protegge il centro del campo
  (raggio 12), ma una base player a >12 blocchi dal punto scelto, lontano
  dallo spawn e con il player altrove, potrebbe ritrovarsi un campo
  vicino. Distanza minima dallo spawn e tra campi riducono il rischio,
  non lo azzerano: `pregenCamps=0` prima di aggiornare se non lo vuoi.
- Cibo: senza raccolta di cibo dedicata da lontano, fame e nascite
  pre-scoperta sono limitate dal kit iniziale e dai drop raccolti.
- Downgrade a v2: i campi pre-generati diventano normali campi non
  scoperti (congelati finché non li trovi), nessun dato perso.

## Da verificare in gioco (checklist Alex)

- [ ] Mondo nuovo: log pregen con stima, campi fondati uno alla volta
      nei primi minuti, nessun freeze/MSPT anomalo mentre giochi
- [ ] `/forceload query` (o F3): mai più di ~18 chunk forzati da noi
- [ ] Allontanarsi e tornare dopo giorni di gioco: campo non scoperto
      cambiato poco (qualche struttura/relazione), non una città
- [ ] Scoprire un campo pre-generato: messaggio dedicato, NPC a ritmo
      normale subito, arrivi/economia partono da lì in poi
- [ ] Mondo v1/v2 esistente: carica, pregen parte nell'anello spawn,
      nessun campo dentro la base
- [ ] `pregenCamps=0`: nessuna generazione, comportamento v2 identico
- [ ] Salva/ricarica durante la generazione: riprende senza doppioni,
      tentativi non azzerati
