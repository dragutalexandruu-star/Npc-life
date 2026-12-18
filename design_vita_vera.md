# NPC Life — Design "vita vera"
## Accampamenti appena cominciati, crescita vissuta, niente passato finto

> Documento di solo design, nessuna implementazione. Sostituisce la parte di
> `design_ai.md` su spawn, crescita e "tempo passato" (catch-up): routine,
> bisogni, mestieri, anti-griefing e performance di quel documento restano
> validi salvo quanto scritto qui.
>
> **Idea di Alex in una frase:** viaggiando trovi piccoli accampamenti appena
> cominciati — anche in zone nuove, mai villaggi già fatti — e da quel momento
> la loro vita è vera: crescono solo mentre il mondo intorno a loro è caricato
> (o con un forceload piccolo e limitato), un blocco alla volta, davanti ai
> tuoi occhi o almeno in tempo di gioco realmente vissuto.

---

## 1. Principio fondante: niente lavoro finto

Tre regole non negoziabili, da cui discende tutto il resto:

1. **Un accampamento nasce piccolo e giovane.** Quando lo trovi ha 2–3 persone,
   un falò, due letti a terra, una cassa con poche provviste. Nessuna casa già
   costruita, nessun magazzino pieno, nessuna storia pregressa simulata.
   L'età del campo parte da zero nel momento in cui viene creato nel mondo.
2. **La crescita avviene solo in tempo vissuto.** Case, orti, nuovi ruoli e
   nuovi abitanti arrivano solo mentre i chunk del campo sono caricati e gli
   NPC lavorano davvero (o con il forceload limitato di §7). Se te ne vai e i
   chunk si scaricano, il campo si congela com'è — esattamente come un
   villaggio vanilla. Se chiudi il mondo per una settimana reale, al ritorno
   il campo è identico a come l'hai lasciato.
3. **Niente catch-up.** Viene rimossa l'idea precedente di "al ritorno applica
   in una volta case/arrivi/partenze in base ai giorni passati". Era comoda ma
   è l'opposto di ciò che vogliamo: il player deve poter *vedere* la casa
   nascere, o ritrovarla cresciuta solo perché nel frattempo il campo è stato
   caricato e ha lavorato. L'unica eccezione ammessa è la migrazione leggera
   di §8, che sposta persone senza costruire nulla e senza fingere lavoro.

Corollario onesto da comunicare al player (README, descrizione mod):
*"Se non ci sei, non succede niente. Il villaggio cresce mentre vivi vicino a
lui."* È un limite tecnico diventato una promessa di design.

### Cosa cambia rispetto al design precedente

| Prima (`design_ai.md` + v1 codice) | Ora (vita vera) |
|---|---|
| Spawn raro generico nel mondo | Spawn legato all'esplorazione, accampamento appena fondato (§4) |
| Catch-up: giorni passati → case/arrivi/partenze istantanee | **Rimosso.** Chunk scaricato = tempo fermo |
| Casetta che può apparire "ogni tanto" | Progetti a tappe, materiali veri, posa blocco per blocco (§6) |
| Mestieri fissi assegnati alla nascita | Ruoli che emergono dai bisogni del campo (§6.3) |
| Partenze nel catch-up, invisibili e istantanee | Partenze a tappe, a piedi, fuori vista (§8) |
| Popolazione che cresce "nel tempo" | Cresce solo con letti, cibo e arrivi visti entrare (§6.3) |

---

## 2. Mappa concettuale aggiornata

