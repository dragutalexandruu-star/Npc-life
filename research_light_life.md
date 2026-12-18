# NPC Life — vita vera, leggera, senza catch-up come meccanica principale

Ricerca per **Minecraft Java 1.21.1 + Fabric** (mappings Mojang, come da `README.md`).
Nuova direzione di Alex:

- niente catch-up del tempo passato come meccanica principale (niente case/arrivi
  istantanei al ritorno);
- **accampamenti scoperti esplorando**;
- **vita vera e graduale quando i chunk sono caricati** (lavoro, costruzione e
  routine accadono tick dopo tick, visibili);
- soluzioni **gratuite e leggere** per farli vivere anche a distanza, senza
  pesare sul PC.

> **Verità tecnica da cui partire:** non esiste una simulazione vera "gratis" a
> distanza. O le entità tickano davvero (chunk *entity-ticking*: CPU vera, come
> se un player fosse lì), o sono congelate come i villager vanilla lontani, o si
> finge con un catch-up. La scelta leggera e onesta è: **congelati di default
> quando lontani, vivi davvero quando il player è in zona, e un solo campo
> tenuto vivo a distanza solo se il player lo attiva consapevolmente (opt-in),
> con tetti duri.** Tutto il resto del documento serve a rendere questa scelta
> concreta e poco costosa.

---

## 1. Chunk loading / forceload mirato

### 1.1 Come funziona vanilla (ticket e livelli)

Il caricamento dei chunk è guidato da **ticket**: ogni ticket ha tipo, livello
e durata. Il livello decide cosa può succedere nel chunk:

| Livello | Tipo | Cosa succede |
|---|---|---|
| ≤ 31 | **Entity ticking** | Tutto: entità e AI tickano, block entity, redstone |
| 32 | Block ticking ("lazy") | Blocchi/redstone sì, **entità non processate** (congelate ma accessibili) |
| 33 | Border | Niente tick, blocchi/entità solo accessibili |
| ≥ 34 | Inaccessible | Solo worldgen |

Il ticket **forced** creato da `/forceload` è a livello **31**, senza scadenza,
**persistito nel mondo** (sopravvive a riavvii) e tiene attiva la dimensione
(azzera l'idle timeout che altrimenti ferma entity/block-entity ticking dopo
300 tick senza player). I livelli si **propagano ai vicini**: un singolo chunk
a 31 rende i vicini 32 e quelli oltre 33.

Conseguenza pratica per un accampamento: **forceloadare 1 solo chunk non basta**
se gli NPC camminano fuori da quel chunk (16×16 blocchi): nel chunk vicino a
livello 32 si congelano a mezz'aria. Un campo con raggio di lavoro ~24–32
blocchi richiede in pratica **3×3 chunk entity-ticking** (9 chunk), oppure
NPC confinati nel chunk centrale (brutto e innaturale).

Altre note di costo/comportamento:

- `/forceload` accetta coordinate **blocco**, max **256 chunk per comando**,
  richiede OP livello 2; `query` elenca i chunk forzati della dimensione.
- Un chunk forzato è simulato **20 volte al secondo, sempre**, anche se nessuno
  lo guarda: è una tassa permanente sul budget di tick (50 ms/tick per 20 TPS).
  Stime indicative da guide server: ~0,05–0,1 ms/tick per un chunk tranquillo,
  1–2 ms per chunk densi (farm, tanta redstone/hopper). Per NPC Life il costo
  dominante non è il chunk vuoto ma **AI + pathfinding degli NPC** (vedi §4).
- In **1.21.1** non dare per scontati i *random tick* lontani dal player
  (crescita colture ecc. nei chunk forzati è cambiata in versioni successive):
  entità, block entity, hopper e redstone tickano; la crescita delle piante
  dell'accampamento va verificata in gioco e non promessa.
