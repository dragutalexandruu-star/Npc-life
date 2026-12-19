# Audit 3/4 — Sistema decisionale centrale + memoria/esperienze

**Ambito:** decisione prioritaria/utility con obiettivi concorrenti
(fame, viaggio, lavoro, famiglia, sicurezza) e memoria episodica
limitata (luoghi, risorse, aiuto, pericoli, abilità, preferenze).
**Nessun file esistente toccato.** Create solo classi pure nuove in
`src/main/java/it/alex/npclife/brain/`, test puri in `tools/brain/`
e questo report. Nessuna semplificazione dell'intelligenza, nessun
catch-up del tempo passato.

**Letti:** `design_cervello.md` (2851 righe, Parti A/B/C),
`staging_cervello/` (README, 3 sezioni, 6 classi), hook reali in
`NpcEntity.java` (3021 righe) e servizi family/economy/trade/culture.

---

## 1. Sintesi

| # | Esito |
|---|-------|
| 1 | Oggi non esiste un sistema decisionale centrale: la priorità è una cascata hardcoded in `NpcEntity.tick()` (vedi §2). Funziona, ma fame/viaggio/lavoro/famiglia/sicurezza non si contendono mai sullo stesso asse e non c'è memoria delle esperienze che sposti le scelte. |
| 2 | Lo staging cervello è uno scheletro utile ma non integrabile così com'è: utility moltiplicativa diversa dal design, nessuna interruzione/ripresa, memoria senza luoghi/persone/abilità, mappe abilità **senza tetto**, nessuna serializzazione (§2.2). |
| 3 | Create 6 classi pure (2503 righe) che implementano il design: `DecisionEngine` (utility + impegno/interruzione/ripresa/backoff), `ExperienceMemory` (5 magazzini cappati con decadimento), candidate/contesto tipizzati, codec primitivo NBT-friendly. |
| 4 | Tempo solo **vissuto**, per costruzione: motore e memoria possiedono orologi interni che avanzano solo a delta clampati. Chunk scaricato/reload non fanno maturare nulla. |
| 5 | 132 controlli puri verdi con il JDK in `.tools`, lint pulito, zero dipendenze Minecraft/Fabric. Integrazione in `NpcEntity` **non** fatta (fuori ambito): mappa hook e fasi in §6. |

### File creati

| File | Righe | Ruolo |
|------|------:|-------|
| `src/main/java/it/alex/npclife/brain/GoalKind.java` | 52 | Categorie obiettivo (EAT…EXPLORE) |
| `src/main/java/it/alex/npclife/brain/DecisionCandidate.java` | 215 | Azione candidata: efficacie, costi, rischi, veti, scadenza |
| `src/main/java/it/alex/npclife/brain/DecisionContext.java` | 147 | Stato interno: bisogni, pressioni, minaccia, tratti |
| `src/main/java/it/alex/npclife/brain/DecisionEngine.java` | 770 | Punteggio, impegno, interruzione, ripresa, serializzazione |
| `src/main/java/it/alex/npclife/brain/ExperienceMemory.java` | 1183 | Episodi/luoghi/persone/abilità/preferenze, decay, query, serializzazione |
| `src/main/java/it/alex/npclife/brain/BrainCodec.java` | 136 | Contratto mappe/liste primitive + lettura tollerante |
| `tools/brain/BrainTestMain.java` | 829 | 132 controlli headless |
| `tools/brain/run_brain_tests.sh` | 17 | Compila+esegue con JDK `.tools` (modello: `tools/trade/`) |

I nomi sono volutamente diversi da quelli staging (`UtilityScorer`,
`EpisodicMemory`, `SkillLearning`): spostare lo staging verbatim in
`src/.../brain/` accanto a queste classi duplicherebbe i concetti.
Raccomandazione: ritirare le classi staging cervello o fonderle,
non affiancarle.

---

## 2. Audit dello stato attuale

### 2.1 La decisione oggi è una cascata, non una contesa

In `NpcEntity.tick()` (riga 960) l'ordine è fisso e totale:

1. pensiero sfalsato LOD vicino/lontano (983–999), fame lenta
   `foodLevel` 0–20 (1001–1004), `familyTick` (1005);
2. migrazione in corso → mangia/combatti/viaggia (1009–1013);
   carovana → idem (1014–1019);
