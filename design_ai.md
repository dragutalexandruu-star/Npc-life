# Mod Minecraft — NPC intelligenti autonomi
## Design dell'architettura AI (Fabric, Java Edition)

> Documento di solo design: nessuna implementazione. Le decisioni indicate come
> **v1** sono chiuse e pensate per essere passate direttamente a chi implementa.
> Obiettivo: NPC che vivono nel mondo col player — si fanno i fatti loro,
> seguono una routine, costruiscono e raccolgono cose nuove — e con cui il
> player può interagire da subito con un saluto e un piccolo negozio/scambio.

---

## 1. Principi di design

1. **Autonomia prima dell'interazione.** L'NPC deve sembrare vivo anche se il
   player lo guarda da lontano e non gli parla mai. L'interazione è un
   interruttore temporaneo della sua vita, non la sua ragione d'essere.
2. **Server-authoritative.** Tutta la logica gira sul server (single player =
   server integrato). Il client riceve solo animazioni, particelle, suoni e la
   schermata di scambio. Niente decisioni lato client.
3. **Macchina a stati finiti (FSM) custom + GoalSelector vanilla**, non il
   sistema Brain/Behavior dei villager: il Brain è potente ma opaco, difficile
   da debuggare e da salvare in modo prevedibile. Una FSM esplicita con
   priorità dichiarate è più semplice da testare e da estendere.
4. **Niente LLM nel loop.** Le battute sono template localizzati con variabili
   contestuali (ora, meteo, mestiere, affinità). Deterministico, offline,
   zero costi, zero latenza. Un eventuale dialogo generativo è un'idea v3
   opzionale e fuori dal percorso critico.
5. **Non distruggere il mondo del player.** Regola dura: l'NPC modifica solo
   ciò che è suo (il suo lotto, le sue costruzioni) o ciò che è chiaramente
   naturale e rinnovabile (alberi con foglie, piante). Nel dubbio, non tocca.
6. **Budget di tick esplicito.** Ogni NPC "pensa" a intervalli sfalsati, mai
   tutti nello stesso tick. La percezione è a raggio limitato e a bassa
   frequenza. Se il budget sfora, si riduce la frequenza di pensiero degli NPC
   lontani, non si congela il server.
7. **Memoria piccola e salvabile.** Poche informazioni, tutte in NBT, con
   versione di schema. Niente liste che crescono all'infinito.

### Non-obiettivi (fuori scope, almeno fino a v3)

- Dialoghi ramificati complessi / quest narrative.
- Combattimento attivo (gli NPC fuggono, non combattono; al massimo in v2 una
  guardia).
- Riproduzione/famiglie, fazioni, guerre tra insediamenti.
- Modifica di strutture generate dal gioco (villaggi vanilla restano intatti;
  gli NPC possono viverci vicino, non ristrutturarli).
- Supporto multi-loader: si parte Fabric, si valuta dopo.

---

## 2. Mappa concettuale

```
                        ┌─────────────────────────────────────────────┐
                        │              MONDO (server)                 │
                        │  tempo · meteo · blocchi · entità · player  │
                        └──────────────────┬──────────────────────────┘
                                           │ percezione (a bassa freq.)
                                           ▼
   ┌──────────────┐   ┌────────────────────────────────────────────────┐
   │ PERSONALITÀ  │   │                  CERVELLO NPC                  │
   │ tratti fissi │──▶│                                                │
   │ mestiere     │   │  BISOGNI ──▶ VALUTAZIONE ──▶ FSM (stato attivo)│
   └──────────────┘   │  energia     priorità +      │                 │
   ┌──────────────┐   │  fame        routine oraria  │ interruzioni:   │
   │   MEMORIA    │──▶│  socialità   + tratti        │ pericolo >      │
   │ casa/luoghi  │   │  sicurezza                   │ player > bisogni│
   │ player noti  │   └──────────────────┬───────────────────────────┘
   │ relazioni    │                      │ obiettivo + destinazione
   └──────▲───────┘                      ▼
          │ aggiorna        ┌────────────────────────────────────────┐
          │                 │            ESECUZIONE                  │
          │                 │  navigazione vanilla (pathfinding)     │
          │                 │  azioni: raccogli · costruisci · mangia│
          │                 │          dormi · saluta · commercia    │
          │                 └──────────────────┬─────────────────────┘
          │                                    │ effetti sul mondo
          └────────────────────────────────────┘
                                           │
                        ┌──────────────────▼──────────────────────────┐
                        │  PERSISTENZA: NBT entità + registro lotti   │
                        │  (SavedData del mondo) · config JSON        │
                        └─────────────────────────────────────────────┘
```

```mermaid
flowchart TD
    A[Percezione sfalsata<br/>pericoli, player, risorse] --> B[Bisogni<br/>energia, fame, socialità, sicurezza]
    C[Personalità + mestiere] --> D[Valutazione priorità<br/>routine oraria + urgenze]
    E[Memoria<br/>casa, luoghi, player, relazioni] --> D
    B --> D
    D --> F{FSM: stato attivo}
    F -->|pericolo| G[FUGGI]
    F -->|player vicino| H[SALUTA / COMMERCIA]
    F -->|bisogno critico| I[MANGIA / DORMI]
    F -->|orario di lavoro| J[LAVORA<br/>costruisci, raccogli, vendi, esplora]
    F -->|sera| K[SOCIALIZZA al fuoco]
    F -->|notte| L[TORNA A CASA / DORMI]
    G & H & I & J & K & L --> M[Navigazione vanilla + azioni]
    M --> E
    M --> N[Effetti: blocchi, oggetti, suoni, particelle]
```

**Lettura della mappa:** la percezione alimenta i bisogni; bisogni, routine,
personalità e memoria producono una priorità; la FSM sceglie **un solo stato
attivo**; lo stato usa la navigazione vanilla per muoversi e un'azione per
fare qualcosa; gli esiti aggiornano la memoria. Le interruzioni (pericolo,
player) hanno sempre la precedenza sul lavoro.

---

## 3. Bisogni

Tre bisogni "lenti" più uno "veloce" (sicurezza). Valori 0–100, dove 100 =
soddisfatto. Decadimento lineare, soglie di intervento dichiarate.

| Bisogno | Decade | Soglia "cerca rimedio" | Soglia critica | Come si ricarica |
|---|---|---|---|---|
| **Energia** | −100 in ~14.000 tick di veglia (≈ giornata attiva) | < 35: cerca riposo se è sera | < 15: interrompe il lavoro, va a dormire | Dormire: +100 in 6.000 tick di sonno |
| **Fame** | −100 in ~18.000 tick (≈ 15 min reali) | < 40: mangia alla prossima pausa | < 20: interrompe il lavoro e mangia subito | Cibo dall'inventario o dalla cassa del campo |
| **Socialità** | −100 in ~36.000 tick (≈ 1,5 giorni), più veloce se socievole | < 40: cerca compagnia in serata | < 15: cerca attivamente un NPC o il player | Saluti, chiacchiere, scambi, serata al fuoco |
| **Sicurezza** | Non decade: è un allarme istantaneo | Mob ostile entro 16 blocchi | Mob ostile entro 8 blocchi o danno subito | Fuga verso casa/luce; si spegne da sola |