- Lo spawn naturale di mob richiede comunque un player entro il raggio di
  spawn: un campo forzato lontano **non** si riempie di mostri come se ci fosse
  un player, ma gli NPC possono comunque incontrare pericoli già presenti.
  Servono comunque difese minime (luce, rientro notturno) già previste.
- I chunk forzati restano forzati **anche se la mod viene rimossa** (sono dati
  vanilla del mondo): va documentato per l'utente (`/forceload query` /
  `/forceload remove ...`).

Fonti: Minecraft Wiki "Chunk" (ticket, livelli, forced) e guide forceload
(elenco in §6).

### 1.2 API disponibili in Fabric 1.21.1

- **Fabric API non offre un modulo pubblico di chunk-loading** tipo
  `ChunkLoading`: offre eventi di ciclo di vita dei chunk (§2), non un modo
  ufficiale per tenere chunk caricati. Chi tiene chunk caricati usa le API
  vanilla interne.
- Vanilla, mappings **Mojang** (quelli del progetto):
  - `ServerLevel.setChunkForced(int chunkX, int chunkZ, boolean forced)` →
    `boolean`; è **lo stesso meccanismo di `/forceload`** (stessa lista
    persistita, visibile con `/forceload query`).
  - `ServerLevel.getForceLoadedChunks()` → insieme dei chunk forzati.
  - Sotto: `ServerLevel.getChunkSource()` (`ServerChunkCache`; in Yarn:
    `ServerWorld.getChunkManager()` → `ServerChunkManager`) e
    `ChunkSource.updateChunkForced(ChunkPos, boolean)` (Yarn:
    `ChunkManager.setChunkForced(ChunkPos, boolean)`).
- Alternativa "pulita ma fragile": registrare un **TicketType custom** e
  aggiungere ticket propri via `ServerChunkCache` (add/remove ticket con
  raggio). Vantaggi: isolamento (non si tocca la lista `/forceload` del
  player, niente residui se la mod sparisce, possibile scadenza). Svantaggi:
  API interna non pensata per le mod, firme diverse tra versioni/mappings,
  ticket da riapplicare a ogni avvio server, rischio leak se un NPC/campo
  cambia chunk e il vecchio ticket non viene rimosso (problema reale
  documentato da altre mod passate da `setChunkForced` a ticket custom).
  **Per la v1 non vale la complessità.**

### 1.3 Rischi di `setChunkForced` e come contenerli

1. **Conflitti con il player/altre mod:** la lista forzata è condivisa. Se
   rimuoviamo un chunk che il player aveva forzato a mano, gli rompiamo la
   farm; se un'altra mod rimuove "tutto ciò che non ha forzato lei", rompe noi
   (caso reale documentato in issue di mod chunk-loader).
   → Tenere un **registro proprio** (SavedData del mondo): quali chunk abbiamo
   forzato noi, per quale campo, e se erano **già** forzati prima (in quel
   caso non rimuoverli mai noi). Mai `remove all`, mai pulizie globali.
2. **Accumulo silenzioso:** ogni campo scoperto che si auto-forza = crescita
   illimitata del costo. → Tetto duro globale (sotto).
3. **Residui:** config disattivata o campo distrutto devono rilasciare i chunk
   al prossimo avvio; documentare la rimozione manuale.
4. **Dimensione attiva:** con chunk forzati, la dimensione non va mai in idle:
   su server dedicato il mondo ticka anche senza player online (CPU/batteria).
   → Opzione "solo con almeno un player online": al logout dell'ultimo player
   si rilasciano i ticket; al login si riapplicano. In singleplayer il mondo è
   comunque fermo a gioco chiuso/in pausa: **a PC spento o mondo chiuso gli
   NPC non vivono, e va detto chiaramente** (senza catch-up non c'è alternativa
   gratuita: servirebbe un server sempre acceso).

### 1.4 Raccomandazione forceload per la v1

- **Default: nessun forceload.** I campi vivono quando il player è entro la
  simulation distance (come i villaggi vanilla). Costo zero a distanza.