3. notte/sera → mangia/combatti, poi casa/falò (1023–1054);
4. bambini/teen → rami dedicati (1055–1056);
5. adulto vicino: clienti economia, mangia, combatti, craft,
   raccogli drop, continua mining (1059–1071);
6. adulto lontano: casa, mining pre-scoperta, build/pianta lenti;
7. giorno vicino: switch per mestiere (1116–1151).

Conseguenze concrete:

- **Nessuna contesa reale.** Un NPC sazio ma con figlio affamato,
  carovana in partenza e turno da finire non "sceglie": vince
  sempre il ramo più in alto. La migrazione è un tiro casuale con
  gate (`maybeDecideMigration`, 1409: probabilità config, mattina,
  niente partner/figli minori/impresa), non una valutazione.
- **Interruzione senza ripresa.** Combattimento/fame interrompono
  mining e lavoro, ma non esiste checkpoint: `mineTarget` resta
  per caso di stato, build/carovana/migrazione ripartono dai loro
  timer. Nessun concetto di "stavo facendo X al 45%, riprendo".
- **Lontano di giorno non mangia e non si difende.** I rami
  `tryEat`/`tickCombat` diurni sono sotto `if (!far)` (1062–1071);
  il ramo far fa solo casa/mining lento/build. Di notte invece
  mangia/combatte anche lontano. In integrazione la generazione
  candidate LOD non deve far sparire fame/sicurezza da lontano:
  vanno ridotte le candidate costose, non i bisogni vitali.
- **Bisogni quasi assenti come stato.** Esistono `foodLevel`,
  salute e ora del giorno; energia/socialità/comfort del design
  non hanno ancora una sorgente reale. Il contesto decisionale li
  prevede, ma in integrazione vanno mappati da proxy onesti
  (ora/riposo, `lastSocialTick`, famiglia) o introdotti come stato
  vero — non inventati a ogni pensiero.
- **Nessuna memoria esperienziale.** `Affinity` (max 24, decay
  giornaliero) e `FamilyData` ricordano relazioni/parentela, ma
  nessuno ricorda "lì mi hanno attaccato", "quel bosco era vuoto",
  "il player mi ha salvato", "minare in grotta di notte va male".
  Ogni giorno riparte uguale: è il vuoto che `ExperienceMemory`
  riempie senza duplicare affinita'/parentela (restano loro).

Punti di forza da preservare: pensiero sfalsato LOD (10/100 tick),
elapsed cappato anti catch-up in `familyTick` (1866:
`min(now-last, 400)`), movimento a passi solo in chunk caricati
(carovana/migrazione, passi da 14 blocchi), NBT difensivo con
default per mondi vecchi (`addAdditionalSaveData` 2789,
`readAdditionalSaveData` 2830).

### 2.2 Lo staging cervello non basta

| Classe staging | Gap rispetto a design/ambito |
|---|---|
| `UtilityScorer` (25 righe) | Formula moltiplicativa `bisogno×personalità×…/costo`, mentre il design Parte B §5.1 prescrive somma pesata B/P/S/E/O/R con pesi rinormalizzati. Niente costi separati (distanza/tempo/risorse/corpo/morale), niente veti/quasi-veti, niente bonus critico, niente impegno/interruzione/ripresa, scelta "seconda all'85%" senza margine/softmax deterministico. |
| `EpisodicMemory` (36 righe) | Solo episodi `(tick, kind, subjectHash, salienza, valenza)`: niente luoghi/risorse/pericoli, niente aiuto/fiducia, niente abilità/preferenze, niente dedup, niente fonte/confidenza, `subjectHash` con collisioni e senza identità stabile, consolidamento che **cancella** sotto 0,4 invece di rafforzare i recenti, nessuna serializzazione. |
| `SkillLearning` (20 righe) | `HashMap` abilità/preferenze **senza tetto** (viola "se non ha un tetto, non entra"), niente ruggine, niente contesto, niente tetto anti-farm osservazione. |
| `BrainConfig`/`Personality`/`EmotionState` | Fuori da questo ambito; non copiati per non duplicare. Serviranno in integrazione, ma vanno riconciliati con tratti già esistenti (`FamilyData.creativity/intelligence`, interessi infantili) invece di crearne una seconda copia. |

