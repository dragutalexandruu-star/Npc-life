# Ricerca reward e punishment — NPC Life

> Richiesta Alex 2026-12-29. Metodo: lead scan su STATO_PROGETTO, design_cervello,
> STRUTTURA_INTELLIGENZA, RICERCA_GENERALE, VITALITA, MEMORIA_SPAZIALE e codice
> learning, poi 5 agent deep paralleli. Dettagli e fonti complete in
> `research_reward/01..05` (3.825 righe). Nessuna modifica a `src/`, nessun upload.
> Vincoli rispettati: vita vera graduale, niente catch-up, niente LLM esterno,
> complessità non ridotta, fighting solo con motivo.

## Raccomandazione principale

**Non aggiungere un secondo cervello RL.** Il sistema attuale è già la forma
giusta — bandit contestuale tabulare (EWMA) come bias clampato tra opzioni
sicure, sopra fasce di priorità rigide e utility — ma oggi è in gran parte
**write-only e con un bug di segno**: impara cose che non usa, e in due punti
impara che fallire conviene. La sequenza giusta è: correggere segno e lettura,
poi reward da effetto verificato, poi esplorazione mascherata, poi strato
sociale (norme/incidenti/sanzioni graduate) e semantico (credenze distillate).
Q-learning come controllore della vita: no (stati esplodono, campioni vissuti
insufficienti senza catch-up, illeggibile). Al massimo micro-problemi chiusi
come bias clampato.

## Cosa già abbiamo (verificato nel codice)

- `ExperienceMemory.recordOutcome`: preferenza azione+contesto, valore -1..1,
  `value += alpha*(reward-value)`, alpha ~0.165 che cala coi trials; skill
  0..100 con pratica/osservazione/mentore, interesse infantile x1,3, genio x2,2;
  episodi salienti, luoghi, persone (fiducia/gratitudine), decay su giorni
  vissuti, caps duri, persistenza NBT.
- Vitalità soft: timer 5 giorni vissuti, crediti proporzionali alle azioni,
  protezioni anti-morte-ingiusta (VITALITA.md).
- Memoria spaziale personale + bacheca campo, leader che delega, commitment
  con fasce rigide, fighting solo con motivo registrato.

## Gap critici (da chiudere prima di aggiungere)

1. **Bug di segno**: fallimenti `gather` (+0.4) e `work` (+0.35) registrati con
   reward positivo → la preferenza sale anche fallendo. `work|day` è una delle
   sole due preferenze davvero lette in decisione.
2. **Write-only**: ~28 chiavi scritte, `preferenceFor` letto in 2 punti
   (`work|day/night`, `swim|crossing`); `biasFor`/`feelingAbout` mai chiamati;
   `consolidateOnSleep` mai chiamato; OBSERVED/MENTORED mai usati;
   childhoodInterest/geniusDomain sempre false, intelligenza hardcoded 50/60.
3. **Aliasing skill**: tutto finisce in skill `"survival"` — generalizzazione
   selvaggia invisibile.
4. **Fossilizzazione**: trials non decadono mai, alpha→~0,015 a 500 prove:
   NPC anziano non reimpara. Serve pavimento alpha 0,035 e conteggi efficaci
   decadenti.
5. **Reward a magnitudine fissa** per tipo azione: misura tasso di successo,
   non utilità; azioni banali ripetibili saturano (reward hacking in piccolo).
   Stesso rischio nei crediti vitalità: rompi-e-piazza, chest shuffle,
   craft spazzatura, pacing.
6. Doppio magazzino luoghi (ExperienceMemory.places + SpatialMemory) con
   doppio conteggio pericolo; NBT memoria ~19-27 KB a caps pieni.

## Design proposto (compatibile con la visione)

### 1. Bandit contestuale corretto (topic 01)
- Reward da **effetto verificato**: Δbisogni + Δscorte a rendimenti
  decrescenti/scarcity − tempo − danno, clamp [-1,1]; tetti giornalieri per
  chiave; fallimento informativo ≠ colpevole (pathfinding rotto non punisce).
- Bias clampato ±6 punti utility, mai sopra fasce/bisogni critici/veti duri
  (action masking: l'apprendimento sceglie tra opzioni già sicure).
- Esplorazione: bonus UCB mascherato `curiosity*min(3.5, 1.2*sqrt(ln(2+N)/(1+n)))`,
  zero in emergenza/bisogno critico/rischio/notte. No epsilon-greedy.
- Contesto max 1-2 dimensioni enum, mai coordinate/ID persona; backoff
  gerarchico con shrinkage k=4-8; prior personalità come pseudo-conteggi.
- Credito causale su catena di opzioni (max ~5 anelli, pesi 0,6/0,25/0,15
  somma ≤1) solo per esiti ritardati; niente eligibility su tick.

### 2. Anti-pitfall (topic 02)
- Pagare solo delta netto verso deficit, addebitare l'inverso (shaping
  potential-based come disciplina anti-loop); saturazione da bisogno pieno.