```
                        VIAGGIO DEL PLAYER
                    (superficie, chunk nuovi o rivisitati)
                                  │
                    valutazione spawn ogni tanto (§4)
                    distanza · bioma · anti-spam · cap
                                  │
                                  ▼
              ┌───────────────────────────────────────┐
              │  SEME: accampamento appena cominciato │  età 0, 2–3 NPC,
              │  falò · letti a terra · cassa scarsa  │  nessuna casa
              └──────────────────┬────────────────────┘
                                 │ player entro ~32 blocchi
                                 ▼
              ┌───────────────────────────────────────┐
              │  SCOPERTA: il campo diventa persistente│
              │  nome del campo · memoria del player   │
              └──────────────────┬────────────────────┘
                                 │
        ┌────────────────────────┼─────────────────────────┐
        ▼                        ▼                         ▼
  CHUNK CARICATI           FORCELoad LIMITATO        CHUNK SCARICATI
  vita piena / LOD (§7)    opt-in, tetto rigido      tempo fermo,
  lavoro vero              (§7.2)                    zero cambiamenti
        │                        │
        └───────────┬────────────┘
                    ▼
        CRESCITA A TAPPE VISIBILI (§5–§6)
        campo → riparo → prima capanna → insediamento → villaggio
        (gate: giorni vissuti + materiali raccolti + letti + cibo)
                    │
                    ▼
        SOCIETÀ: ruoli per bisogno, arrivi a piedi,
        partenze/migrazioni leggere, carovane (§8)
                    │
                    ▼
        DECLINO / ABBANDONO (raro, a tappe, strutture restano)
```

Lettura: l'esplorazione *crea* il seme, la scoperta lo rende permanente, solo
il tempo caricato lo fa crescere. Non esiste nessun percorso che produca una
casa senza che un costruttore l'abbia posata blocco per blocco.

---

## 3. Ciclo di vita dell'accampamento

### 3.1 Le fasi

| Fase | Chi c'è | Cosa si vede | Come si passa alla successiva |
|---|---|---|---|
| **0. Seme / arrivo** | 2–3 NPC | Falò (spento o appena acceso), 2 letti a terra, cassa con poche provviste, 2–3 tronchi-seduta, qualche torcia. Gli NPC si guardano intorno, posano le cose | Prima notte vissuta al campo → fase 1 |
| **1. Campo** | 2–3 NPC | Angolo fuoco completo, letti sistemati, cassa comune in uso, primo sentiero battuto intorno al fuoco | Materiali raccolti (legno) + 1–2 giorni vissuti → progetto riparo |
| **2. Riparo** | 3–4 NPC | Tettoia/tenda grande, magazzino aperto, banco provvisorio, orto piccolo seminato | Prima capanna completata → fase 3 |
| **3. Insediamento** | 4–6 NPC | 1–2 capanne vere, orto produttivo, lampioni, sentieri, ruoli stabili | 3+ edifici, cibo in surplus, 6+ abitanti → fase 4 |
| **4. Villaggio** | 6–10 NPC | Piazzetta, mercato/banco stabile, edifici specializzati, carovane in arrivo/partenza | Tetto di design: non cresce all'infinito (§6.4) |
| **Declino/abbandono** | in calo | Partenze a tappe, edifici vuoti ma intatti, falò spento | Campo vuoto = rovina rioccupabile solo da un nuovo gruppo che arriva a piedi |

Tempi indicativi **in giorni vissuti** (chunk caricati), non di calendario:
campo il giorno 1, riparo entro il giorno 2–3, prima capanna tra il giorno
3 e il 6, insediamento dopo ~1–2 settimane di gioco vissute vicino al campo,
villaggio dopo diverse settimane. Se il player vive accanto al campo, vede
tutto; se passa ogni tanto restando in zona, vede progressi parziali veri;
se sparisce, non vede nessun progresso. È voluto.

### 3.2 Scoperta: il momento che rende il campo "vero"

- Il seme viene creato fuori vista (§4.2) ma già **piccolo e giovane**: anche
  se il player lo raggiunge un'ora dopo, lo trova com'era, perché nel
  frattempo i chunk si sono scaricati e il tempo si è fermato.
- **Scoperto** = un player arriva entro 32 blocchi dal falò (o interagisce
  con un NPC). Da quel momento il campo è persistente per sempre: non viene
  mai cancellato, spostato o "riciclato" di nascosto. Riceve un nome
  ("Campo di {fondatore}" / nome di luogo) mostrato nei saluti.
- Un seme **mai scoperto** può invece essere ritirato in silenzio dopo molto
  tempo di gioco (default: 7 giorni di gioco dall'ultima volta che è stato
  caricato) per non accumulare campi fantasma in zone che il player ha solo
  sfiorato. Nessuno l'ha visto: ritirarlo non rompe nessuna promessa. Appena
  scoperto, questa possibilità sparisce per sempre.

