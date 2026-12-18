> **Aggiornamento coordinatore:** versione confermata Minecraft 1.21.1 + Fabric; uovo = "Abitante", comando `/npc spawn`, scambio = click destro con smeraldo. Jar non ancora compilato in VM (limite Gradle sandbox): vedi README.

# NPC Minecraft — Guida semplice, test e installazione

> **Per Alex.** Questa guida serve a installare la mod, provarla in 5 minuti e capire se la prima versione (v1) funziona davvero.
>
> **Stato al momento in cui è stata scritta questa guida:** nella cartella del progetto non c'era ancora né il file `research_platform.md` né il file `.jar` della mod in `build/libs/`. Gli altri agenti stavano ancora lavorando in parallelo. Quindi qui sotto assumiamo **Minecraft Java 1.21.1** — **da confermare** quando la ricerca sulla piattaforma sarà pronta. Se la versione finale sarà diversa, cambiano solo i numeri da scegliere durante l'installazione di Fabric e di Fabric API: i passaggi restano gli stessi.
>
> Anche il **nome esatto dell'uovo di spawn e del comando** per far apparire l'NPC va confermato da chi implementa la mod. Qui sotto trovi dove cercarlo e cosa chiedere se non lo trovi.

---

## 1. Cosa deve fare la v1 (in parole semplici)

La v1 è riuscita se un NPC (un personaggio controllato dal computer, non da un giocatore):