- Punizione: gerarchia masking > rimozione guadagno > saturazione > bias
  piccolo; sempre alternativa rinforzata pronta (mai estinzione nuda);
  perdono programmato con decay.
- Learned helplessness: ogni segnale avverso deve superare test di
  controllabilità; fallimento sempre locale/specifico/temporaneo; scala di
  successi garantiti; protezioni vitalità fuori dal canale appreso per
  costruzione (stare fermo non deve diventare strategia ottimale).
- Drive intrinseci con sazietà propria (socialità/gioco/esplorazione/mestiere):
  a vitalità piena l'NPC non deve spegnersi. Curiosità esauribile, anti
  noisy-TV (cascate/fuoco/spawner non pagano).
- Motiveless: registro motivi chiuso + masking, attribuzione con confidenza
  prima della reazione, niente transitività aggro, de-escalation con cooldown,
  motivo leggibile in debug; fame/frustrazione/vitalità bassa mai motivi.

### 3. Sociale: premi e sanzioni (topic 03)
- Catena: norma (legittimità/chiarezza) → incidente (danno, intenzione,
  prove, testimoni; anche atti prosociali, max 32/campo) → risposta graduata
  → reintegrazione → memoria che decade.
- Standing per pubblico a 3 dimensioni (fiducia, prestigio, appartenenza) +
  timore separato mai sommato (lezione CK3: opinione ≠ dread).
- Premi R1-R6 sociali prima che materiali: grazie specifico, lode al falò,
  fiducia pratica, autonomia, ruolo/mentorship, onore rituale; budget
  anti-inflazione/favoritismo (premi tangibili attesi erodono motivazione
  intrinseca).
- Sanzioni S0-S6: nota → richiamo privato → mediazione/riparazione →
  riconoscimento pubblico + perdita privilegio → lavoro comunitario →
  esclusione temporanea dai beni sociali → confinamento/esilio solo grave.
  Prove minime, secondo parere da S3, scadenza e via di rientro sempre,
  mai sottrarre cibo/letto/sicurezza, minori cappati a S2, nessuna punizione
  corporea. Conferenza riparativa visibile in gioco, frase di rientro.
- Leader: ragioni dicibili per deleghe, rotazione equa compiti sgraditi,
  credito condiviso, legittimità misurata (favoritismo/tirannia la abbassano),
  separazione ruoli se parte in causa. Gossip con provenienza/confidenza,
  nessuna sanzione da solo gossip; smentita viaggia sullo stesso canale.
- Anti-modelli espliciti: RimWorld (rissa casuale, accuse false senza
  conseguenze), Dwarf Fortress (tantrum spiral: serve freno di cascata).

### 4. Memoria e generalizzazione (topic 04)
- Strato semantico `Belief`: credenze distillate da ≥3 episodi indipendenti,
  confidence, eccezioni, cap TOLD 0,5 (le voci valgono meno del vissuto).
- Oblio: stability crescente a ogni recupero spaziato, interferenza leggera,
  pavimento gist; consolidamento nel sonno a budget (replay selettivo,
  distillazione, down-selection); niente sonno = decay accelerato visibile.
- Generalizzazione sicura: context key enum con backoff L0-L3 e shrinkage;
  estinzione come trace inibitorio separato con renewal; regole: pericolo
  generalizza largo, ricompensa stretto; mai attraverso dimensione/sicurezza/
  identità; pessimismo sotto incertezza; un esito ≠ regola.
- Osservato: Bandura + gap ZPD + tetto latente; overimitazione come
  trasmissione culturale; genio = astrazione più veloce solo nel dominio.

### 5. Performance, persistenza, test (topic 05)
- Misurato: recordOutcome ~0,15 µs, decide ~1,5 µs; learning ~0,012-0,017
  ms/tick a 30 NPC: CPU quasi gratis. Costi veri: decay O(caps), NBT verboso,
  spike serializzazione autosave.
- Budget: learning medio ≤0,10 ms/tick a 30 NPC (≤0,20 a 50), spike ≤1 ms,
  NBT target ≤16 KB memoria / ≤32 KB cervello, ≤4 update reward/think con
  aggregazione (mai buttare reward, mai budget wall-clock che scarta).