### 3.3 Cosa NON succede mai

- Nessuna casa, orto o abitante appare mentre il campo è scaricato.
- Nessun NPC "invecchia", si sposa, cambia mestiere o muore fuori vista.
- Nessun magazzino si riempie da solo: se la cassa è piena, qualcuno ha
  raccolto davvero.
- Il tempo reale (orologio del PC) non conta mai per la crescita. Al massimo
  un NPC può dire "è da un po' che non ti vedo" in base all'ultimo incontro:
  è una battuta, non una simulazione.

---

## 4. Regole di spawn in esplorazione

Obiettivo: il player che viaggia trova ogni tanto un accampamento appena
cominciato, con la sensazione "sono arrivati da poco, come me in questa
zona" — anche in chunk generati cinque minuti prima. Non è una struttura di
worldgen: è un evento legato al viaggio, quindi funziona in zone nuove e
vecchie allo stesso modo.

### 4.1 Quando si valuta

- Valutazione periodica leggera (default: ogni 30 secondi reali) **solo se**
  il player si è spostato di almeno 64 blocchi dall'ultima valutazione ed è
  in superficie, in Overworld, non in volo veloce (niente elytra a piena
  velocità: il campo nascerebbe già dietro di lui).
- Probabilità con **pity timer**: bassa all'inizio, crescente con la distanza
  percorsa senza incontri. Default: dopo ~800 blocchi di viaggio senza un
  nuovo campo, la probabilità per valutazione sale fino a rendere probabile
  un incontro entro altri ~800 blocchi. Risultato atteso: un campo nuovo ogni
  ~15–30 minuti di esplorazione vera, non a raffica e non mai.
- Tetti globali: max campi scoperti attivi per mondo configurabile (default
  12), max 1 seme non scoperto alla volta per player, cooldown dopo ogni
  creazione (default 10 minuti reali) prima di valutarne un altro.

### 4.2 Dove nasce il seme

- **Anello di distanza dal player: 64–112 blocchi**, preferibilmente in
  avanti o di lato rispetto alla direzione di viaggio (così il player lo
  incontra continuando), mai alle spalle entro 64 blocchi.
- **Mai in linea di vista diretta**: controllo semplice di visibilità/terreno;
  se il punto è visibile e vicino, si scarta e si riprova alla valutazione
  successiva. Il pop-in davanti agli occhi è vietato.
- Il punto deve essere in chunk già caricati o al bordo dell'area caricata:
  il seme nasce "adesso", con età zero, e se il player cambia direzione e si
  allontana, si congela com'è (piccolo). Non viene mai "pre-costruito".
- **Distanza minima da altri insediamenti**: ≥ 256 blocchi da un altro campo
  NPC Life, ≥ 160 da un villaggio/struttura vanilla abitata.
- **Anti-spam vicino alla base del player** (regola dura):
  - ≥ 192 blocchi dal punto di spawn del mondo e dal letto/respawn del player;
  - ≥ 128 blocchi da qualsiasi letto, cassa, porta o blocco piazzato dal
    player rilevato nell'area candidata (euristica anti-griefing già prevista
    in `design_ai.md` §16, qui applicata anche allo spawn);
  - se il player vive in una zona, lì non nascono campi nuovi: i vicini si
    trovano viaggiando, non ti compaiono in giardino. (Un campo già scoperto
    vicino casa resta, ovviamente.)
- Terreno adatto: superficie solida e quasi pianeggiante su ~9×9 blocchi,
  cielo visibile, non in acqua, non su ghiaccio sottile, non in una grotta,
  pendenza limitata; acqua o alberi entro ~32 blocchi sono un bonus (il
  campo ha senso lì), non un obbligo.

### 4.3 Biomi