Regole importanti:

- **Nessun NPC muore di fame o di stanchezza in v1.** A fame 0 resta a 0,
  lavora più lento (velocità −20%) e cerca cibo con priorità massima. La morte
  per bisogni è frustrante e difficile da bilanciare: fuori.
- Se non ha cibo: lo chiede in scambio a un altro NPC (v2), lo compra dal
  mercante se ha smeraldi, altrimenti raccoglie bacche/mele (v1: il
  raccoglitore condivide tramite la cassa comune del campo).
- I bisogni modulano la **velocità e le scelte**, non bloccano mai del tutto:
  un NPC affamato che non trova cibo continua a vivere, solo peggio.

---

## 4. Routine giornaliera

Il tempo Minecraft è 0–24.000 tick (0 = alba ≈ 06:00, 6.000 = mezzogiorno,
12.000 = tramonto, 18.000 = mezzanotte). La routine è la "spina dorsale":
i bisogni e le interruzioni la deviano, poi l'NPC vi rientra.

| Fase | Tick (ora) | Comportamento |
|---|---|---|
| **Risveglio** | 0–1.000 (06:00–07:00) | Si alza, colazione se ha fame < 70, saluta chi è in casa |
| **Lavoro mattutino** | 1.000–6.000 (07:00–12:00) | Attività del mestiere |
| **Pausa pranzo** | 6.000–7.000 (12:00–13:00) | Mangia, si siede vicino al campo, chiacchiere brevi |
| **Lavoro pomeridiano** | 7.000–11.000 (13:00–17:00) | Attività del mestiere |
| **Serata sociale** | 11.000–13.000 (17:00–19:00) | Torna al campo, fuoco, socializza, piccolo commercio NPC-NPC |
| **Rientro** | 13.000–14.000 (19:00–20:00) | Deposita in cassa, va al letto assegnato |
| **Notte** | 14.000–24.000 (20:00–06:00) | Dorme. Si sveglia solo per pericolo o danno |

Variazioni per mestiere e personalità (scostamenti, non routine diverse):

- **Mercante:** lavoro = stare al banco; serata sociale più lunga (è il suo
  momento di vendita agli NPC).
- **Esploratore:** parte all'alba, salta la pausa pranzo al campo (mangia in
  giro), rientra entro il tramonto; se è lontano, rientro anticipato calcolato
  sulla distanza (vedi §9).
- **Laborioso alto:** inizia 500 tick prima, finisce 500 tick dopo.
- **Socievole alto:** serata sociale prioritaria sul lavoro pomeridiano se la
  socialità è < 50.
- **Pioggia:** lavoro all'aperto ridotto; chi può si ripara sotto tettoie/
  alberi e socializza. **Temporale:** tutti al riparo, come i villager.
- **Notte con mostri:** nessuno esce. Se un NPC è fuori al calare del buio e
  non riesce a rientrare, si ferma nel punto illuminato più vicino e aspetta
  l'alba (stato RIFUGIO), non vaga al buio.

---

## 5. Personalità e mestieri

### Tratti (fissi, generati alla nascita, salvati in NBT)

Quattro tratti 0–100, distribuzione normale centrata su 50:

| Tratto | Effetto concreto |
|---|---|
| **Socievolezza** | Velocità di decadimento socialità; raggio e frequenza dei saluti; durata chiacchiere |
| **Coraggio** | Distanza a cui inizia a fuggire; disponibilità a esplorare lontano / lavorare al crepuscolo |
| **Laboriosità** | Lunghezza giornata lavorativa; pause più corte; velocità azioni +10% max |
| **Curiosità** | Frequenza di deviazioni (guardare un fiore, un animale, un punto nuovo); raggio esplorazione |

I tratti **inclinano** le decisioni (pesi nella valutazione), non le forzano:
un timido saluta comunque il player, solo da più vicino e più di rado.

### Mestieri v1 (quattro, uno per NPC, fisso)

| Mestiere | Lavoro diurno | Produce | Vende (esempi) | Compra |
|---|---|---|---|---|
| **Costruttore** | Costruisce/migliora il campo a progetti successivi (§10) | Strutture | Mattoni di pietra, assi, recinzioni, lanterne | Legno, pietra, carbone |
| **Raccoglitore** | Taglia alberi naturali, ripianta, raccoglie bacche/mele, deposita in cassa | Legno, cibo | Tronchi, mele, bacche dolci, piantine | Pane, attrezzi (v2) |
| **Mercante** | Sta al banco, riordina lo stock, tratta con NPC e player | — (intermedia) | Cibo, torce, frecce, oggetti base degli altri mestieri | Qualsiasi surplus del campo |
| **Esploratore** | Perlustra anelli intorno al campo, segna punti d'interesse, raccoglie fiori/bacche lungo il percorso | Informazioni (luoghi in memoria), piccoli raccolti | Mappe vuote, fiori, bacche, bussola (v2) | Pane, torce |

Assegnazione: alla generazione, bilanciata rispetto al campo (il primo NPC di
un campo è raccoglitore o costruttore, il secondo l'altro, poi mercante, poi
esploratore; oltre i 4, distribuzione pesata). In v1 il mestiere non cambia
mai; cambio mestiere = v2+.

Identità visiva: nome proprio da lista italiana (pool ≥ 40 nomi, non ripetuti
nello stesso campo), skin con 2–3 varianti per mestiere, nome mostrato sopra la
testa solo da vicino (≤ 12 blocchi) o quando il player lo guarda.

---

## 6. Memoria

Ogni NPC ricorda poco, ma le cose giuste. Tutta la memoria è salvata in NBT
(§14) e ha limiti di dimensione espliciti.

| Ricordo | Contenuto | Limite / decadimento |
|---|---|---|
| **Casa** | Posizione campo (ancora), letto assegnato, cassa del campo, banco (se mercante) | Permanente finché il campo esiste |
| **Luoghi noti** | Punti d'interesse: alberi maturi, bacche, acqua, pericolo recente, POI dell'esploratore | Max 32; i più vecchi/invalidi si scartano; un luogo "pericolo" scade dopo 1 giorno |
| **Player conosciuti** | Per UUID: nome visto, affinità −100..+100, ultimo incontro, n. scambi, primo incontro fatto sì/no | Max 16 player; oltre, si scarta il meno recente |
| **Relazioni NPC** | Per UUID: affinità, ultimo saluto | Solo NPC dello stesso campo |
| **Progetto in corso** | ID progetto, indice del prossimo blocco da posare, lotto riservato | Solo costruttore |
| **Ultime azioni** | Ultimo saluto dato (tick), ultimo pasto, ultima fuga | Per cooldown e battute coerenti |