- Persistenza: tenere BrainCodec→NBT entità + SavedData bacheca; niente Data
  Attachments (sperimentali 1.21.1); encoding compatto v2, version letta,
  caps da config non da save, fixture migrazione.
- Determinismo: stream hash dedicato jitter/esplorazione, orologio tick long.
- Test: 12 invarianti L1 (segno, bound, caps, anti-farm, decay, round-trip,
  niente catch-up, replay deterministico), fuzz NBT, distant_proof esteso
  (persistenza learning, risorsa che si esaurisce, scala 10/30/50), debug
  `learn[...]` + `/npc debug learn`, A/B simulatore → headless ≥10 seed →
  verdetto visivo Alex.

## Parametri di partenza

| Parametro | Valore | Nota |
|---|---|---|
| alpha base | 0,15 (pavimento 0,035) | abitudine in 5-20 prove |
| decay valore | emivita 21 giorni vissuti | conteggi efficaci decadono uguale |
| bias max | ±6 punti utility | mai sopra fasce/veti |
| UCB curiosity | cap 3,5 punti | zero in emergenza/notte/rischio |
| reward | clamp [-1,1] da effetto verificato | tetti giornalieri per chiave |
| modeFactor | pratica 1,0 / mentore 0,8* / osservato 0,35 | *mentore accelera skill, non preferenza |
| caps | episodi 32, preferenze 64, incidenti 32/campo | invariati o quasi |
| budget learning | ≤0,10 ms/tick @30 NPC | spike ≤1 ms |

## Rischi principali

Reward hacking su proxy ripetibili; fossilizzazione anziani; superstizione
da rinforzo accidentale; paura generalizzata; herding collettivo (tutti
copiano la stessa preferenza); esplorazione pericolosa; spirale vitalità
bassa→lento→meno crediti; punizione che insegna evitamento/aggressione;
sanzioni percepite arbitrarie che distruggono legittimità leader. Mitigazioni
dettagliate in research_reward/01 §9, 02, 03 §8.

## Piano fasi con prove osservabili

- **P0 Correzioni**: bug segno, lettura preferenze in decisione (chiavi reali),
  skill per dominio, alpha pavimento + conteggi decadenti, osservabilità
  read/write. *Prova:* invarianti segno verdi; debug mostra preferenze che
  cambiano scelte; differenze individuali osservabili senza comportamenti strani.
- **P1 Reward vero**: effetto verificato + anti-farm vitalità (delta netto,
  inverso addebitato, saturazione). *Prova:* distant proof senza loop
  rompi-piazza/chest shuffle; crediti concentrati su lavoro utile.
- **P2 Esplorazione + sonno**: UCB mascherato, consolidateOnSleep collegato,
  drive intrinseci con sazietà. *Prova:* NPC provano alternative sicure nuove;
  chi dorme consolida, chi non dorme dimentica più in fretta, visibile in debug.
- **P3 Sociale**: norme/incidenti/standing, premi R1-R6, sanzioni S0-S4,
  conferenza riparativa, leader legittimità. *Prova:* scene leggibili (furto
  riparato, lode al falò, richiamo privato) senza crudeltà senza motivo.
- **P4 Semantico/cultura**: Belief distillate, gossip con provenienza,
  osservato bambini/geni collegato. *Prova:* credenza da 3 episodi citabile in
  dialogo; bambino imita mestiere osservato poi pratica.

## Decisioni per Alex

1. Esilio/confinamento (S6): v2 o solo città mature v3/v4?
2. Player nel sistema sociale: garante/testimone sì, giudice no — confermi?
3. Standing visibile in dialogo in forma qualitativa ("di lui ci fidiamo")?
4. Sfida al leader per legittimità bassa: da quando e con che soglia?
5. Drive intrinseci: gioco/socialità/esplorazione bastano o vuoi anche
   collezionismo/arte come drive veri?
6. Punizione mai corporea e mai su cibo/letto/sicurezza: confermi come
   invariante duro?

## Fonti

Dettaglio completo con URL in research_reward/01..05. Nuclei: Sutton & Barto
(bandit/eligibility), Ng-Harada-Russell 1999 (potential shaping), DeepMind
specification gaming, Maier & Seligman 2016 (helplessness), Deci et al. 1999
(overjustification), Ostrom (sanzioni graduate), Braithwaite (vergogna
reintegrativa), Henrich & Gil-White (prestigio vs dominanza), McClelland CLS
1995, Diekelmann & Born 2010 (sonno), Park et al. 2023 (reflection), Fabric
docs, spark. Giochi: Creatures, Black & White, The Sims/IAUS, RimWorld,
Dwarf Fortress, Crusader Kings 3, GT Sophy.