- **Opt-in config `keepOneCampAlive` (default `false`):** tiene vivo **1 solo
  campo** — l'ultimo visitato/scoperta più recente, o quello scelto — con
  **massimo 3×3 chunk** forzati centrati sul campo. Tetti consigliati:
  `maxForcedCamps = 1`, `maxForcedChunksTotal = 9`, solo Overworld in v1.
- **Mai** forceloadare campi non ancora scoperti (spreco + spoiler).
- **Non** consigliare di alzare la simulation distance globale per tenere vivi
  i campi: carica/simulata tutto intorno al player, molto più costoso di 9
  chunk mirati.
- Evoluzione possibile (v2, da misurare): **rotazione a tempo** — un campo alla
  volta per ~10 minuti a turno tra quelli scoperti. Da non fare in v1: ogni
  cambio carica/scarica chunk (I/O, salvataggi) e un campo "a singhiozzo" che
  si congela a metà lavoro è peggio di uno solo sempre vivo. Niente "pulse
  loading" frequente (carica 30 s ogni tot minuti): thrashing di I/O e
  pathfinding sprecato a ogni riavvio.

---

## 2. Come nascono gli accampamenti: struttura in esplorazione vs spawn su tick

### 2.1 Eventi chunk di Fabric API: utili, ma non per spawnare

`ServerChunkEvents` (Fabric API) offre:

- `CHUNK_LOAD` — chunk caricato nel `ServerLevel` (già presente nel mondo);
  **non** scatta per chunk che diventano accessibili senza essere stati scaricati.
- `CHUNK_UNLOAD` — chunk in scaricamento (ancora presente); può arrivare molto
  dopo che il chunk è diventato inaccessibile.
- `CHUNK_GENERATE` — chunk appena generato e caricato.
- `FULL_CHUNK_STATUS_CHANGE` — il comportamento di ticking del chunk sta per
  allinearsi al nuovo stato (entity-ticking/block-ticking/border).

Usi corretti per NPC Life: sapere **quando un campo diventa attivo/inattivo**
(status change), aggiornare il registro campi, rilasciare/riapplicare ticket.
Usi da evitare: **spawnare o scansionare a ogni `CHUNK_LOAD`** — scatta per
centinaia di chunk durante l'esplorazione, il chunk può non essere
entity-ticking né avere i vicini pronti, e senza registro persistente si
duplicano i campi a ogni ricaricamento. Se si usa `CHUNK_GENERATE` per
"scoprire" qualcosa, serve comunque una decisione deterministica (hash di
seed+posizione chunk) + registro, mai scansioni di blocchi per chunk.

### 2.2 Struttura data-driven (worldgen) — la via "scoperta esplorando"

Il sistema vanilla delle strutture (quello di villaggi/avamposti) è
data-driven e gratuito a runtime:

- `data/<namespace>/worldgen/structure/<campo>.json` — tipo `minecraft:jigsaw`,
  biomi ammessi, step `surface_structures`, template pool di partenza,
  adattamento al terreno.
- `data/<namespace>/worldgen/structure_set/<campi>.json` — placement
  `random_spread` con `spacing` (distanza media in chunk tra tentativi),
  `separation` (distanza minima, **deve essere < spacing**) e `salt` unico.
- `data/<namespace>/worldgen/template_pool/...` + template `.nbt` salvati con
  structure block (in 1.21 la cartella è `structure/`, singolare).
- Test in gioco con `/place structure <id>` e `/locate`.