Invalidazione: quando l'NPC arriva a un luogo ricordato e lo trova cambiato
(albero già tagliato, letto occupato/distrutto), lo rimuove e ne cerca un
altro. La memoria **non è onnisciente**: conosce solo ciò che ha visto entro
il raggio di percezione o che gli è stato "detto" (condivisione serale, v2).

**Affinità col player** (guida saluti e prezzi):
+1 saluto del giorno, +2 per scambio concluso (max +6/giorno), +5 se il
player lo difende da un mob (v2), −20 se il player lo colpisce, −10 se il
player rompe un blocco del suo lotto davanti a lui. Decade verso 0 di
1 punto/giorno. Sconto negozio: −1 smeraldo ogni 25 punti, max −2, mai sotto
1 smeraldo (vedi §12).

---

## 7. Macchina a stati e priorità

### Stati v1 (elenco chiuso)

| Stato | Significato |
|---|---|
| `INATTIVO` | Ferma breve, guarda in giro, decide il prossimo passo |
| `VAGABONDA` | Camminata breve vicino a casa/campo (riempitivo) |
| `LAVORA` | Sotto-stato per mestiere: `COSTRUISCI`, `RACCOGLI`, `AL_BANCO`, `ESPLORA` |
| `MANGIA` | Consuma cibo (animazione + particelle), da fermo |
| `SOCIALIZZA` | Chiacchiere con NPC vicino / serata al fuoco |
| `TORNA_A_CASA` | Navigazione verso il campo |
| `DORMI` | Nel letto assegnato (o a terra al campo se senza letto) |
| `RIFUGIO` | Fermo in punto sicuro/illuminato in attesa (notte, temporale) |
| `FUGGI` | Allontanamento dal pericolo verso casa/luce |
| `SALUTA` | Si ferma, guarda il player/NPC, battuta + gesto |
| `COMMERCIA` | Schermata scambio aperta col player; NPC fermo e rivolto a lui |
| `RECUPERO` | Uscita da incastro/path fallito (vedi §9) |

### Priorità di interruzione (dalla più alta)

1. **Pericolo** (sicurezza): mob ostile vicino o danno → `FUGGI`. Interrompe
   tutto tranne `DORMI` profondo (si sveglia solo se il mob è entro 6 blocchi
   o subisce danno).
2. **Player che interagisce**: click destro → `COMMERCIA` (se sveglio e non in
   fuga). Saluto automatico → `SALUTA` breve, non interrompe `FUGGI`/`DORMI`.
3. **Bisogno critico**: fame < 20 o energia < 15 → `MANGIA`/`DORMI`.
4. **Routine**: notte → rientro e sonno; serata → socialità; orario lavoro →
   `LAVORA`.
5. **Bisogno moderato**: fame < 40 in pausa, socialità < 40 in serata.
6. **Riempitivo**: `VAGABONDA`, `INATTIVO`, curiosità.

La valutazione gira ogni **10 tick** per NPC, sfalsata (§15): calcola lo stato
desiderato secondo le priorità; se è diverso da quello attivo e la transizione
è lecita (niente cambi a metà animazione di mangiare/posare un blocco), cambia
stato. Isteresi: uno stato appena iniziato ha un tempo minimo (es. lavoro
minimo 200 tick) per evitare oscillazioni, salvo interruzioni di livello 1–2.

---

## 8. Percezione

- **Pericoli:** scansione entità ostili ogni 10 tick, raggio 16 (8 se sta
  dormendo). Solo entità già caricate; niente scansioni di chunk lontani.
- **Player:** ogni 20 tick, raggio 16 per il saluto (12 per i timidi),
  linea di vista richiesta per il primo saluto.
- **Risorse/luoghi:** scansione blocchi solo su richiesta dello stato di
  lavoro, raggio max 24, a fette (un anello/settore per volta, max ~2.000
  blocchi controllati per scansione, poi pausa). I risultati vanno in memoria
  e vengono riusati, non riscansionati ogni tick.
- **Udito semplificato:** un danno o un'esplosione entro 16 blocchi alza
  l'allarme sicurezza anche senza linea di vista. Nient'altro.

---

## 9. Pathfinding (navigazione vanilla) e limiti

Si usa la navigazione vanilla dell'entità (stessa famiglia dei villager):
gestione porte, salti di 1 blocco, nuoto di superficie. Limiti noti e come li
gestiamo:

| Limite vanilla | Mitigazione di design |
|---|---|
| Costoso su lunghe distanze | Destinazioni di lavoro entro 48 blocchi dal campo; esploratore a tappe intermedie (waypoint ogni ≤ 32 blocchi). Mai un singolo path > 64 blocchi |
| Si incastra su recinzioni, buche, acqua | Rilevamento incastro: se in 60 tick si sposta < 0,5 blocchi mentre dovrebbe muoversi → `RECUPERO`: stop, nuovo path con offset casuale; max 3 tentativi, poi abbandona l'obiettivo e ne sceglie un altro |
| Non sa aprire cancelli/recinti del player | Non deve: i cancelli del player sono confini. Se il path passa da un cancello chiuso, l'obiettivo è irraggiungibile → ne sceglie un altro |
| Può cadere da dirupi | Penalità di costo su dislivelli > 3; mai destinazioni oltre un vuoto; coraggio basso = penalità più alta |
| Ricalcolo continuo = costo CPU | Ricalcolo al massimo ogni 20 tick, o se la destinazione si è spostata > 2 blocchi, o dopo un incastro |
| Destinazione irraggiungibile | Timeout di viaggio: se non arriva entro (distanza × 40 + 200) tick, abbandona e registra il luogo come problematico per 1 giorno |

**Teletrasporto di recupero (ultima risorsa, configurabile):** solo se l'NPC è
a > 48 blocchi da ogni player, incastrato dopo 3 tentativi o fuori dal campo
a notte fonda, viene spostato al campo. Mai davanti agli occhi del player:
romperebbe l'illusione di vita autonoma. Disattivabile da config per i puristi
(con il rischio che un NPC resti perso: scelta dell'utente).

**Velocità:** camminata 0,5 (scala villager), fuga 0,65, rientro serale 0,55.
Niente sprint, niente elytra, niente cavalli in v1/v2.

---

## 10. Costruzione (costruttore)

### Modello

- Progetti = **schemi di blocchi** definiti in dati (lista di posizioni
  relative + tipo di blocco), non generati proceduralmente in v1. Ogni schema
  ha: nome, ingombro, lista materiali, ordine di posa (dal basso verso l'alto,
  fondamenta → pareti → tetto → arredo).
- **Lotto riservato:** prima di iniziare, il costruttore riserva un rettangolo
  di terreno libero vicino al campo nel registro lotti del mondo (§14). Dentro
  il lotto può posare; fuori, mai. Se il lotto è occupato da blocchi non
  sostituibili (costruzioni del player, strutture), progetto annullato e
  nuovo lotto cercato.
- **Ritmo:** un blocco ogni 15–25 tick (laboriosità), con animazione di posa e
  suono. Deve sembrare lavoro, non stampa 3D istantanea. Una capanna piccola
  (≈ 120 blocchi) richiede ~1 giornata di lavoro: è voluto, il player vede il
  progresso.
- **Materiali reali:** i blocchi posati consumano materiali dall'inventario
  del costruttore o dalla cassa del campo. Se manca materiale, il progetto si
  mette in pausa e il costruttore va a raccogliere/comprare (o aspetta il
  raccoglitore). Niente blocchi dal nulla: l'economia del campo deve girare.
- **Posa sicura:** posa solo in celle d'aria o sostituibili (erba alta, neve,
  fiori). Non rompe mai blocchi esistenti, nemmeno dentro il lotto: se una
  cella è occupata da qualcosa di solido, la salta e la segna; se le celle
  bloccate superano il 20%, progetto sospeso.