| Categoria | Biomi (esempi) | Regola |
|---|---|---|
| **Preferiti** | pianura, prateria, foresta, foresta di betulle, savana, taiga, ciliegeto, giungla rada | Spawn normale |
| **Possibili, rari** | palude, deserto (solo vicino a un'oasi/acqua), colline innevate, foresta oscura (ai margini) | Probabilità ridotta; in v2 varianti visive (tende da deserto, ecc.) |
| **Esclusi in v1** | oceani, picchi/montagne ripide, badlands, mushroom fields, Nether, End, grotte profonde | Nessuno spawn |

Il bioma influenza solo materiali e battute in v1 (legno locale per le prime
opere), non la struttura del campo: niente varianti finché il ciclo base non
è solido.

### 4.4 Chi arriva nel seme

- 2–3 NPC con nome, tratti e un'inclinazione (non ancora un mestiere fisso,
  §6.3): tipicamente un "fondatore" più socievole e uno-due compagni.
- Kit scarso e credibile: falò, 2 letti, cassa con ~8 pane e pochi tronchi,
  qualche torcia. Niente smeraldi in quantità, niente attrezzi pregiati.
- Prima battuta coerente col design: *"Siamo appena arrivati, stiamo ancora
  capendo dove sistemarci."* Se il player li trova il giorno dopo (campo
  rimasto caricato), la battuta cambia in base alla fase reale raggiunta.

---

## 5. Crescita graduale a tappe visibili

La crescita è una **coda di progetti** del campo, non un timer che fa
apparire edifici. Ogni progetto richiede tre gate, tutti veri:

1. **Tempo vissuto**: giorni di gioco trascorsi con chunk caricati dalla
   fase precedente (evita la capanna completata in un pomeriggio).
2. **Materiali reali**: legno/pietra raccolti dagli NPC e presenti nella
   cassa comune. Se manca materiale, il progetto aspetta e il raccoglitore
   lavora: il player vede *perché* è fermo.
3. **Bisogno reale**: letti per chi dorme a terra, magazzino se la cassa è
   piena, orto se il cibo scarseggia, banco se c'è un mercante.

Esecuzione: il costruttore posa **un blocco ogni ~1 secondo** (15–25 tick,
come già in `design_ai.md` §10), raggiungendo fisicamente le celle, con
animazione e suono. Una capanna piccola richiede circa una giornata di
lavoro vissuta: il player che resta in zona la vede salire parete dopo
parete; chi passa la sera vede il tetto a metà. Le tappe intermedie devono
essere leggibili a colpo d'occhio: fondamenta → pareti basse → pareti con
finestre → tetto → arredo (letto, tavolo, torcia) → abitata.

Sequenza progetti tipo (adattata alla fase, §3.1):
angolo fuoco → letti sistemati → tettoia/magazzino aperto → orto → prima
capanna → banco del mercante → sentieri e lampioni → seconda capanna →
piazzetta → edifici specializzati (v2/v3).

Regole che restano da `design_ai.md`: lotto riservato, posa solo su aria/
sostituibili, mai rompere blocchi del player, riparazioni con cooldown,
materiali consumati davvero.

---

## 6. Società e ruoli

### 6.1 Il campo è un'entità sociale, non una somma di NPC

Ogni campo scoperto ha un record persistente (SavedData del mondo):
nome, ancora (falò), fase, giorni vissuti, membri (UUID), progetti
completati/in coda, lotti, cassa comune, ultimo giorno caricato (solo per
diagnostica e battute, **mai** per calcolare crescita retroattiva).

### 6.2 Popolazione: si cresce per arrivi visti, non per magia

- Nuovi abitanti arrivano **a piedi dal bordo dell'area caricata** (§8.2):
  un viaggiatore solo o una coppia, di giorno, che chiede di unirsi se ci
  sono letto libero (o posto per costruirlo), cibo sufficiente e fase ≥ 1.
- Frequenza bassa e condizionata: indicativamente un arrivo ogni 3–7 giorni
  vissuti se le condizioni sono buone; mai se il campo è in crisi di cibo.
- Nascite/famiglie: **fuori da v1/v2** (dichiarato, non promesso). La crescita
  demografica è tutta per arrivi finché non si decide diversamente.

### 6.3 Ruoli che emergono

All'arrivo tutti sono generalisti: raccolgono, aiutano, tengono il fuoco.
Il ruolo si stabilizza quando il campo ne ha bisogno e l'NPC è inclinato:

| Ruolo | Emerge quando | Fa |
|---|---|---|
| **Fondatore/anziano** | Sempre (chi ha fondato) | Decide i progetti, accoglie, tiene la memoria del campo |
| **Raccoglitore** | Da subito (cibo/legno servono sempre) | Taglia e ripianta, bacche, deposita in cassa |
| **Costruttore** | Primo progetto oltre il fuoco | Progetti a tappe (§5) |
| **Contadino** | Orto seminato (fase ≥ 2) | Semina/raccoglie sull'orto del campo |
| **Mercante** | Banco costruito (fase ≥ 3) | Stock reale dalla cassa, scambi col player |
| **Esploratore** | Fase ≥ 2 e popolazione ≥ 4 | Perlustra, segna luoghi, li condivide la sera |
| **Guardia** | v2, se attacchi frequenti | Difesa passiva del perimetro |

Un NPC può cambiare ruolo se il campo cambia (il mercante senza banco torna
a raccogliere): il ruolo è una funzione della società, non un'etichetta di
nascita. Le inclinazioni personali (tratti) pesano sulla scelta, così due
campi non si sviluppano identici.

### 6.4 Tetto di crescita

Villaggio maturo = 6–10 abitanti, ~5–7 edifici. Oltre, il campo non si
espande: chi è in più migra (§8) e può fondare un seme altrove. Questo tiene
performance, leggibilità e "piccola società" coerenti con l'idea di Alex.

---

## 7. Livelli di dettaglio (LOD) e forceload limitato

### 7.1 LOD in base alla distanza dal player più vicino

| Livello | Distanza | Comportamento |
|---|---|---|
| **Pieno** | ≤ 48 blocchi | FSM completa, pathfinding, saluti, posa blocco per blocco, scansioni normali |
| **Ridotto** | 48–96 | Pensiero ogni 40 tick, niente saluti/chiacchiere fini, lavoro a tappe più grossolane ma sempre con blocchi veri posati da un NPC presente |
| **Minimo** | 96 – bordo area caricata | Solo routine aggregata: si spostano tra punti noti del campo, dormono/mangiano a orario, **nessun progetto avanza** se nessuno è abbastanza vicino da poterlo vedere prima o poi* |
| **Congelato** | Chunk scaricati | Zero tick, zero cambiamenti. Come vanilla |

\* Regola di onestà visiva: i progetti di costruzione avanzano solo a LOD
pieno/ridotto. Così non succede che il player, restando a 200 blocchi con i
chunk caricati da un'altra attività, ritrovi una casa "apparsa" senza aver
mai potuto vedere il lavoro. Il lavoro vero richiede presenza plausibile.

### 7.2 Forceload: piccolo, opt-in, con tetto

Serve a chi vuole che *il suo* campo preferito viva anche mentre è altrove
nel mondo (es. base a 500 blocchi). Regole:

- **Default: spento.** Si attiva da config o con un comando/oggetto esplicito
  per campo ("questo campo continua a vivere").
- **Tetto rigido:** max 1 campo forceloadato per player (default), area
  3×3 chunk intorno all'ancora, solo in Overworld, solo mentre almeno un
  player è online in quella dimensione. Alla chiusura del mondo tutto si
  ferma comunque: il forceload non simula il tempo reale offline.
- **Budget di sessione:** max minuti reali di forceload per sessione di gioco
  (default 120), poi il campo torna a congelarsi quando scaricato. Evita
  server che macinano campi per giorni.
- A LOD forceload valgono le regole del LOD ridotto, progetti inclusi ma a
  ritmo pieno solo se il player torna in zona: in forceload il costruttore
  lavora davvero (blocchi veri, materiali veri), solo senza spettatori.
  È l'unica "crescita non vista" ammessa, perché il player l'ha chiesta e
  pagata in performance consapevolmente.
- Il forceload si rilascia sempre in modo pulito (niente ticket permanenti
  dimenticati): allo scadere del budget, alla disattivazione, allo shutdown.

Costo dichiarato: un campo forceloadato ticka entità e blocchi come se il
player fosse lì. Su PC medio è trascurabile per 1 campo; per questo il tetto
è basso e non alzabile oltre un massimo assoluto da config server.

---