Conflitti nel design da risolvere in integrazione (non nascosti):
tetto episodi **48** (Parte A §5.1) vs **24** (Parte B §2.4) vs
**32** (`BrainConfig` staging) — qui default 32, configurabile
8–64. Costo distanza design "1 punto/16 blocchi" renderebbe un
viaggio da 500 blocchi strutturalmente impossibile: qui costo
logaritmico cappato a 12, scontato per i viaggi, e contratto che
`distanceBlocks` è il prossimo tratto (coerente coi passi da 14).

---

## 3. Sistema decisionale implementato

### 3.1 Candidate e contesto

`DecisionCandidate` (builder, tutto clampato/finito, NaN-safe):
categoria `GoalKind` (EAT, SEEK_FOOD, WORK, TRAVEL, EXPLORE,
FAMILY, SAFETY, REST, SOCIAL, HELP), sette efficacie
(fame/sicurezza/lavoro/viaggio/famiglia/riposo/socialità),
fit progetto/sociale/emozione/opportunità/routine, bias
memoria/preferenza, fit abilità, costi (distanza prossimo tratto,
tempo, risorse, energia, fame), rischio probabilità×gravità +
pericolo noto da memoria, veto duro/quasi-veto con motivo,
obbligo, costo morale, riprendibilità, tempo minimo di impegno,
scadenza in tick rimanenti, soggetto/abilità/contesto/destinazione
con codice dimensione. Se il chiamante dichiara solo la categoria,
l'efficacia tipica è dedotta (una candidata EAT senza
`hungerRelief` sarebbe un errore silenzioso).