- **Accessibilità:** il costruttore deve raggiungere fisicamente ogni cella
  (entro 4 blocchi, linea di vista). Per il tetto usa ponteggi temporanei di
  terra/assi che rimuove a fine lavoro — solo blocchi posati da lui, registrati
  nel registro lotti, quindi rimovibili in sicurezza.

### Progetti v1 (sequenza del campo, in ordine)

1. **Angolo fuoco:** falò, 4 tronchi-seduta, torce. (Se il campo nasce senza)
2. **Banco del mercante:** banco, tettoia, cassa, lanterna.
3. **Magazzino aperto:** piattaforma, cassa doppia, tettoia, recinzione.
4. **Capanna piccola** (5×5, porta, 2 letti, tavolo): una per ogni 2 NPC,
   fino a coprire la popolazione.
5. **Sentiero e lampioni** tra le strutture (lastre + lanterne su pali).
6. Poi: manutenzione e abbellimento (fiori, recinzioni, orto decorativo v1).

Ogni progetto completato aggiorna la memoria di tutti gli NPC del campo
(letto assegnato, banco, cassa). Se il player distrugge una costruzione del
campo, il costruttore la ripara in coda ai progetti (solo blocchi del suo
schema, solo se ha materiali) — con cooldown di 1 giorno per non combattere
col player che sta ristrutturando.

---

## 11. Raccolta risorse (raccoglitore, e in parte esploratore)

Regole anti-devastazione, valide per tutti:

- **Whitelist stretta v1:** tronchi di alberi naturali (riconosciuti da foglie
  vicine entro 2 blocchi e assenza dal registro lotti), bacche dolci mature,
  mele cadute/oggetti a terra, fiori comuni. **Niente** minerali, niente
  pietra da pareti naturali, niente colture del player, niente blocchi
  piazzati (se non è chiaramente naturale, non si tocca).
- **Ripianta sempre:** tagliato un albero, pianta una piantina dello stesso
  tipo se ne ha (le piantine cadono dalle foglie: le raccoglie). Un albero
  ogni ~2.000 tick max per raccoglitore: il bosco deve restare un bosco.
- **Taglio dall'alto in basso** o con salita su ponteggi propri; le foglie
  decadono da sole (vanilla), l'NPC raccoglie le piantine cadute.
- **Inventario limitato:** 18 slot interni. Pieno → rientra, deposita nella
  cassa del campo, riprende. La cassa del campo è l'unica cassa che gli NPC
  aprono: mai casse del player, mai bauli di strutture generate.
- **Zona di raccolta:** entro 48 blocchi dal campo, mai dentro lotti altrui,
  mai a meno di 8 blocchi da costruzioni del player note (registro lotti +
  euristica: porte/letti/casse non del campo = zona protetta raggio 8).
- Attrezzo visivo in mano (ascia di pietra/ferro secondo disponibilità),
  animazione di taglio, tempo per blocco 20–40 tick. L'attrezzo non si rompe
  in v1 (frustrazione senza gameplay); in v2 si consuma e va ricomprato.

L'esploratore raccoglie solo in superficie lungo il percorso (bacche, fiori,
oggetti caduti) e soprattutto **segna luoghi**: alberi maturi, bacche, acqua,
grotte (ingresso, senza entrare in v1), pericoli. La sera condivide 1–2 luoghi
col campo (aggiorna la memoria degli altri): così il raccoglitore "sa" dove
andare il giorno dopo. È il primo vero comportamento emergente cooperativo.

---

## 12. Interazioni

### NPC ↔ player: saluto contestuale

- **Trigger:** player entro 12–16 blocchi, linea di vista, NPC sveglio e non
  in fuga. Cooldown: stesso player salutato al massimo ogni 6.000 tick
  (5 minuti), primo incontro sempre.
- **Comportamento:** si ferma (se non sta posando/tagliando: finisce l'azione,
  max 40 tick), si volta verso il player, gesto (braccio/cenno), battuta in
  chat localizzata con nome NPC, particelle leggere opzionali.
- **Contenuto contestuale** (template con variabili, pool ≥ 6 varianti per
  caso): primo incontro ("Piacere, sono {nome}, faccio il {mestiere}…"),
  mattino/sera/notte, pioggia, affinità alta/bassa, mestiere, oggetto in mano
  al player (smeraldo → accenno al banco; cibo → commento fame), evento
  recente (ha appena finito una costruzione, è fuggito da un mob).
- Se il player si allontana > 20 blocchi o passano 100 tick, l'NPC riprende
  la sua vita. Il saluto non blocca mai il player: nessuna finestra modale.

### NPC ↔ player: negozio/scambio

- **Apertura:** click destro su NPC sveglio e non in fuga → schermata di
  scambio stile villager (riuso dell'interfaccia mercante vanilla: lista
  offerte, slot di pagamento, risultato). Familiare per chiunque abbia giocato
  a Minecraft, zero UI nuova da imparare in v1.
- **Valuta:** smeraldi come valuta principale + **baratto** diretto
  (es. 8 tronchi ↔ 4 pane dal raccoglitore; 16 pietrisco ↔ 1 lanterna dal
  costruttore). Ogni mestiere ha 4–6 offerte fisse v1 con stock limitato.
- **Stock reale:** le offerte consumano l'inventario/cassa del campo. Stock
  esaurito = offerta bloccata finché non rifornisce (il mercante rifornisce
  la mattina da ciò che il campo ha prodotto; gli altri mestieri vendono solo
  il proprio surplus). Questo lega il negozio alla vita autonoma: se il
  raccoglitore non ha tagliato, non ci sono tronchi da comprare.
- **Prezzi:** base fissa per offerta; sconto affinità (§6); rincaro +1 se
  stock ≤ 2 (scarsità). Nessuna fluttuazione casuale: i prezzi devono essere
  prevedibili e onesti.
- **Durante lo scambio:** NPC fermo, rivolto al player, stato `COMMERCIA`;
  si chiude se il player si allontana > 8 blocchi, se arriva un pericolo
  (fuga), o dopo 1.200 tick di inattività. Altri player non possono aprire lo
  stesso NPC contemporaneamente.
- **Niente furti:** il player non può aprire l'inventario dell'NPC né la
  cassa del campo in v1? Decisione: la cassa del campo è apribile dal player
  (è un campo aperto, non una banca), ma prendere oggetti abbassa l'affinità
  di chi lo vede (−5, cooldown giornaliero). Semplice e leggibile.