## 8. Migrazioni, partenze e carovane (leggere, senza renderizzare il mondo)

Principio: **le persone si spostano, il mondo in mezzo non viene caricato né
renderizzato.** Il viaggio lontano è un record astratto con un tempo di
percorrenza; solo la partenza e l'arrivo sono vissuti a piedi, in chunk già
caricati perché il player è lì. Nessun chunk viene caricato apposta lungo la
rotta, nessuna costruzione avviene durante il viaggio.

### 8.1 Partenza a tappe (dal campo che il player sta guardando)

1. **Decisione** basata solo su fatti vissuti: sovrappopolazione oltre il
   tetto, crisi di cibo prolungata, campo in declino, curiosità/tratti,
   invito da un altro campo conosciuto. Mai casuale pura, mai fuori vista
   per un campo scoperto (se è scaricato, non decide niente).
2. **Preparazione visibile** (mezza giornata): l'NPC raccoglie le sue cose,
   saluta al fuoco la sera, battuta dedicata se il player è presente
   ("Parto domani, qui siamo troppi / voglio vedere cosa c'è oltre il fiume").
3. **Uscita a piedi**: la mattina parte verso il bordo dell'area caricata
   seguendo waypoint (≤ 32 blocchi l'uno), finché è fuori vista e oltre
   ~64 blocchi da ogni player: solo allora l'entità viene rimossa e diventa
   un **record viaggiatore** (identità, tratti, ruolo, inventario essenziale,
   campo di origine, destinazione o "in cerca di posto", giorno di partenza
   in tempo di gioco).
4. Il letto si libera, il campo registra la partenza. Se era l'ultimo
   abitante, il campo diventa abbandonato (§3.1): le strutture restano.

### 8.2 Arrivo a piedi (speculare)

- Il record viaggiatore diventa "pronto ad arrivare" dopo un tempo di gioco
  proporzionale alla distanza (indicativo: 1 giorno ogni ~500 blocchi,
  minimo 1 giorno), **contato solo mentre il mondo è in esecuzione** — non
  richiede che i chunk di destinazione siano caricati, perché non simula
  nulla: è solo un orologio, non un lavoro.
- L'arrivo materiale avviene solo quando la destinazione è caricata (il
  player è in zona): l'NPC compare fuori vista al bordo dell'area caricata
  (≥ 64 blocchi, mai in linea di vista) e **cammina fino al campo**.
  Il player lo vede entrare, non apparire.
- Se la destinazione è un posto nuovo (fondazione), il viaggiatore diventa
  il seme di §4: accampamento appena cominciato, età zero, trovato dal
  player viaggiando. Così le migrazioni alimentano l'esplorazione.
- Un viaggiatore conosciuto dal player non viene mai cancellato in silenzio.
  Se la destinazione non si carica mai, resta in attesa nel record (con tetto
  al numero di record, default 16; oltre, i viaggiatori *sconosciuti* più
  vecchi possono "stabilizzarsi altrove" e uscire dai record).

### 8.3 Carovane tra campi conosciuti

- Solo tra campi **entrambi scoperti** dal player (niente rete invisibile che
  muove merci nel nulla) e con fase ≥ 3.
- Partenza a tappe come §8.1 con 1–2 NPC e merci reali prelevate dalla cassa
  di origine; arrivo a piedi come §8.2, merci depositate nella cassa di
  destinazione. In mezzo: solo il record e l'orologio di percorrenza.
- Frequenza bassa (indicativo: una carovana ogni 5–10 giorni vissuti per
  coppia di campi), niente strade costruite in v1/v2: al massimo, in v3,
  sentieri posati solo nei tratti che il player frequenta.
- Se il player incontra la carovana "in viaggio" perché sta esplorando la
  zona giusta nel periodo giusto, può materializzarsi come incontro
  stradale fuori vista e camminare: è un bonus v3, non un requisito.

### 8.4 Cosa la migrazione non fa

- Non costruisce, non raccoglie, non commercia durante il viaggio astratto.
- Non carica chunk, non genera terreno, non richiede rendering.
- Non sposta mai un NPC che il player sta guardando, né lo fa apparire
  davanti a lui: entrata e uscita sono sempre a piedi e fuori vista.