`DecisionContext`: bisogni 0–100 (100=soddisfatto; helper
`foodLevel(0..20)` per l'hook reale), salute, pressioni lungo
orizzonte lavoro/viaggio/famiglia, gap ricchezza/competenza,
minaccia percepita (livello+distanza, niente onniscienza),
buio/notte/riparo, paura/attivazione, nove tratti 0–100, seme
stabile per NPC. **Il tempo non sta nel contesto** (vedi §5).

### 3.2 Punteggio

```
U = (100·(wB·B + wP·P + wS·S + wE·E + wO·O + wR·R)
     + memoria·8 + preferenza·6 + (abilità−0,5)·6
     + bonus critico) · veto
    − distanza − tempo − risorse − corpo − rischio − morale
    + impegno/ripresa/scadenza + rumore deterministico
```

- Pesi base design 0,34/0,22/0,14/0,10/0,10/0,10, ridistribuiti
  dai tratti (laboriosità→progetto, socievolezza→sociale,
  curiosità→opportunità e contro-routine…) e **rinormalizzati**.
- `B` in noisy-or tra urgenze quadratiche (`d²`, design §1.4) e
  pressioni: mangiare coi figli da affamato vale più che mangiare
  da solo, senza superare 1. Fame bambini/malati ×1,3, famiglia
  con dipendenti piena, sicurezza da minaccia²+buio, lavoro da
  max(pressione, gap competenza, gap ricchezza×ambizione).
- Costi espliciti e scomposti in `ScoreBreakdown` (debug/dialoghi:
  ogni decisione deve poter diventare una frase). Rischio modulato
  da coraggio/cautela/paura; notte fuori casa penalizza il non-
  sicuro; costo morale scala con l'onestà.
- **Bonus critico +30** (fame<20, energia<15, socialità<15 con
  qualcuno vicino, famiglia in crisi, minaccia≥0,6), +5 se due
  critici insieme. Vince quasi sempre, mai contro la fuga.
- **Pericolo imminente fuori dalla utility**: minaccia ≥0,85, o
  ≥0,65 entro 6 blocchi senza riparo, o salute<20% con minaccia
  ≥0,5 → solo SAFETY (o soccorso FAMILY con `safetyGain≥0,7`)
  eleggibile; se manca, transizione `EMERGENCY` e il chiamante
  fugge con `tickCombat`/`fleeFrom` esistenti.
- Veto duro mai superato; quasi-veto superabile in disperazione
  (fame<10 → pavimento 0,55 per mangiare/cercare cibo; emergenza/
  soccorso → 0,7): è così che nasce "ruba pane per i figli"
  senza renderlo normale da sazi.
- Scelta ravvicinata: softmax tra le prime 3 entro 8 punti,
  temperatura 6 (3 se attivazione alta = impulsivo), seme stabile
  (NPC+conteggio decisioni): reload non cambia le scelte, test
  riproducibili. Critici/emergenze/scadute: scelta deterministica.
- Candidate cappate a 24 con ritenzione prioritaria di
  sicurezza/rimedi critici/impegno/sospesi: una generazione
  difettosa non può tagliar via la fuga.

### 3.3 Impegno, interruzione, ripresa

Stato per NPC: un impegno corrente + pila sospesi max 4, ognuno
con progresso, checkpoint stringa, tick vissuti di inizio/ultimo
progresso, tempo minimo, riprendibilità, fallimenti, backoff,
scadenza, obbligo, conteggio interruzioni.

Uno sfidante interrompe solo se: emergenza; corrente impossibile/
assente/vetato; sfidante critico e corrente no; tempo minimo
trascorso **e** margine > soglia di cambio (6 + progresso·8 +
non-riprendibile 6 + obbligo·4, +8 se quasi finito, cap 20);
occasione eccezionale (+25, +35 se quasi finito non riprendibile);
scadenza+obbligo urgente. Altrimenti `CONTINUE`: niente
oscillazione a ogni pensiero.

L'interrotto riprendibile con progresso/checkpoint/obbligo viene
sospeso (one-shot senza progresso: abbandonato, non occupa la
pila); alla ripresa conserva progresso/checkpoint, con bonus che
decade con l'età vissuta della sospensione (emivita 3 giorni) e
scadenza dopo 7 giorni vissuti (salvo quasi finito). Fallimenti
reali (`reportFailed`): backoff e riprova, **terzo fallimento =
abbandono** (design §3.5, niente loop sulla porta chiusa).
`interruptCurrent()` per interruzioni esterne (combattimento).
`rank()` punteggia senza mutare stato, per debug/shadow mode.

---

## 4. Memoria esperienziale implementata

Cinque magazzini, tetti default **episodi 32, luoghi 32, persone
24, abilità 12, preferenze 64** (configurabili con clamp), tutti
con decadimento in giorni vissuti e sfratto per ritenzione
(permanenti/fissati/debiti attivi protetti):

| Magazzino | Regole chiave | Decadimento |
|---|---|---|
| Episodi | Solo salienti (intensità≥55 o nascita/morte/unione/tradimento/progetto); dedup stesso tipo+soggetto+luogo entro 1 giorno → rinforzo e ripetizioni; fonte vissuto/osservato/insegnato/raccontato pesa forza ed emivita; permanenti (intensità≥90 famiglia) pavimento 0,5 | Emivita 5/12/30 giorni per intensità, ×fonte, ×ripetizioni; sotto 0,08 cancellati |
| Luoghi | Casa/letto/lavoro/risorsa/cibo/acqua/pericolo/negozio/falò/grotta/portale/casa familiare/punto aiuto; fusione entro 3 blocchi stesso tipo/dettaglio/**dimensione**; successo rinforza, vuoto dimezza e alla seconda volta dimentica; `bestPlace` pesa forza/resa/successi contro distanza/pericolo/vuoti, forza minima 0,15 | Risorse 7g, pericolo 4g (danger 3g), lavoro/negozio 14g, grotta/portale 21g, falò/famiglia 30g, casa/letto fissati ∞ |
| Persone | Aiuto ricevuto/dato, danno/tradimento, gratitudine con saturazione, fiducia solo su fatti (sale piano, crolla col tradimento), rispetto, debiti, famiglia fissata. **Non** duplica `Affinity`/`FamilyData` | Gratitudine emivita 10g, fiducia→50 in 60g, rispetto→50 in 90g; dimenticati solo se deboli, vecchi, senza debiti/famiglia |
| Abilità | Livello 0–100/dominio; pratica/osservazione (×0,4, tetto 1,5/giorno anti-farm)/mentore (×1,8); interesse infantile ×1,3; genio dominio ×2,2; efficienza 1+0,4%/livello | Ruggine dopo 14g: −1/settimana, mai sotto 60% del picco |
| Preferenze | Bandit contestuale azione+contesto → −1..1, α=0,15·(0,6+intelligenza/100) calante coi tentativi; contesti ignoti restano neutri | Verso 0, emivita 21g; potatura deboli vecchie |

Pericoli: `recordDanger` crea luogo di pericolo, episodio se grave
e contamina i luoghi noti vicini (il bosco diventa "dove mi hanno
attaccato"). `dangerAt` separa **freschezza del pericolo**
(decade in giorni, più piano se attacchi ripetuti = "posto
maledetto") da **forza del ricordo** (resta per dialoghi/
sentimento). Consolidamento nel sonno: rafforza gli episodi
recenti non consolidati in proporzione alla qualità del sonno,
una volta sola, pota i deboli; `strongestRecentEpisode` per
sogni/racconti. Query decisione: `biasFor` scomposto
(persona/luogo/pericolo/abilità/preferenza) pronto da copiare in
candidata, `feelingAbout` con asimmetria tradimento>danno>aiuto,
`trustOf`/`gratitudeOf`/`helpBalance`, `skillLevel/Efficiency`,
`preferenceFor`. Dimensioni isolate ovunque (stesse coordinate in
overworld/Nether = luoghi diversi; candidato con
`targetDimensionCode`).

Fuori ambito, dichiarato: memoria semantica/fatti, teoria della
mente, percezione, emozioni/personalità complete, HTN progetti di
vita, dialoghi. Le interfacce qui (bias, breakdown, episodi) sono
i punti dove agganciarli senza riscrivere.

---

## 5. Niente catch-up, serializzazione

**Tempo vissuto per costruzione.** `DecisionEngine` avanza solo
con `advanceLivedTicks(delta)` clampato a [0, 24000]/chiamata;
`ExperienceMemory` solo con `advanceLivedDays(delta)` clampato a
[0,1] giorno/chiamata. Il chiamante passa l'elapsed cappato come
già fa `familyTick`; tempo del mondo/reale non entra mai. Test:
avanzamento di 10 milioni di tick = 1 giorno; 365 giorni in una
chiamata = 1 giorno vissuto. A chunk scaricato: niente decade,
niente si consolida, niente scade, niente si impara.

**Serializzazione primitiva.** `toMap()`/`fromMap()` su motore e
memoria producono/consumano solo `Map<String,Object>`,
`List<Object>`, `Integer/Long/Double/Boolean/String` (enum come
nome stabile, chiavi corte, versione 1). `BrainCodec
.findNonPrimitive` verifica ricorsivamente il contratto (usato nei
test). `fromMap` tollera chiavi assenti, tipi sbagliati, enum
futuri, NaN, liste enormi: clamp + tetti riapplicati, mai crash —
stesso stile difensivo di `FamilyData`/`Affinity`.

Adattatore NBT futuro (da scrivere in integrazione, ~1 classe):
mappa→`CompoundTag`, lista→`ListTag`, tipi 1:1
(`putInt/putLong/putDouble/putBoolean/putString`); chiavi
consigliate `NpcBrainDecision` e `NpcBrainMemory` accanto a
`NpcFamily`/`NpcAffinity` in `addAdditionalSaveData`/
`readAdditionalSaveData`, assenti = stato pulito (mondi vecchi).
Attenzione dimensione: con tetti pieni sono ≤164 voci memoria +
≤5 impegni; le stringhe (UUID soggetto 36 char, chiavi
azione/contesto/abilità) dominano il peso. Se il budget NBT
(~3,9 KB design) va rispettato stretto, in integrazione mappare
azione/contesto/abilità a codici corti o ridurre preferenze a 32:
da misurare con NBT vero, non stimato qui.

---

## 6. Mappa hook reali e piano di integrazione

Non implementata (ambito: solo classi nuove). Fasi piccole,
ognuna verificabile in gioco, cascata attuale come fallback:

| Fase | Cosa | Hook reali |
|---|---|---|
| 0 Shadow | Genera candidate, `rank()`, logga scelta vs cascata; nessuna azione cambia | Fine pensiero in `tick()`; breakdown come riga debug |
| 1 Memoria sola | Registra eventi veri, bias letti ma non ancora decisivi | `tryEat`/`shareFoodWith` (526) → aiuto/cibo; `tickCombat`/`fleeFrom` (1552) → pericolo; mining riuscito/vuoto → risorsa; carovana/migrazione → viaggio; morte/nascita in `die`/`familyTick` → episodi permanenti; sonno notturno → `consolidateOnSleep` |
| 2 Decisione adulto vicino di giorno | Candidate da rami esistenti; `EMERGENCY`/critici delegano a `tickCombat`/`tryEat`; `NO_ELIGIBLE` → cascata | Switch mestiere, `tickEconomyCustomer` (2609), `maybeDecideMigration` diventa candidata TRAVEL con pressioni invece di tiro casuale |
| 3 Impegno/ripresa | Checkpoint mining/build/carovana; progresso e fallimenti reali | `mineTarget/mineProgress`, `buildsDone/housesBuilt`, `caravanPhase/startCaravan` (383), `migrating`; `reportFailed` su target invalido/materiali finiti |
| 4 LOD/famiglia/economia | Candidate ridotte da lontano (mai senza fame/sicurezza), pressioni da famiglia/impresa, bambini/teen con candidate proprie | `family.stage()`, `Affinity`, `NpcEconomyData` (datore/salario/impresa), `TradeService` carovane |

Contesto da sorgenti vere: `foodLevelValue()` (370)×5, salute,
`dayTime`, minaccia da scan combattimento esistente (niente nuove
scansioni), tratti da `FamilyData` (creatività/intelligenza/
interessi) + tratti nuovi solo se persistiti una volta sola.
Avanzamento orologi: elapsed cappato del pensiero, come
`familyTick`. Decadimento memoria: controllo giornaliero sfalsato
esistente (`nextFamilyDayTick`) o frazioni a pensiero.

Rischi integrazione: doppia verità se cascata e motore decidono
insieme (shadow prima, poi un solo proprietario per ramo);
candidate generate male (veti onesti, distanza prossimo tratto);
tuning pesi senza debug (breakdown obbligatorio in log/comando);
costo pensiero (≤24 candidate, aritmetica semplice, ma da
misurare con profiler a 32 NPC, non dichiarato leggero a priori).

---

## 7. Verifica

```bash
bash tools/brain/run_brain_tests.sh
# BrainTestMain: 132 controlli OK
```

Compila solo le 6 classi pure + test con
`.tools/jdk-21.0.13.1+2/bin/javac` (anche `-Xlint:all`, pulito) ed
esegue headless. Copertura: contesa fame/lavoro/viaggio/famiglia/
sicurezza con vincitori che cambiano al cambiare dello stato,
urgenza quadratica, emergenza che batte fame critica, soccorso in
emergenza, veto duro/quasi-veto in disperazione, costi/rischi/
personalità, viaggio lungo non vetato, input NaN/infiniti,
impegno che tiene/interrompe/riprende con checkpoint, backoff e
abbandono al terzo fallimento, scadenza sospensioni, niente
catch-up, determinismo seme, tetto candidate con sicurezza
trattenuta; memoria: soglia salienza, dedup, tetti con permanenti/
fissati/debiti protetti, decadimenti, risorsa vuota×2, pericolo
fresco vs ricordo, dimensioni isolate, aiuto/tradimento/debito,
abilità osservazione cappata/mentore/genio/ruggine, preferenze
contestuali, bias che sposta una scelta reale tra due boschi,
round-trip serializzazione, dati sporchi, tetti in caricamento,
contratto solo-primitivo verificato ricorsivamente.

Tre test hanno corretto il codice, non viceversa: pericolo
episodico che decadeva in 30 giorni invece che in giorni
(freschezza separata), tradimento che non superava la gratitudine
precedente, sentimento episodico dove un tradimento pesava come
un aiuto. 

**Non verificato:** build Gradle completa e comportamento in
gioco (nessun file esistente toccato, classi senza dipendenze:
la compilazione pura è la prova pertinente qui; il jar va comunque
ricompilato dal proprietario dell'integrazione), tuning dei pesi
con NPC veri, costo tick misurato, dimensione NBT reale.

## 8. Decisioni aperte per Alex/integratore

1. Tetto episodi: 24, 32 (default qui) o 48? Cambia solo `Caps`.
2. Tratti: riusare/estendere quelli in `FamilyData` o adottare la
   `Personality` staging persistendola una volta? Mai entrambe.
3. Energia/socialità: stato vero nuovo o proxy da ora/famiglia?
4. Budget NBT stretto (codici corti, preferenze 32) o leggibilità
   delle chiavi stringa?
5. Shadow mode quanto a lungo prima di dare al motore il primo
   ramo vero (consigliato: adulto vicino di giorno)?