### NPC ↔ NPC

- **Saluti e chiacchiere:** due NPC entro 4 blocchi in pausa/serata: si
  fermano 60–120 tick, si guardano, particelle/nota musicale occasionale,
  socialità ricaricata per entrambi. Cooldown per coppia 3.000 tick.
- **Serata al fuoco:** gli NPC liberi convergono all'angolo fuoco, siedono
  sui tronchi se liberi, chiacchierano a coppie. È la scena "mondo vivo"
  principale: deve funzionare bene visivamente.
- **Scambi interni (v1 semplificati):** niente trattative simulate; il
  trasferimento avviene tramite cassa comune (raccoglitore deposita,
  costruttore/mercante prelevano). Scambio diretto NPC-NPC con smeraldi = v2.
- **Condivisione informazioni:** la sera l'esploratore passa 1–2 luoghi nuovi;
  chi ha visto un pericolo lo segnala (gli altri evitano la zona per 1
  giorno). In v1 è un aggiornamento di memoria silenzioso, con battuta
  occasionale al fuoco.
- **Conflitti:** nessuno in v1. Affinità tra NPC solo per scegliere con chi
  chiacchierare/sedersi vicino.

---

## 13. Spawn e popolazione

- **v1 — nascita controllata:** uovo di spawn (creativa) + comando di spawn;
  opzionale in sopravvivenza: un oggetto "richiamo" craftabile che invita un
  NPC al campo (decisione di bilanciamento da prendere col resto della mod).
  Niente spawn naturale nel mondo in v1: prima si verifica che un campo
  funzioni, poi si popola il mondo (v2: campi generati vicino ai villaggi e
  viaggiatori rari).
- **Campo (insediamento):** il primo NPC posizionato crea un'ancora di campo
  nella sua posizione; gli NPC spawnati entro 64 blocchi si uniscono a quel
  campo, altrimenti ne fondano uno nuovo. Il campo ha: ancora, registro lotti,
  cassa comune (creata dal costruttore o presente allo spawn del primo NPC:
  falò + cassa + 2 letti come kit iniziale, così la vita parte subito).
- **Popolazione:** default max **8 NPC per campo**, max **32 NPC caricati**
  contemporaneamente consigliati (§15). Oltre il cap di campo, lo spawn viene
  rifiutato con messaggio (o fonda nuovo campo se lontano).