---

## 9. Configurazione (nuove chiavi, lato server)

| Chiave | Default | Significato |
|---|---|---|
| `explorationSpawnEnabled` | true | Accampamenti trovati viaggiando |
| `spawnCheckIntervalSeconds` | 30 | Ogni quanto si valuta uno spawn |
| `spawnMinTravelBlocks` | 64 | Spostamento minimo tra valutazioni |
| `spawnPityDistanceBlocks` | 800 | Distanza senza incontri dopo cui la probabilità sale |
| `spawnRingMinBlocks` / `spawnRingMaxBlocks` | 64 / 112 | Anello di nascita del seme attorno al player |
| `minDistanceBetweenCamps` | 256 | Tra due campi NPC Life |
| `minDistanceFromPlayerBase` | 192 | Da spawn/letto del player (anti-spam base) |
| `minDistanceFromPlayerBlocks` | 128 | Da letti/casse/porte del player |
| `maxDiscoveredCamps` | 12 | Tetto campi scoperti per mondo |
| `undiscoveredSeedExpiryDays` | 7 | Ritiro silenzioso dei semi mai scoperti |
| `campMaxPopulation` | 10 | Tetto abitanti per campo |
| `arrivalIntervalDaysMin/Max` | 3 / 7 | Giorni vissuti tra arrivi (se condizioni ok) |
| `forceloadEnabled` | false | Forceload dei campi (opt-in) |
| `forceloadMaxCampsPerPlayer` | 1 | Tetto campi forceloadati |
| `forceloadSessionBudgetMinutes` | 120 | Budget per sessione di gioco |
| `migrationEnabled` | true | Partenze/arrivi leggeri |
| `maxTravelerRecords` | 16 | Tetto record viaggiatori/carovane |
| `travelDaysPer500Blocks` | 1 | Orologio di percorrenza migrazioni |

Restano valide le chiavi esistenti di `design_ai.md` §17 (cap per campo
allineato a `campMaxPopulation`, costruzione/raccolta/negozio on-off,
raggio saluto, zona protetta, teletrasporto di recupero fuori vista).
La chiave di catch-up, se presente nel codice v1, va rimossa o ignorata:
non deve esistere un'opzione che reintroduce il passato finto di nascosto.

---

## 10. Tappe oneste: v1 / v2 / v3

Stato di partenza reale (da README): esiste codice v1 con spawn raro, routine,
4 mestieri fissi, piccole opere, casetta occasionale e catch-up; il jar non è
ancora compilato. Le tappe sotto sono **il redesign da applicare a quel
codice**, non una riscrittura da zero: routine, saluti, scambio e posa
blocchi si riusano.

### v1 — "Trovi un campo appena nato e lo vedi crescere"

**Dentro:**
- Spawn in esplorazione secondo §4 (anello, biomi preferiti/esclusi,
  anti-spam base, pity timer, tetti).
- Seme piccolo (2–3 NPC, falò, letti, cassa scarsa), scoperta → persistenza,
  ritiro silenzioso dei semi mai scoperti.
- **Rimozione del catch-up**: chunk scaricato/mondo chiuso = nessun
  cambiamento. Giorni vissuti contati solo a chunk caricati.
- Crescita a tappe fino a fase 3 (campo → riparo → prima capanna →
  insediamento iniziale): progetti con gate tempo/materiali/bisogno, posa
  blocco per blocco, materiali reali.
- Ruoli essenziali emergenti: fondatore, raccoglitore, costruttore; mercante
  solo se banco costruito. (Esploratore e contadino possono restare
  semplificati o slittare a v2 senza rompere il ciclo.)
- LOD pieno/ridotto/congelato (§7.1). Forceload: solo predisposizione da
  config, default spento; attivazione vera rimandabile a v1.1 se complica.
- Migrazione base: partenza a tappe a piedi + record viaggiatore + arrivo a
  piedi in un altro campo o come nuovo seme (§8.1–8.2). Niente carovane.

**Fuori, dichiarato:** carovane, contadino/orto vero, guardia, nascite,
varianti bioma, edifici speciali, strade, reputazione.