Pro: il campo **esiste già quando il player lo scopre** (niente pop-in),
distribuzione regolare e rara a piacere, costo di tick zero finché non è
caricato, si integra con biomi/terreno, entità nel template (come i villager
nelle case dei villaggi) o marker da cui far partire gli NPC.
Contro: genera **solo in chunk mai generati** (mondi già esplorati: i campi
appaiono solo nelle zone nuove — va detto all'utente); richiede asset `.nbt`
costruiti bene (tende/falò/letti/cassa) e taratura di spacing/biomi; la
struttura è solo il **punto di partenza**: la crescita resta lavoro vero degli
NPC quando i chunk tickano.

Taratura di partenza suggerita: `spacing 32`, `separation 16` (tentativo in
media ogni ~512 blocchi, mai due campi a meno di ~256) — più raro di un
villaggio vanilla ma trovabile esplorando; da aggiustare dopo playtest.
Per la v1 basta **un template singolo piccolo** (accampamento base), non un
jigsaw complesso multi-pezzo: meno asset, meno rotture sul terreno.

### 2.3 Spawn su tick server vicino al player — la via semplice ma sporca

Pattern: `ServerTickEvents.END_SERVER_TICK`, controllo ogni N tick sfalsato
per player, tentativo raro di fondare un campo a 80–160 blocchi dal player
(surface, bioma ok, lontano da altri campi nel registro, non in vista).

Pro: funziona anche in chunk già esplorati, controllo totale su popolazione e
momento, riusa il codice di spawn esistente, nessuna pipeline worldgen.
Contro: rischio **pop-in** se il punto è visibile; i campi tendono a nascere
intorno a base/rotte del player invece che "nel mondo"; ogni tentativo costa
controlli (heightmap, bioma, piattezza) e va limitato (1 tentativo ogni
200–600 tick per player, max 1–3 posizioni provate, cooldown lungo dopo un
successo); serve comunque il registro anti-duplicati e la distanza minima tra
campi (≥ 384–512 blocchi) o il mondo si riempie.

### 2.4 Raccomandazione nascita campi

- **Meccanica principale v1: struttura data-driven** (§2.2), un template di
  accampamento con 2–4 NPC (entità nel template con casa da fissare al primo
  tick se non impostata, oppure spawn controllato alla prima attivazione del
  campo registrata via status change — mai a ogni chunk load).
- **Fallback opzionale, default spento o rarissimo:** fondazione su tick
  (§2.3) solo per mondi già esplorati, con gli stessi tetti (distanza minima,
  cap campi per mondo). Non attivare entrambe a piena frequenza: due sorgenti
  di campi = popolazione fuori controllo.
- Registro campi in **SavedData**: id, centro (chunk), scoperto sì/no,
  popolazione, chunk forzati da noi, ultimo stato attivo. È la base per
  forceload mirato, LOD e anti-duplicati.
- "Scoperto" = player entro ~48 blocchi o primo saluto: solo da lì il campo è
  eleggibile per l'opt-in di §1.4.

---

## 3. Mod esistenti gratuite pertinenti (idee/compatibilità, niente codice copiato)

Tutte gratuite; da **non** aggiungere come dipendenze della v1. Servono come
riferimento di design e per sapere cosa succede se l'utente le installa insieme
a NPC Life.

| Mod | 1.21.1 Fabric | Idea da prendere | Compatibilità / rischi con NPC Life |
|---|---|---|---|
| **Chunk Loaders** (SuperMartijn642) | Sì, con Fabric API + lib dell'autore | Tier con tetti chiari (1 chunk, 3×3, 5×5, 7×7), scelta visuale su mappa: il tetto esplicito è il messaggio giusto | Se l'utente la installa può tenere vivo un campo da sé: ottima valvola di sfogo senza che NPC Life forzi nulla. Licenza ARR: usarla come mod separata, non incorporarla |
| **Load My Chunks** | Sì (Fabric 1.21.1) | Quota per player (default 63 chunk) e costo opzionale per chunk: modello "budget" da imitare in config | Sperimentale; stessa nota: alternativa lato utente, non dipendenza |
| **MCA Reborn** (Minecraft Comes Alive) | Sì, Fabric 1.21.1, richiede Fabric API | Nomi, personalità, umore, relazioni, guardie: riferimento per la parte sociale | **Pesante e sovrapposta**: sostituisce i villager vanilla con NPC propri. Coesistenza possibile (entità diverse) ma doppia popolazione e possibile confusione; non dipenderne, testare solo che non crashi insieme |
| **Villager Names** (Serilum) | Sì, 1.21–1.21.1, richiede Collective + Fabric API | Pool nomi enorme (5000+) e lista custom dell'utente: idea per nomi italiani configurabili | Può rinominare entità "villager-like" moddate (ha config per tipi extra/da ignorare): verificare che non rinomini gli NPC di NPC Life scavalcando nome/mestiere |
| **Guard Villagers** (port Fabric) | Sì, 1.21.1, richiede Fabric API | Ruolo guardia: spawn nei villaggi in gruppi, conversione da villager, chierico che cura, fabbro che ripara golem | Agisce sui villaggi vanilla, non sui nostri campi: coesiste. Lezione performance: la patrol AI delle guardie è stata resa opt-in per lag in altre versioni — le pattuglie costano, tenerle corte/rare |
| **Lithium** | Sì, 1.21.1, LGPL, niente Fabric API | Ottimizza logica vanilla (AI mob, POI, block tick) senza cambiare gameplay | Da **consigliare** all'utente come compagna gratuita (client+server/singleplayer), non da bundlare |

Fonti URL in §6.

---

## 4. LOD comportamentale e tick ridotti

Principio: il costo vero è **pensiero + percezione + pathfinding**, non il
singolo tick di fisica. Gli NPC in chunk entity-ticking tickano comunque ogni
tick a livello vanilla (movimento, collisioni): il LOD riduce quanto spesso
**decidono, guardano e ricalcolano percorsi**. È lo stesso principio degli
*entity-activation-range* dei server Paper/Spigot (AI piena vicino, ridotta
lontano; villager tra le entità più pesanti, soprattutto per le ricerche POI)
e delle mod di ottimizzazione con AI a frequenza dipendente dalla distanza.

### 4.1 Livelli consigliati (distanza dal player più vicino)

| Livello | Quando | Pensiero FSM | Percezione | Lavoro |
|---|---|---|---|---|
| **Vicino** | ≤ 48 blocchi | ogni 10 tick, sfalsato per id | pericoli 10 tick, player 20 | Pieno: saluti, socialità, costruzione blocco-blocco visibile |
| **Medio** | 48–96 (ancora in simulation distance) | ogni 40 tick | pericoli 20–40 tick, niente saluti/chat | Lavoro vero ma senza fronzoli sociali; path ricalcolato di rado |
| **Background** | > 96 o campo forzato senza player vicino | ogni 100–200 tick (5–10 s), sfalsato | solo pericolo immediato, scansioni minime | Un compito alla volta dentro il campo; costruttore posa comunque **un blocco per volta a tempo** (graduale e vero, solo più lento); niente esploratore lontano |
| **Congelato** | chunk non entity-ticking | — | — | Zero costo. Al risveglio: solo coerenza minima (se è notte va a dormire, bisogni non puniti per il tempo congelato), **niente** case/arrivi istantanei |

Note:

- La distanza si calcola **una volta ogni 20 tick** per NPC (quadrato della
  distanza dal player più vicino, cache), non a ogni tick e mai con scansioni
  globali di entità.
- **Esploratore:** in background/forzato deve restare dentro l'area che ticka
  (raggio campo), altrimenti esce dai chunk entity-ticking e si congela a
  metà strada — il classico NPC "perso sul bordo". Le uscite lunghe solo con
  player in zona.
- **Pathfinding:** destinazioni ≤ 32 blocchi dal campo in background (≤ 48
  vicino), ricalcolo max ogni 20 tick vicino / molto più raro lontano,
  **backoff** dopo fallimenti (attesa crescente prima di riprovare, poi cambio
  obiettivo). Tetto globale: max N nuove ricerche percorso per tick in tutto
  il server, coda per gli altri.
- **Scansioni blocchi** (alberi, posti liberi): solo su richiesta dello stato
  di lavoro, a fette con tetto di posizioni controllate per pensiero,
  risultati in memoria e riusati. Mai scansioni di chunk interi, mai ricerche
  POI stile villager (tra le operazioni più costose dei villager vanilla):
  casa/letto/cassa sono **ricordati**, non ricercati.
- **Budget globale:** tetto NPC attivi consigliato già in design (8/campo,
  ~32 caricati); pensiero sempre sfalsato (`id % intervallo`), mai tutti nello
  stesso tick; niente stringhe/chat costruite per tick.
- **Misurare, non indovinare:** prima/dopo con profiler (spark) e tempo medio
  per tick; obiettivo già in design: +≤10% con 32 NPC attivi. Lithium
  consigliata all'utente riduce il costo vanilla sottostante.

---

## 5. Raccomandazioni concrete v1 leggera (sintesi operativa)

1. **Nascita:** accampamento come struttura data-driven singola
   (`spacing 32 / separation 16`, biomi temperati), 2–4 NPC iniziali, registro
   campi in SavedData. Fallback tick-spawn solo opt-in/raro per mondi già
   esplorati.
2. **Vita:** reale e graduale solo a chunk entity-ticking; routine, lavoro e
   costruzione blocco-blocco come da `design_ai.md`, con LOD §4.1.
   **Rimuovere/disattivare il catch-up** come meccanica: al risveglio solo
   coerenza (orario/bisogni), nessuna crescita istantanea. Se Alex vuole un
   minimo segno del tempo passato, che sia cosmetico e dichiarato, non case.
3. **Distanza:** default nessun forceload; opt-in `keepOneCampAlive` = 1 campo
   scoperto, max 3×3 chunk via `ServerLevel.setChunkForced`, registro dei
   chunk forzati da noi (mai rimuovere quelli altrui), opzione "solo con
   player online", rilascio pulito a config spenta/campo rimosso.
4. **Config con tetti espliciti** (valori di partenza):
   `maxNpcsPerCamp=8`, `maxForcedCamps=1`, `maxForcedChunksTotal=9`,
   `keepOneCampAlive=false`, `forcedOnlyWhilePlayerOnline=true`,
   `thinkIntervalNear=10`, `thinkIntervalMid=40`,
   `thinkIntervalBackground=100`, `explorerMaxRadiusBackground=24`.
5. **Comunicazione all'utente:** a mondo chiuso/PC spento gli NPC dormono
   (congelati); per vederli crescere bisogna stare in zona o attivare
   l'opt-in sapendo che costa CPU; Lithium consigliata; in alternativa l'utente
   può usare una mod chunk-loader separata sul campo che preferisce.

### Cosa evitare

- Forceloadare **tutti** i campi, raggi 5×5/7×7 per campo, o campi non scoperti.
- Catch-up istantaneo (case/arrivi/partenze al ritorno) come meccanica
  principale; pulse-loading frequente; rotazioni rapide tra campi.
- Spawn/scansioni a ogni `CHUNK_LOAD`; scansioni globali di entità/blocchi per
  tick; ricerche POI stile villager; path lunghi o ricalcolati di continuo;
  esploratore che esce dall'area che ticka.
- Ticket custom/mixin interni in v1; rimuovere chunk forzati non nostri;
  dipendere da mod chunk-loader o da MCA; copiare codice di altre mod.
- Promettere crescita colture/random tick a distanza in 1.21.1 senza verifica,
  o vita "mentre il PC è spento" senza server sempre acceso.
- Alzare simulation distance globale come soluzione: costo ovunque invece che
  mirato.

---

## 6. Fonti

Chunk, ticket, forceload:

- Minecraft Wiki — Chunk (livelli, ticket forced a 31, persistenza, idle timeout):
  https://minecraft.wiki/w/Chunk
- Guida `/forceload` (coordinate blocco, max 256/comando, OP 2, persistenza):
  https://minecrafthosting.cc/guides/forceload-chunks-for-farms
- Costo chunk loader (caricato vs tickato, ticket):
  https://minecraftservertips.com/chunk-loaders-performance-cost/
- Stime ms/tick per chunk e restrizioni a strati:
  https://guide.astroworldmc.com/how-to-set-up-chunk-loaders-minecraft
- Migrazione `setChunkForced` → ticket custom, leak e residui in `/forceload query`:
  https://github.com/voidfemme/sacredcows/blob/HEAD/CHANGELOG.md
- Conflitto: mod che rimuove chunk forzati da altri/`/forceload`, fix con TicketType custom:
  https://github.com/scriptcoded/scripts-chunk-loaders/issues/36
- Mappings 1.21 `ServerLevel.setChunkForced(int,int,boolean)` / `getForceLoadedChunks`:
  https://mappings.mcio.dev/1.21/net/minecraft/server/level/ServerLevel.html
- Mappings Yarn `ChunkManager.setChunkForced(ChunkPos, boolean)`:
  https://maven.fabricmc.net/docs/yarn-1.21+build.2/net/minecraft/world/chunk/ChunkManager.html

Eventi Fabric e spawn su tick:

- Fabric API `ServerChunkEvents` (CHUNK_LOAD/UNLOAD/GENERATE, note su unload ritardato):
  https://maven.fabricmc.net/docs/fabric-api-0.136.0+1.21.8/net/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents.html
- Indice eventi Fabric (FULL_CHUNK_STATUS_CHANGE):
  https://wiki.fabricmc.net/_export/xhtml/tutorial:event_index
- Pattern `ServerTickEvents.END_SERVER_TICK` + spawn a timer (Fabric 1.21.1, `MobSpawnType`):
  https://www.linenide.com/docs/how-to/spawn-mob-on-timer

Strutture data-driven:

- Pipeline structure / structure_set / template_pool, `spacing`/`separation`/`salt` (1.21+):
  https://elkonia.com/datapack_codex/structures.html
- Documentazione custom structure generation (cartelle 1.21, structure_set):
  https://www.planetminecraft.com/blog/custom-structure-gen-documentation/

Mod gratuite citate (idee/compatibilità):

- Chunk Loaders (tier 1/3×3/5×5/7×7, 1.21.1 Fabric):
  https://minecrafthub.io/mods/chunk-loaders
- Load My Chunks 1.1.0 (Fabric 1.21.1, quota/costo per chunk):
  https://modrinth.com/mod/load-my-chunks/version/1.1.0
- MCA Reborn 7.7.21+1.21.1 Fabric:
  https://modrinth.com/mod/minecraft-comes-alive-reborn/version/7eQsCuyb
- Villager Names (Serilum) 1.21.1-8.9 (5000+ nomi, config tipi entità):
  https://modrinth.com/mod/villager-names-serilum/version/2rssTlyX
- Guard Villagers Fabric/Quilt 1.21.1:
  https://modrinth.com/mod/guard-villagers-fabricquilt/version/ea8J4gbH
- Lithium (ottimizzazione logica, 1.21.1, LGPL):
  https://games.gg/minecraft/guides/lithium-minecraft-mod-how-to-install/

LOD / performance entità:

- Entity-activation-range e costo villager/POI (modello Paper/Spigot):
  https://bestminecraftservers.gg/blog/reduce-entity-lag-minecraft-server
- Simulation distance vs view distance, budget 50 ms/tick:
  https://sastahost.qzz.io/guides/paper-mc-optimization-guide
- AI a frequenza dipendente dalla distanza, throttling pathfinding (pattern):
  https://www.curseforge.com/minecraft/mc-mods/entity-perf