- **Persistenza:** gli NPC non despawnano mai (come i villager con nome).
  Se muoiono (mob, caduta, player): morte definitiva in v1, con messaggio in
  chat ai player vicini e lutto leggero (affinità/serata triste: battute
  dedicate per 1 giorno). Respawn/nuovi arrivi = v2 (un viaggiatore può
  unirsi al campo se c'è posto e un letto libero).
- **Nomi e skin:** assegnati alla nascita, mai cambiati. Nome univoco nel
  campo; skin per mestiere con varianti.

---

## 14. Salvataggio (NBT) e dati del mondo

**Per NPC (NBT dell'entità), schema versionato `aiVersion`:**

- Identità: nome, mestiere, tratti (4 valori), skin variant.
- Bisogni: energia, fame, socialità (float 0–100).
- Memoria: ID campo, letto, cassa, banco; luoghi noti (tipo + posizione +
  scadenza); player conosciuti (UUID, affinità, ultimo incontro, scambi);
  relazioni NPC (UUID, affinità).
- Stato: stato FSM corrente (al reload riparte da `INATTIVO` e rivaluta:
  mai riprendere a metà animazione), progetto in corso + indice blocco,
  inventario (18 slot), stock offerte, cooldown vari (ultimo saluto, ecc.).
- Orario personale: scostamenti routine derivati dai tratti (ricalcolabili,
  non serve salvarli: si salvano solo i tratti).

**Per mondo (SavedData):**

- Campi: ID, ancora, membri (UUID), registro lotti (rettangoli riservati,
  proprietario, progetto, blocchi posati dall'NPC per rimozioni sicure),
  progetti completati/in corso.
- Versione schema + migrazioni: ogni cambiamento di formato incrementa la
  versione e fornisce conversione; i dati sconosciuti si ignorano senza
  crashare.

Regole: salvataggio solo su cambiamenti (niente scritture per tick);
dimensioni limitate dai cap di memoria (§6); al caricamento, riferimenti
invalidi (letto distrutto, campo cancellato) vengono ripuliti e l'NPC si
riassegna o resta senza letto (dorme al campo) senza errori.

---

## 15. Performance

Budget di riferimento: **32 NPC caricati** senza impatto percettibile sul TPS
su hardware medio; 8 per campo è il caso normale.

| Meccanismo | Regola |
|---|---|
| Pensiero sfalsato | Valutazione FSM ogni 10 tick, offset = ID entità mod 10: mai tutti insieme |
| Percezione | Pericoli ogni 10 tick raggio 16; player ogni 20 tick; scansioni blocchi a fette con tetto per scansione (§8) |
| Pathfinding | Ricalcolo max ogni 20 tick per NPC; destinazioni ≤ 64 blocchi (§9) |
| Livello di dettaglio | NPC a > 64 blocchi dal player più vicino: pensiero ogni 40 tick, niente saluti/chiacchiere, azioni di lavoro semplificate (progresso a tempo invece che blocco-per-blocco visivo). A > 128 blocchi o chunk scarichi: congelato come le entità vanilla |
| Scansioni vietate | Mai scansioni di chunk interi per tick; mai ricerche globali di blocchi/entità |
| Allocazioni | Riutilizzo di liste/oggetti nelle scansioni; niente stringhe costruite per tick (battute solo all'evento) |

Criterio di accettazione: con 32 NPC attivi in un campo, il tempo medio per
tick del server non deve crescere più del ~10% rispetto allo stesso mondo
senza NPC (misurato con profiler/`/tick` in ambiente di test).

---

## 16. Anti-griefing e sicurezza

1. **Mai toccare roba del player:** niente rottura di blocchi fuori da
   whitelist naturale e registro lotti propri; niente apertura di casse/
   porte/cancelli non del campo; niente raccolta di oggetti droppati dal
   player entro 60 secondi dal drop (evita "mi ha rubato l'oggetto").
2. **Zone protette:** raggio 8 intorno a letti/porte/casse non del campo;
   rispetto dei lotti di altri campi; opzionale integrazione futura con mod
   di claim (v3), in v1 basta la config `protectedRadius` e i permessi.
3. **Niente PvP:** gli NPC non attaccano mai player o altri NPC; se colpiti,
   fuggono e perdono affinità. Se un player uccide un NPC, gli altri del
   campo lo ricordano (affinità −30 per tutti i testimoni entro 24 blocchi).
4. **Permessi/config server:** chi può spawnare NPC (OP di default per il
   comando), se la costruzione/raccolta sono attive, cap popolazione.
5. **Robustezza:** ogni azione su blocchi ricontrolla al momento dell'esecuzione
   (il mondo può essere cambiato dal path in poi); fallimenti silenziosi con
   cambio obiettivo, mai eccezioni che fermano il server; un NPC "rotto"
   torna a `INATTIVO` al campo invece di restare incastrato per sempre.

---

## 17. Configurazione (file JSON lato server, ricaricabile)

| Chiave | Default | Significato |
|---|---|---|
| `maxNpcsPerCamp` | 8 | Cap popolazione per campo |
| `maxNpcsLoadedWarn` | 32 | Soglia oltre cui avvisare in log |
| `enableBuilding` | true | Costruttore costruisce davvero |
| `enableGathering` | true | Raccolta risorse attiva |
| `enableShop` | true | Scambio col player attivo |
| `greetingRadius` | 14 | Raggio saluto automatico |
| `greetingCooldownTicks` | 6000 | Cooldown saluto per player |
| `protectedRadius` | 8 | Zona protetta intorno a strutture non del campo |
| `gatherRadius` | 48 | Raggio massimo di raccolta dal campo |
| `allowTeleportRecovery` | true | Teletrasporto di recupero fuori vista (§9) |
| `needDecayMultiplier` | 1.0 | Velocità decadimento bisogni (0.5–2.0) |
| `buildBlockIntervalTicks` | 20 | Ritmo posa blocchi (15–25 secondo laboriosità) |
| `deathAnnouncements` | true | Messaggio in chat alla morte di un NPC |

---

## 18. Roadmap: MVP v1 → v2 → v3

### v1 — "Un campo vivo" (MVP giocabile)

**Dentro:** 4 mestieri; bisogni (energia/fame/socialità/sicurezza); routine
completa giorno/sera/notte; FSM con priorità §7; memoria casa/luoghi/player/
relazioni; saluto contestuale; negozio con smeraldi + baratto e stock reale;
costruttore con sequenza progetti §10; raccoglitore con ripianto; esploratore
che segna luoghi e li condivide; serata al fuoco; spawn controllato + campo;
NBT completo; config §17; anti-griefing §16.

**Fuori:** spawn naturale, nuovi mestieri, quest, dialogo ramificato, scambi
NPC-NPC con valuta, famiglie, combattimento.

**Criteri di uscita v1 (tutti verificabili in gioco):**
- [ ] 4 NPC (uno per mestiere) vivono 3 giorni di gioco senza intervento:
      lavorano, mangiano, socializzano la sera, dormono la notte, nessuno
      resta incastrato > 1 minuto, nessuno muore di bisogni.
- [ ] Il costruttore completa banco + magazzino + prima capanna partendo da
      materiali raccolti dal raccoglitore, senza toccare blocchi del player
      piazzati apposta vicino al campo (test anti-griefing).
- [ ] Il player viene salutato con battute diverse per ora/affinità e può
      comprare almeno 1 oggetto da ciascun mestiere; lo stock si esaurisce e
      si rifornisce il giorno dopo.
- [ ] Salva/ricarica il mondo a metà giornata: NPC, bisogni, memoria,
      progetto in corso e affinità sono intatti.
- [ ] 32 NPC caricati: crescita tempo/tick server ≤ ~10% (§15).

### v2 — "Il mondo si popola"

**Dentro:** spawn naturale (campi vicino ai villaggi, viaggiatori che si
uniscono a campi con letti liberi); mestieri contadino (orto vero: semina/
raccolta su lotto proprio) e minatore (solo in cava designata dal lotto, mai
miniere libere) e guardia (difesa passiva del campo); scambi NPC-NPC con
smeraldi e prezzi interni; piccole richieste/quest ("portami 10 tronchi")
generate dai bisogni reali del campo; attrezzi che si consumano; relazioni
più ricche (amicizie preferite, regali); condivisione informazioni più
articolata; riparazioni e miglioramento edifici esistenti.

**Criteri di uscita v2:**
- [ ] Un mondo nuovo genera campi abitati senza intervento del player e un
      viaggiatore si unisce a un campo con posto libero.
- [ ] L'economia gira da sola per 7 giorni: cibo prodotto ≥ cibo consumato,
      smeraldi circolano tra NPC senza inflazione infinita (stock e prezzi
      stabili entro ±30%).
- [ ] Almeno 3 tipi di richiesta completabili dal player con ricompensa e
      effetto visibile (affinità/materiali).

### v3 — "Insediamenti che crescono"

**Dentro:** crescita del campo (nuove capanne → nuovi arrivi → villaggio);
specializzazioni e cambio mestiere; reputazione del player per campo;
eventi (mercato settimanale, festa serale, carovana tra campi); integrazione
claim/protezioni di altre mod; dialogo più ricco (template avanzati; LLM
opzionale solo come strato di battute, mai decisioni); ottimizzazioni per
100+ NPC (simulazione semplificata fuori vista).

**Criteri di uscita v3:**
- [ ] Un campo cresce da 4 a 12+ abitanti in modo autonomo e leggibile.
- [ ] Due campi si scambiano merci tramite carovana senza intervento.
- [ ] 100 NPC nel mondo con TPS stabile grazie alla simulazione a livelli.

---

## 19. Specifiche precise v1 per l'implementatore

### 19.1 Entità e valori base

- Entità mob pacifica, hitbox tipo villager (0,6 × 1,95), salute 20, nessuna
  armatura, non despawna, non può essere messa su barca/carrello in v1
  (evita rapimenti accidentali; rivalutare in v2).
- Velocità: camminata 0,5 · rientro 0,55 · fuga 0,65 (scala navigazione
  vanilla). Salto 1 blocco, porte del campo apribili, cancelli no.
- Inventario interno 18 slot; cibo minimo iniziale: 3 pane; smeraldi iniziali:
  mercante 8, altri 2.
- Kit campo al primo spawn: falò, cassa con 16 pane + 32 tronchi, 2 letti,
  4 torce. Serve a far partire il ciclo senza dipendenze circolari.

### 19.2 Tempi e soglie (tick; 20 tick = 1 secondo)

| Parametro | Valore |
|---|---|
| Valutazione FSM | ogni 10 tick, sfalsata per ID |
| Scansione pericoli | ogni 10 tick, raggio 16 |
| Scansione player (saluto) | ogni 20 tick, raggio 14 (12 se socievolezza < 35) |
| Cooldown saluto stesso player | 6.000 tick |
| Durata `SALUTA` | 60 tick max, poi riprende |
| Durata `MANGIA` | 60 tick (animazione), fame +40 (pane) / +25 (bacche, mela) |
| Sonno | energia +100 in 6.000 tick; sveglia a energia ≥ 95 o alba (tick 0) |
| Chiacchiera NPC-NPC | 60–120 tick; cooldown coppia 3.000 tick |
| Posa blocco (costruttore) | ogni 20 tick base (15 laborioso > 70, 25 se < 30) |
| Taglio tronco (raccoglitore) | 30 tick per tronco |
| Ricalcolo path | max ogni 20 tick |
| Rilevamento incastro | spostamento < 0,5 blocchi in 60 tick → `RECUPERO` |
| Timeout viaggio | distanza × 40 + 200 tick |
| Scambio aperto senza attività | chiusura dopo 1.200 tick |
| Decadimenti bisogni | energia −100/14.000 · fame −100/18.000 · socialità −100/36.000 (× tratti/config) |

### 19.3 Transizioni di stato (tabella normativa)

| Da | A | Condizione |
|---|---|---|
| qualsiasi (tranne `DORMI`) | `FUGGI` | Mob ostile ≤ 12 blocchi (≤ 16 se coraggio < 35) o danno subito |
| `DORMI` | `FUGGI` | Mob ostile ≤ 6 blocchi o danno subito |
| `FUGGI` | `TORNA_A_CASA` | Nessun pericolo da 100 tick e distanza dal pericolo > 20 |
| qualsiasi sveglio non in fuga | `COMMERCIA` | Click destro del player entro 4 blocchi |
| `COMMERCIA` | `INATTIVO` | Player > 8 blocchi, chiusura UI, timeout, pericolo (→`FUGGI`) |
| `INATTIVO`/`VAGABONDA`/`LAVORA` | `SALUTA` | Player in raggio, cooldown scaduto, linea di vista |
| `SALUTA` | stato precedente | Dopo 60 tick o player > 20 blocchi |
| `LAVORA`/`VAGABONDA` | `MANGIA` | Fame < 20 (subito) o fame < 40 in pausa pranzo/serata, con cibo disponibile |
| `LAVORA`/`VAGABONDA`/`SOCIALIZZA` | `TORNA_A_CASA` | Tick ≥ 13.000, o energia < 15, o temporale |
| `TORNA_A_CASA` | `DORMI` | Arrivato al letto assegnato (o al campo) e tick ≥ 13.500 o energia < 15 |
| `TORNA_A_CASA` | `RIFUGIO` | Path fallito 3 volte o notte fonda lontano da casa: fermo in luce fino ad alba |
| `DORMI` | `INATTIVO` | Tick ≥ 0 (alba) ed energia ≥ 80, o energia = 100 |
| `LAVORA` | `SOCIALIZZA` | Tick 11.000–13.000 e NPC libero vicino, o socialità < 15 con NPC entro 24 |
| `SOCIALIZZA` | `TORNA_A_CASA` | Tick ≥ 13.000 |
| `INATTIVO` | `LAVORA` | Orario di lavoro e obiettivo di mestiere disponibile |
| `INATTIVO` | `VAGABONDA` | Nessun obiettivo: camminata ≤ 12 blocchi dal campo, 200–400 tick |
| qualsiasi in movimento | `RECUPERO` | Incastro rilevato; max 3 tentativi poi abbandona obiettivo → `INATTIVO` |

Tempo minimo di stato (anti-oscillazione): `LAVORA` 200 tick, `SOCIALIZZA`
120, `VAGABONDA` 100; interruzioni priorità 1–2 (§7) ignorano il minimo.

### 19.4 Comportamenti minimi giocabili per mestiere

- **Costruttore:** sceglie il prossimo progetto della sequenza §10 → riserva
  lotto → verifica materiali (inventario + cassa) → se mancano, preleva o
  aspetta/lavora a raccogliere legno base → posa blocchi in ordine schema
  raggiungendo fisicamente le celle → a fine progetto aggiorna memoria campo
  e annuncia con battuta se un player è vicino.
- **Raccoglitore:** sceglie albero noto in memoria o ne cerca uno entro 48 →
  taglia i tronchi → raccoglie piantine/mele cadute → ripianta → se inventario
  ≥ 80% pieno o è sera, deposita in cassa. In alternativa bacche mature note.
- **Mercante:** di giorno sta entro 3 blocchi dal banco, guarda i passanti,
  saluta; la mattina rifornisce lo stock dalla cassa; la sera socializza al
  fuoco (vende anche lì: lo scambio si apre ovunque, il banco è scenografia
  e punto di riferimento, non un vincolo tecnico).
- **Esploratore:** all'alba sceglie una direzione (preferendo settori poco
  esplorati), tappe ogni ≤ 32 blocchi fino a max 96 dal campo, segna luoghi,
  raccoglie bacche/fiori in superficie, calcola il rientro per arrivare entro
  tick 12.000 (tempo stimato = distanza / velocità + margine 20%), la sera
  condivide 1–2 luoghi al fuoco.

### 19.5 Offerte negozio v1 (base, prima di sconto/scarsità)

| Mestiere | Vende | Prezzo | Compra (baratto) |
|---|---|---|---|
| Raccoglitore | 8 tronchi · 4 mele · 8 bacche · 2 piantine | 1 · 1 · 1 · 1 smeraldo | 4 pane ↔ 8 tronchi |
| Costruttore | 16 assi · 8 mattoni pietra · 4 recinzioni · 2 lanterne | 1 · 2 · 1 · 3 smeraldi | 16 tronchi ↔ 2 lanterne |
| Mercante | 4 pane · 8 torce · 8 frecce · 1 secchio | 1 · 1 · 1 · 3 smeraldi | 8 tronchi ↔ 1 smeraldo; 16 pietrisco ↔ 1 smeraldo |
| Esploratore | 4 fiori assortiti · 8 bacche · 1 mappa vuota | 1 · 1 · 2 smeraldi | 4 pane ↔ 8 bacche |

Stock iniziale per offerta: 4. Rifornimento mattutino solo se i materiali
esistono davvero in cassa/inventario. Sconto affinità e rincaro scarsità come
da §12. Prezzo minimo sempre 1 smeraldo (o baratto invariato).

### 19.6 Battute minime v1

Pool localizzati (chiavi di traduzione, italiano + inglese): primo incontro,
saluto mattino/pomeriggio/sera, pioggia, affinità alta (≥ 50) / bassa (≤ −30),
per mestiere (4 pool), progetto completato, fuga recente, fame. Minimo 4
varianti per pool comune, 3 per pool specifico. Variabili: `{nome}`,
`{mestiere}`, `{player}`. Mai due battute identiche di fila allo stesso player.

### 19.7 Checklist di consegna v1 per l'implementatore

1. Entità + FSM + bisogni + routine: un NPC solo sopravvive 3 giorni.
2. Campo + memoria + NBT: salva/ricarica senza perdite.
3. Saluto + negozio: interazione completa con stock reale.
4. Raccoglitore + costruttore: ciclo materiali → costruzione.
5. Mercante + esploratore + serata al fuoco + condivisione luoghi.
6. Anti-griefing, config, performance (test 32 NPC), rifinitura battute/skin.

Ogni passo è giocabile e verificabile da solo: se il tempo stringe, si taglia
dal fondo della lista (esploratore semplificato) senza rompere il ciclo base
raccogli → costruisci → commercia → dormi.

---

## Aggiornamento visione Alex (18/12): società, villaggi e tempo passato

Gli NPC spawnano randomicamente nel mondo e iniziano da soli: fondano un accampamento,
costruiscono case, si dividono i ruoli e il villaggio cresce come una piccola società.
Il player può trovare il villaggio, andarsene e tornare dopo giorni: deve trovarlo cambiato
in base al tempo passato (nuove case, qualcuno partito, qualcuno arrivato, villaggio più grande).

### Principio: simulazione del tempo passato (catch-up), non tick per tick
Quando i chunk sono scaricati o il mondo è chiuso, non si simula ogni tick. Al ritorno
(chunk ricaricato / mondo riaperto) si calcola il tempo trascorso e si applicano in una volta
cambiamenti coerenti e limitati:
- giorni trascorsi = max(giorni di gioco dai tick, giorni reali da orologio), tetto 14 giorni;
- opere proporzionali ai giorni (case del costruttore, piante del raccoglitore, piccole opere);
- possibili arrivi di nuovi abitanti (con tetto popolazione vicino alla casa);
- rara partenza/migrazione (mai se il villaggio resterebbe vuoto);
- tutto con limiti anti-griefing: solo terreno libero, mai blocchi del player.

### Cosa c'è già nella v1 (codice)
- Spawn naturale raro nel mondo + uovo di spawn + comando `/npc spawn`.
- Casa/accampamento per NPC, mestieri (costruttore, raccoglitore, mercante, esploratore).
- Costruttore: piccole opere e occasionalmente una vera casetta 5x5 (pareti, tetto, finestre, porta, torcia).
- Catch-up tempo passato implementato in `NpcEntity.catchUpElapsedTime`: salva ultimo istante
  (tick di gioco + tempo reale) in NBT; al ritorno applica crescita/arrivi/partenze come sopra.
- Routine giorno/sera/notte, saluto contestuale, scambio con smeraldo, salvataggio NBT.

### Tappe successive (non promesse nella v1)
- v2: registro villaggi vero (SavedData): fondazione condivisa, nome del villaggio, popolazione,
  magazzino comune, ruoli assegnati in base ai bisogni, nascite/famiglie, difese dai mob.
- v2: economia interna (NPC che scambiano tra loro), richieste al player ("ci serve legno").
- v3: più villaggi che si conoscono, carovane/migrazioni tra villaggi, strade tra insediamenti,
  crescita a paese con edifici speciali (mercato, fattoria, torre), eventi (feste, carestie).
- v3: conversazioni più ricche (memoria del player, reputazione), mai LLM nel loop dei tick.

---

## REVISIONE 18/12 (sera) — Vita vera e leggera, NIENTE catch-up come meccanica

Alex ha corretto la direzione: **non** vuole il trucco "calcola il tempo passato e
modifica il villaggio al ritorno". Vuole vita vera, ma leggera per il PC:

- Viaggiando trovi **piccoli accampamenti appena cominciati** (tenda, falò, 2-4 NPC),
  anche in zone nuove: la loro vita **inizia da lì**, niente lavoro finto già fatto.
- I campi nascono solo in **chunk già generati/caricati** vicino al percorso del player
  (56-88 blocchi): non generiamo/renderizziamo mondo lontano.
- Da scoperti, gli NPC vivono davvero (routine, costruzione **graduale**, crescita)
  mentre i chunk sono caricati. Se ti allontani e i chunk si scaricano, la vita è in
  pausa come i villager vanilla: onesto, zero trucchi.
- Per farli vivere anche a distanza, soluzioni gratuite e leggere:
  1. **LOD comportamentale**: vicino = AI completa; lontano (>64 blocchi) pensiero ogni
     ~5s, niente saluti/pathfinding continuo, solo lavoro graduale al campo.
  2. **Forceload mirato opzionale** (`forceLoadCamps`, default OFF, tetto 3 campi,
     raggio configurabile): tiene caricati solo i campi scoperti scelti.
  3. **Tick ridotti** ovunque: controlli campi ogni 10s, scoperta/forceload ogni 5s,
     arrivi rarissimi, migrazione ~1 controllo/giorno per NPC.
- **Migrazioni leggere**: chi parte cammina davvero via dal campo e sparisce solo
  lontano (96+ blocchi); chi arriva compare al bordo del campo e ci cammina dentro.
  Niente renderizzazione del viaggio, niente carovane simulate in v1.
- Il catch-up tempo passato è stato **rimosso dal codice** (resta solo una voce di
  config `catchUpEnabled=false` non implementata, per memoria storica).

Dettagli: `design_vita_vera.md`, `research_light_life.md`, `QA_PERFORMANCE.md`.
Codice: `CampManager` (generazione campi, scoperta, forceload, arrivi),
`CampRegistry` (registro persistente SavedData), `NpcLifeConfig` (limiti),
`NpcEntity` (LOD + migrazione a piedi).


---

## REVISIONE 18/12 (sera 2) — NPC player-like + equipaggiamento + late-game Nether

Alex: gli NPC devono avere **tutte le capacità di un player normale**, non decorazioni,
e hanno **bisogno** di armatura/armi/utensili per proteggersi e costruire.

### In v1 (codice)
- Inventario proprio 18 slot salvato NBT, fame 0-20, mangia dal suo cibo, si cura.
- Mining vero: cerca log/pietra/carbone/ferro in superficie vicino a casa (campione
  limitato anti-lag, anti-griefing lontano dal centro campo), cammina, colpisce con
  tempo di rottura, `destroyBlock` con drop veri, raccoglie i drop, attrezzo si consuma.
- Crafting periodico leggero: tronchi→assi→bastoni→attrezzi legno→pietra→ferro
  (piccone/ascia/pala/spada), fusione ferro grezzo+carbone, arco con filo.
- Armatura cuoio→ferro craftata e **indossata visibilmente** (armor layer + item in mano
  nel renderer); sostituzione quando si rompe/manca materiale.
- Costruzione consuma materiali raccolti (piccole opere 2 assi/pietra, casetta 32 assi).
- Difesa: mob ostile vicino → combatte se armato e in salute, altrimenti fugge a
  casa/luce; notte rientra al campo. Porte: pathfinding che le apre/attraversa.
- Performance: azioni a tick ridotti, scansioni solo vicine e periodiche, LOD lontano
  senza mining/combattimento (solo lavoro graduale con materiali già in tasca).

### Tappe
- v2: letti veri (dorme nel letto della casetta), fornace/banco usati fisicamente,
  cassa comune del campo, arco usato in combattimento, riparazione con incudine,
  armatura diamante (mining profondo vero), scambi NPC-NPC con inventario.
- v3/late-game: **portale rovinato** scoperto nel mondo → valutazione/riparazione con
  ossidiana raccolta → attivazione → **spedizione di gruppo nel Nether** con
  preparazione (armatura ferro+, cibo, oro per piglin, letti/ancore), rischi
  (lava, ghast, piglin, cadute), raccolta quarzo/blaze/antichi detriti, ritorno al
  campo, upgrade **Netherite** di armatura/utensili al banco da fabbro.
  Non promessa in v1: architettura predisposta (progressione equipaggiamento,
  inventario, gruppo/campo), tappa dedicata con test propri.