**Criteri di uscita v1 (verificabili in gioco):**
- [ ] Viaggiando in zona nuova trovi un campo con 2–3 NPC, falò e letti a
      terra, nessuna casa; ti dicono che sono appena arrivati.
- [ ] Restando in zona 3–5 giorni di gioco vedi riparo e fondamenta/pareti
      della prima capanna salire blocco per blocco, con materiali raccolti
      dagli NPC.
- [ ] Ti allontani oltre i chunk caricati (o chiudi il mondo) per giorni
      reali: al ritorno il campo è **identico**. Nessuna casa apparsa.
- [ ] Nessun campo nasce entro 192 blocchi dalla tua base/letto, né davanti
      ai tuoi occhi, né a raffica: max 1 seme non scoperto alla volta.
- [ ] Un NPC in eccesso parte a piedi la mattina dopo i saluti serali e,
      giorni dopo, entra a piedi in un altro campo (o fonda un seme che
      trovi viaggiando).
- [ ] Salva/ricarica: fase, giorni vissuti, membri, progetti e record
      viaggiatori intatti.

### v2 — "Una piccola società"

**Dentro:** fasi 3–4 complete (insediamento → villaggio), ruoli per bisogno
completi (contadino con orto vero, esploratore che condivide luoghi, guardia
passiva), arrivi regolari condizionati da letti/cibo, economia interna NPC-NPC
tramite cassa e scambi, piccole richieste al player generate da bisogni reali
("ci serve legno per la seconda capanna"), carovane tra campi scoperti (§8.3),
forceload limitato attivo e testato (§7.2), varianti visive per bioma
(deserto/neve), declino e abbandono completi con rioccupazione a piedi.

**Criteri di uscita v2:**
- [ ] Un campo seguito dal player cresce da seme a villaggio (6+ abitanti,
      3+ edifici) solo con lavoro visto o forceload esplicito.
- [ ] Una carovana parte da un campo scoperto e arriva a piedi nell'altro
      con merci reali, senza caricare chunk lungo la rotta.
- [ ] Ruoli cambiano quando il campo cambia (niente mercante senza banco).

### v3 — "Una rete di insediamenti"

**Dentro:** più villaggi che si conoscono, incontri con carovane in viaggio,
sentieri/strade solo nei tratti frequentati dal player, edifici speciali
(mercato, fattoria, torre), eventi (festa al fuoco, mercato periodico,
carestia da cibo reale scarso), reputazione del player per campo, famiglie
solo se decise esplicitamente (con tutti i problemi etici/tecnici del caso:
invecchiamento, bambini, morte — da progettare a parte, non di straforo),
ottimizzazioni per molti campi scoperti.

**Criteri di uscita v3:**
- [ ] Tre campi scoperti si scambiano merci e persone senza intervento e
      senza simulare il mondo in mezzo.
- [ ] Il player riconosce ogni campo dalla sua storia vissuta con lui, non
      da contenuti generati fuori vista.

---

## 11. Rischi e decisioni aperte per Alex

1. **Frequenza incontri:** un campo ogni ~15–30 minuti di esplorazione è la
   proposta. Più frequente = mondo più vivo ma meno speciale; più raro =
   ogni scoperta è un evento. Si tara da config, ma il default va scelto
   provando.
2. **Forceload default spento:** è la scelta coerente con "vita vera", ma
   significa che il campo vicino alla base cresce solo quando sei in zona.
   Alternativa: 1 campo forceloadato di default (quello scoperto più vicino
   alla base). Da decidere dopo aver visto i costi reali in gioco.
3. **Semi mai scoperti ritirati:** invisibile al player, ma è comunque una
   cancellazione. Se Alex preferisce purezza totale, si disattiva da config
   e i semi restano piccoli per sempre finché non li trovi.
4. **Popolazione massima 10:** oltre diventa un villaggio vanilla con più
   dialoghi. Se Alex vuole paesi più grandi, servono performance e ruoli
   nuovi: è lavoro v3, non un numero da alzare e basta.
5. **Morte degli NPC:** resta definitiva e solo a chunk caricati (mob,
   cadute). Nessuna morte "fuori scena" per far spazio: le partenze sono
   migrazioni, non sparizioni.