1. **Appare nel mondo** quando lo fai spawnare (con l'uovo o con un comando).
2. **Ha una routine:** di giorno fa le sue attività, la sera rientra / si prepara, di notte dorme o sta al sicuro.
3. **Ti saluta** quando ti avvicini (messaggio in chat o sopra la testa, a seconda di come è stato implementato).
4. **Scambia oggetti** con te (apre una schermata di scambio / commercio).
5. **Costruisce o raccoglie** qualcosa in modo visibile (per esempio piazza blocchi o raccoglie risorse), senza distruggere le tue costruzioni.
6. **Si ricorda di sé dopo un riavvio:** chiudi il mondo, lo riapri, e l'NPC è ancora lì, nello stesso posto, con lo stesso nome/stato.
7. **Non fa crollare il gioco:** con 5, 10 e poi 20 NPC il gioco resta fluido e non crasha.

Se una di queste cose non succede, non è "colpa tua": è un bug da segnalare (vedi §7, cosa mandare a chi sviluppa).

---

## 2. Criteri di accettazione v1 — la checklist ufficiale

Usa questa tabella per dire "ok" o "non ok". Un criterio è superato solo se lo hai **visto succedere**, non se "sembra" che funzioni.

| # | Criterio | Come si prova | È ok se… | È NON ok se… |
|---|----------|---------------|----------|--------------|
| A1 | **Spawn** | In mondo Creative, usa l'uovo di spawn dell'NPC (o il comando indicato da chi ha fatto la mod) su un blocco libero | L'NPC appare entro 1–2 secondi, si vede bene, non cade nel vuoto, non è invisibile | Non appare niente, appare un errore in chat, o il gioco crasha |
| A2 | **Routine di giorno** | `/time set day`, osserva 1–2 minuti | L'NPC si muove / lavora / gira con uno scopo, non resta fermo a fissare il vuoto | Resta immobile per minuti, gira in tondo, sbatte contro un muro senza fermarsi |
| A3 | **Routine sera/notte** | `/time set night`, osserva 1–2 minuti | Cambia comportamento rispetto al giorno: rientra, cerca un letto/posto sicuro o dorme | Fa esattamente le stesse cose del giorno, o vaga di notte come se niente fosse |
| A4 | **Saluto** | Avvicinati all'NPC a piedi, fermati a 2–3 blocchi | Entro pochi secondi ti saluta (chat o testo visibile), una volta, non a raffica | Nessun saluto dopo 10 secondi vicino, oppure spam continuo di messaggi |
| A5 | **Scambio** | Clic destro sull'NPC (o il tasto indicato nella mod) | Si apre la schermata di scambio, puoi fare almeno uno scambio, gli oggetti cambiano davvero nel tuo inventario | Non si apre niente, si apre ma lo scambio non cambia gli oggetti, o il gioco si blocca |
| A6 | **Costruzione / raccolta** | Osserva l'NPC di giorno per 2–3 minuti vicino a materiali/blocchi adatti | Vedi un risultato concreto: blocchi piazzati o risorse raccolte, in modo ordinato | Non succede mai niente, oppure rompe blocchi a caso / distrugge cose tue |
| A7 | **Salvataggio dopo riavvio** | Nota nome e posizione dell'NPC → esci dal mondo (Salva ed esci) → riapri lo stesso mondo | L'NPC è ancora lì (o vicino), con stesso nome/stato, e riprende la routine | L'NPC è sparito, duplicato, tornato "nuovo" o in un posto assurdo |
| A8 | **Performance 5 NPC** | Spawna 5 NPC, gioca 2 minuti, premi F3 e guarda gli FPS | Gioco fluido, nessun lag evidente | Scatti continui, blocchi che si piazzano in ritardo |
| A9 | **Performance 10 NPC** | Come sopra con 10 NPC | Ancora fluido o solo leggermente più lento | Lag evidente, NPC che si muovono a scatti |
| A10 | **Performance 20 NPC** | Come sopra con 20 NPC | Giocabile, anche se non perfetto; nessun crash | Ingiocabile, freeze di secondi, crash |
| A11 | **Nessun crash** | Tutta la prova sopra, dall'avvio alla chiusura | Il gioco non si chiude mai da solo e non torna al launcher con un errore | Crash, chiusura improvvisa, mondo che non si riapre |
| A12 | **Mondo pulito** | Dopo la prova, guarda intorno | Nessun danno collaterale: niente buchi, niente oggetti spariti dal tuo inventario | Costruzioni danneggiate, oggetti persi/duplicati senza motivo |

**Regola pratica:** la v1 si può considerare pronta da mostrare se A1–A7 e A11 passano tutti, e A8–A9 sono fluidi. A10 (20 NPC) è il test "stress": se lì rallenta ma non crasha, si annota e si migliora dopo, non blocca la v1.

### Come misurare la performance senza essere tecnici

- Premi **F3** in gioco: in alto a sinistra vedi gli **FPS** (fotogrammi al secondo). Sopra 30 = fluido, 20–30 = accettabile, sotto 20 = lag.
- Confronta: FPS **senza NPC** → con **5** → con **10** → con **20**, sempre nello stesso posto. Annota i tre numeri.
- Segnali di lag da server (anche in single player): blocchi che ricompaiono dopo averli rotti, NPC che "teletrasportano" a scatti, chat/comandi in ritardo.

---

## 3. Rischi principali (cosa può andare storto e perché)

| Rischio | In parole semplici | Come lo riconosci | Come ci si protegge |
|---------|-------------------|-------------------|---------------------|
| **Performance / tick** | Ogni NPC "pensa" a ogni istante di gioco (20 volte al secondo). Tanti NPC = tanto lavoro per il PC | FPS che crollano, lag con molti NPC | Limite consigliato di NPC per zona; decisioni non a ogni tick ma a intervalli; test A8–A10 |
| **Pathfinding** (trovare la strada) | Calcolare il percorso è la parte più costosa; NPC incastrati riprovano all'infinito | NPC fermi contro muri, che vibrano, o lag quando sono chiusi in spazi stretti | Timeout sui percorsi, niente ricalcoli continui, test in spazi chiusi e con porte/scale |
| **Griefing da costruzione** | Se l'NPC costruisce/raccoglie male, può rovinare le costruzioni del giocatore | Blocchi rotti/piazzati dove non deve, buchi, oggetti spariti | Regole chiare: l'NPC tocca solo la sua area/materiali; mai blocchi piazzati dal giocatore; backup del mondo prima delle prove |
| **Compatibilità versioni** | Mod, Fabric Loader e Fabric API devono essere **tutti per la stessa versione** di Minecraft (qui assumiamo 1.21.1, da confermare) | Crash all'avvio, errore "mod requires…" nel launcher | Seguire §5 alla lettera; non mescolare versioni; annotare le tre versioni usate |
| **Multiplayer / server** | In single player funziona tutto "in casa"; su un server la mod deve esserci **sia sul server sia sul PC di ogni giocatore**, e il server deve reggere il carico | Amici che non riescono a entrare, NPC invisibili o desincronizzati | Per la v1: provare prima in single player. Server solo dopo, con la stessa identica mod per tutti |
| **Aggiornamenti Minecraft** | Ogni nuova versione di Minecraft può rompere le mod: vanno aggiornate e riprovate | Dopo un aggiornamento, il gioco crasha o la mod non parte | Restare sulla versione scelta (1.21.1 da confermare) finché la mod non viene aggiornata; non aggiornare "per sbaglio" dal launcher |
| **Salvataggio corrotto** | Se il gioco crasha mentre salva, il mondo può danneggiarsi | Mondo che non si apre più | Usare un **mondo di prova** separato per i test; backup prima di prove importanti |
| **Altre mod insieme** | Altre mod possono entrare in conflitto | Crash solo quando ci sono anche altre mod | Prima prova **solo** con Fabric API + questa mod; aggiungere le altre una alla volta |

---

## 4. Cosa ti serve prima di iniziare

- Un PC (Windows, Mac o Linux) con **Minecraft Java Edition** comprato e il **launcher ufficiale** installato.
  - ⚠️ La mod funziona solo su **Java Edition** (PC), non su Bedrock (console, telefono, Windows Store "Minecraft" senza "Java").
- **Java 21** installato (vedi §5.1). Nota: il launcher ufficiale include già un Java suo per far girare il gioco, ma per installare Fabric Loader serve Java sul PC. Se l'installer di Fabric si apre senza errori, sei già a posto.
- Connessione internet per scaricare Fabric Loader e Fabric API.
- Il file **`.jar` della mod** (te lo passa chi la sviluppa; al momento di questa guida non era ancora pronto — vedi nota in alto).
- 15 minuti tranquilli la prima volta. La seconda volta ci vogliono 2 minuti.

---

## 5. Installazione passo-passo

> Versione assunta: **Minecraft 1.21.1** — **da confermare**. Se ti viene comunicata una versione diversa, usa quel numero ovunque qui sotto compare "1.21.1".

### 5.1 Java 21

1. Vai su **adoptium.net** (Temurin, gratuito e sicuro) e scarica **Java 21 (LTS)** per il tuo sistema: Windows → installer `.msi`, Mac → `.pkg`, Linux → pacchetto della tua distribuzione.
2. Installalo con le opzioni predefinite (Avanti, Avanti, Fine).
3. Verifica facoltativa: apri il Terminale / Prompt dei comandi e scrivi `java -version`. Deve rispondere qualcosa con **21** (es. `openjdk version "21.0.x"`).

### 5.2 Avvia Minecraft una volta "pulito"

1. Apri il **launcher ufficiale**, accedi col tuo account Microsoft.
2. Scegli la versione **1.21.1** (Installazioni → Nuova installazione → Versione 1.21.1, oppure selezionala dal menu a tendina accanto a GIOCA).
3. Premi **GIOCA**, aspetta il menu principale, poi chiudi il gioco. Questo crea le cartelle che servono a Fabric.

### 5.3 Installa Fabric Loader

1. Vai su **fabricmc.net** → **Download** → scarica l'**installer** (file `.jar`, es. `fabric-installer-....jar`).
2. Aprilo con doppio clic. Se Windows chiede con cosa aprirlo, scegli **Java** (Java(TM) Platform SE binary). Se non si apre, di solito manca Java 21: torna al §5.1.
3. Nella finestra dell'installer:
   - Scheda **Client** (non Server).
   - **Minecraft Version: 1.21.1**
   - **Loader Version:** lascia quella consigliata (la più recente stabile).
   - **Install location:** lascia quella predefinita (la cartella `.minecraft`).
   - Spunta **Create profile** se presente.
4. Premi **Install**. Deve comparire un messaggio di successo ("Successfully installed…").
5. Chiudi l'installer.

### 5.4 Scarica Fabric API

1. Vai su **modrinth.com/mod/fabric-api** (oppure CurseForge, pagina "Fabric API").
2. Scarica la versione per **Minecraft 1.21.1** e **Fabric**. Otterrai un file tipo `fabric-api-0.x.x+1.21.1.jar`.
3. **Non aprirlo e non scompattarlo.** Va messo così com'è nella cartella `mods` (passo successivo).

### 5.5 Trova la cartella `.minecraft/mods` e metti i file

Percorso della cartella del gioco:

| Sistema | Cartella `.minecraft` |
|---------|------------------------|
| **Windows** | Premi `Win + R`, scrivi `%appdata%\.minecraft` e premi Invio |
| **Mac** | Finder → Vai → Vai alla cartella… → scrivi `~/Library/Application Support/minecraft` |
| **Linux** | `~/.minecraft` nella tua cartella home (mostra i file nascosti con `Ctrl + H` se non la vedi) |

Dentro `.minecraft`:

1. Se non c'è una cartella chiamata **`mods`**, creala tu (tasto destro → Nuova cartella → `mods`, tutto minuscolo).
2. Copia dentro `mods` **due file**:
   - `fabric-api-....jar` (scaricato al §5.4)
   - il **`.jar` della mod NPC** (quello che ti passa chi la sviluppa)
3. Controlla che nella cartella non ci siano vecchie versioni della stessa mod: **una sola copia per mod**, altrimenti il gioco crasha.
4. I file devono finire con **`.jar`**. Se vedi `.zip`, o un nome tipo `mod.jar.zip`, qualcosa è andato storto nello scaricamento: riscarica.

### 5.6 Avvia con il profilo Fabric

1. Apri il launcher ufficiale.
2. In basso, accanto al pulsante GIOCA, scegli il profilo **fabric-loader-1.21.1** (creato dall'installer). Se non lo vedi: Installazioni → cerca il profilo Fabric e premi GIOCA da lì.
3. Premi **GIOCA**. Al primo avvio può metterci un po' di più.
4. Nel menu principale, in basso a sinistra, dovrebbe comparire una scritta tipo **"Minecraft 1.21.1 / Fabric"** (o simile): significa che Fabric è attivo.
5. Controllo extra: menu **Mod** (se presente) → devono comparire **Fabric API** e la **mod NPC**.

Se il gioco crasha subito all'avvio, vai al §7 prima di riprovare a caso.

---

## 6. Prova in 5 minuti (la prima volta)

### 6.1 Crea un mondo di prova

1. **Giocatore singolo → Crea nuovo mondo**.
2. Nome: `Prova NPC` (mondo separato: così se qualcosa va storto non rovini i tuoi mondi veri).
3. Modalità: **Creativa** (Creative). Difficoltà: **Pacifica** per la prima prova (niente mostri che disturbano).
4. **Consenti trucchi / Allow Cheats: ON** — serve per i comandi qui sotto.
5. Crea il mondo e aspetta di entrare.

### 6.2 Fai apparire l'NPC

Due modi possibili (dipende da come è stata implementata la mod — **da confermare** con chi la sviluppa):

- **Uovo di spawn:** premi `E` (inventario Creative), cerca con la lente il nome dell'NPC (es. "NPC") e prendi il suo uovo. Poi clic destro su un blocco libero per farlo apparire.
- **Comando:** premi `T` (chat) e scrivi il comando indicato da chi ha fatto la mod, poi Invio.

Se non trovi né uovo né comando funzionante, fermati e chiedi: è un'informazione che deve darti chi ha implementato la mod, non qualcosa da indovinare.

### 6.3 Checklist dei 5 minuti — cosa osservare

Segui in ordine e segna ✓ / ✗ (corrisponde ai criteri del §2):

- [ ] **Minuto 0 — Spawn (A1):** l'NPC appare, si vede bene, sta in piedi sul terreno.
- [ ] **Minuto 1 — Saluto (A4):** avvicinati a 2–3 blocchi, aspetta qualche secondo. Ti saluta? Una volta sola?
- [ ] **Minuto 2 — Giorno (A2 + A6):** scrivi in chat `/time set day`. Osserva: si muove con uno scopo? Costruisce o raccoglie qualcosa di visibile?
- [ ] **Minuto 3 — Scambio (A5):** clic destro sull'NPC. Si apre lo scambio? Fai uno scambio vero e controlla l'inventario con `E`.
- [ ] **Minuto 4 — Notte (A3):** scrivi `/time set night`. Cambia comportamento? Rientra / dorme / cerca riparo?
- [ ] **Minuto 5 — Riavvio (A7 + A11):** nota nome e posto dell'NPC → `Esc` → **Salva ed esci** → riapri lo stesso mondo. L'NPC è ancora lì, uguale? Nessun crash in tutta la prova?

Se hai tempo, aggiungi il test performance (A8–A10): spawna in tutto 5, poi 10, poi 20 NPC e annota gli FPS con **F3** a ogni passo.

### 6.4 Comandi utili

Si scrivono in chat (tasto `T`), con lo slash `/`. Servono i trucchi attivi nel mondo (§6.1).

| Comando | A cosa serve |
|---------|--------------|
| `/time set day` | Porta il tempo a mattina — per vedere la routine di giorno |
| `/time set noon` | Mezzogiorno |
| `/time set night` | Notte — per vedere se dorme / rientra |
| `/time set midnight` | Mezzanotte piena |
| `/gamemode creative` | Torna in Creativa se sei finito in Sopravvivenza |
| `/gamemode survival` | Prova in Sopravvivenza (secondo giro di test) |
| `/difficulty peaceful` | Niente mostri ostili |
| `/tp @s ~ ~10 ~` | Ti teletrasporta 10 blocchi più in alto (utile se sei incastrato) |
| `/kill @e[type=!minecraft:player]` | ⚠️ Elimina **tutte** le entità tranne te, NPC compresi. Solo in mondo di prova, se la situazione è fuori controllo |

Premi `F3` per vedere FPS e coordinate; ripremi `F3` per nascondere la schermata.

---

## 7. Se crasha (o qualcosa non va)

Non reinstallare tutto a caso. Fai così, in ordine:

1. **Leggi il messaggio.** Se il launcher mostra un errore, fai uno screenshot: spesso dice già quale mod o versione è il problema.
2. **Controlla le tre versioni.** Minecraft, Fabric Loader e Fabric API devono essere tutti per la **stessa versione** (1.21.1 da confermare). È la causa n.1 dei crash all'avvio.
3. **Controlla la cartella `mods`:** solo Fabric API + mod NPC per la prima prova, una copia sola di ciascuna, file `.jar` veri (non `.zip` rinominati).
4. **Controlla il profilo:** hai avviato con il profilo **fabric-loader**, non con quello vanilla?
5. **Trova il log.** Il file che racconta cosa è successo si chiama **`latest.log`** e sta in:
   - Windows: `%appdata%\.minecraft\logs\latest.log`
   - Mac: `~/Library/Application Support/minecraft/logs/latest.log`
   - Linux: `~/.minecraft/logs/latest.log`
   - Se c'è anche una cartella `crash-reports` con un file recente, quello è ancora più utile.
6. **Manda a chi sviluppa:** screenshot dell'errore + `latest.log` (o il crash report) + tre informazioni: versione di Minecraft, cosa stavi facendo quando è successo, quanti NPC c'erano. Con queste tre cose il problema si trova in fretta; senza, si va a tentativi.
7. **Il mondo non si apre più?** Non cancellarlo. Fai una copia della cartella del mondo (`.minecraft/saves/Prova NPC`) e chiedi prima di toccare altro. Per questo le prove si fanno su un mondo separato.

---

## 8. Verifica del file `.jar` (per chi consegna / controlla la build)

**Stato osservato al momento di questa guida:** la cartella `~/workspace/minecraft_npc_mod/` era vuota — **nessun `.jar` in `build/libs/`** e nessun `research_platform.md`. La verifica sotto va quindi eseguita appena la build esiste.

Quando il `.jar` ci sarà, prima di passarlo ad Alex controllare:

- [ ] Il file esiste in `build/libs/` e pesa più di pochi KB (un jar quasi vuoto = build sbagliata).
- [ ] È il jar **della mod**, non quello `-sources` o `-dev` (se ce ne sono più d'uno, si consegna quello senza suffissi).
- [ ] Dentro c'è **`fabric.mod.json`** con: id della mod, nome, versione, e dipendenze coerenti (versione di Minecraft attesa, Fabric API richiesta).
- [ ] La versione di Minecraft dichiarata nel jar coincide con quella comunicata ad Alex (1.21.1 da confermare).

Comandi di verifica (terminale, dalla cartella del progetto):

```bash
ls -lh build/libs/
unzip -l build/libs/<nome-della-mod>.jar | head -n 50
unzip -p build/libs/<nome-della-mod>.jar fabric.mod.json
```

In alternativa, lo script già pronto **`verifica_jar.sh`** nella stessa cartella di questa guida fa tutti e tre i controlli e stampa un esito leggibile:

```bash
bash verifica_jar.sh
# oppure, indicando il jar a mano:
bash verifica_jar.sh build/libs/<nome-della-mod>.jar
```

---

## 9. Da confermare (quando gli altri agenti consegnano)

- [ ] Versione esatta di Minecraft (qui assunta **1.21.1**) — da `research_platform.md`.
- [ ] Nome esatto dell'**uovo di spawn** e/o del **comando** per far apparire l'NPC.
- [ ] Come si apre lo **scambio** (clic destro? tasto?) e come si presenta il **saluto** (chat? testo sopra la testa?).
- [ ] Nome esatto del file **`.jar`** da mettere in `mods`.
- [ ] Limite consigliato di NPC per mondo/zona in base ai test A8–A10.

Appena queste cinque cose sono note, questa guida si aggiorna in 2 minuti e diventa definitiva.
