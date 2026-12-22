# Giro 6 — C: QA preparazione (build f9f9f6f, distant_proof, jar locale)

Scope rispettato: nessuna modifica a `src/`, nessun upload GitHub.
Modificato solo `server_test/distant_proof.py` (parsing opzionale, vedi §2).
Data controllo: 2026-12-22 ~14:27 Europe/Rome (12:27 UTC).

## 1) Build GitHub Actions commit f9f9f6f — VERDE

- Commit: `f9f9f6f7e67454b4706bb7623d064b9998968c4d`
  "distribuzione obiettivi: lavori diversi per compagno, ramo cibo nel ruolo,
  debug esecutore" — file: `STATO_PROGETTO.md`, `NpcEntity.java`, `NpcLifeMod.java`.
- Run: **#174** (id 51057110137), `completed / success`,
  2026-12-22T12:26:31Z → 12:27:29Z (~58 s).
  https://github.com/dragutalexandruu-star/Npc-life/actions/runs/51057110137
- Controllo via API pubblica (sola lettura, nessuna card):
  `curl -s https://api.github.com/repos/dragutalexandruu-star/Npc-life/actions/runs?per_page=15`
- Precedenti: #173 `58200de` success, #172 `a2e860e` (giro5) success,
  #171 `53803ba` (merge finale) success.

Attenzione: build verde ≠ jar nuovo in locale. Il jar attuale (§3) è ancora
giro5 e NON contiene la distribuzione obiettivi di f9f9f6f: prima della
prova strict serve scaricare l'artifact #174 (o successivi) oppure
ricompilare in locale (§3), poi copiarlo in `server_test/mods/` e
`your_files/npc-life/`.

## 2) server_test/distant_proof.py — come funziona + patch leader

### Come si lancia (da `server_test/`, usa `mods/npc-life-1.0.0.jar`)

```bash
cd ~/workspace/minecraft_npc_mod/server_test
python3 distant_proof.py --strict --no-warmup-restart   # prova piena usata finora
python3 distant_proof.py --ticks 6000                   # sonda corta: tickano?
python3 distant_proof.py --with-superflat               # + regressione superflat
python3 distant_proof.py --keepalive forceload|command|none
python3 distant_proof.py --strict --require-leader      # NUOVO opt-in giro6
```

Default: 24000 tick in 4 fette da 6000 con snapshot, + riavvio persistenza.
Mondo usa-e-getta `world_distant_proof` (cancellato a ogni run salvo
`--keep-world`), campo da console lontano dallo spawn (target 128,128 con
fallback), chunk tenuti da keepalive (`npc debug keepalive` se il jar lo ha,
altrimenti `forceload` vanilla), tempo avanzato con `tick sprint`.
`server.properties` e `config/npclife.properties` vengono riscritti per il
test (4 NPC fissi, niente pregen/viandanti/spawn naturali,
`activeAreaOnlyWithPlayers=false`) e ripristinati a fine prova anche in
caso di errore. Output: `distant_proof_log.txt`, `distant_proof_result.json`.
Exit: 0 se PASS (o PARZIALE senza `--strict`), 1 altrimenti.

### Cosa misura

Snapshot `execute positioned <centro> run npc debug camp` a post-fondazione,
warmup, baseline, ogni 6000 tick e dopo riavvio. Per NPC parsa
`QA npc=… posa=… tick=… azioni=rotti/piazzati/depositati/ritirati/craftati/…`
più audit campo (`letti=2/2 cibo=… legno=…`). Aggregati e verdetto:

- delta baseline→finale di rotti/piazzati/depositati/ritirati/craftati;
- `attivi` = NPC con almeno un'azione > 0; posa per NPC (`SLEEPING` = sonno,
  da ora anche conteggio `dormienti` per snapshot e `dormienti_max`);
- `entity_tick_delta` (distingue "non tickano" da "tickano ma non agiscono");
- persistenza: dopo riavvio contatori non devono calare;
- errori mod nel log (esclusi errori rete noti dell'ambiente).
- PASS pieno: `rotti>0 AND depositati>0 AND (piazzati+craftati)>0 AND
  attivi >= pop-1`. PARZIALE se totale delta > 0, altrimenti FAIL_ZERO_AZIONI.

Ultima corsa nota (jar giro5, 22/12 mattina): PARZIALE, attivi 4/4, sonno
4/4 a 12000–18000 tick, letti 2/2, delta piazzati +8 craftati +4,
**rotti 0, depositati 0**, persistenza OK — è il buco che f9f9f6f deve chiudere.

### Patch applicata (retrocompatibile, verificata)

Il debug attuale (f9f9f6f) stampa già per NPC
`obiettivo= incarico= esecutore= ruolo= surplus=` ma **nessun campo leader**
(verificato in `NpcLifeMod.java`, sola lettura). La patch prepara la
verifica leader per quando verrà integrato, senza rompere i jar vecchi:

- `parse_qa` estrae per NPC obiettivo/incarico/esecutore/ruolo/surplus
  (prima ignorati) e il leader in tutti i formati plausibili:
  per-NPC `leader=si|no|true|false|1|0`, `leader=<Nome>` su riga npc/audit/
  `QA campi=`, alias `capo=`/`isLeader=`, `ruolo=leader|capo`.
  I campi sono cercati per nome in tutta la riga: l'ordine nel debug Java
  può cambiare senza rompere il parser.
- Per snapshot: `leader_present` = `True` (leader trovato) / `False`
  (campo stampato ma nessun leader, es. `leader=nessuno`) / **`None` se il
  campo è assente (jar vecchi) — in quel caso il verdetto non cambia**.
  Più `leaders[]`, `obiettivi/incarichi/esecutori` distinti,
  `incarichi_duplicati`/`esecutori_duplicati` (chiave per giudicare la
  distribuzione lavori: atteso nessun duplicato, o solo quelli voluti),
  `dormienti`.
- Log snapshot e riga finale `LEADER present=… leaders=… incarichi=…
  duplicati=… dormienti_max=…`; stessi dati in `distant_proof_result.json`
  (`leader_present`, `leaders`, `incarichi_finali`,
  `incarichi_duplicati_finali`, `dormienti_max`).
- Nuovo flag opt-in `--require-leader`: solo con questo flag l'assenza di
  leader nello snapshot finale produce `FAIL_LEADER` (exit 1). Default off.

Verifica offline (niente server): `py_compile` OK, `--help` OK, parser 5/5:
righe reali ultimo blocco del log giro5 (leader assente → `None`, 4 NPC,
incarico `lana` ×4), sintetici leader si/no, leader-nome su `QA campi=`
con incarichi duplicati rilevati, `leader=nessuno` → `False`,
`leader=<Nome>` ripetuto per riga. Backup pre-patch: `/tmp/distant_proof.py.bak-giro6`.

Consiglio per l'integrazione Java (altro agent): stampare in `debug camp`
`leader=<Nome>` sulla riga `QA campi=` **e/o** `leader=si/no` per NPC;
entrambi già supportati, nessuna ulteriore modifica allo script necessaria.
Quando il leader esisterà: `python3 distant_proof.py --strict --require-leader --no-warmup-restart`.

## 3) Jar attuale e rebuild locale

### Jar verificato (giro5, pre-f9f9f6f)

- `~/workspace/your_files/npc-life/npc-life-1.0.0.jar`: **641.811 byte**,
  sha256 `ef578b80aec393bc7010fd8be3e48358342634e91d3f67910d6ed4bf4a240d7d`,
  identico a `build/libs/npc-life-1.0.0.jar` e `server_test/mods/npc-life-1.0.0.jar`
  (stesso hash tutti e tre). 267 voci, 174 `.class`, `fabric.mod.json`
  id `npclife` v1.0.0, MC 1.21.1, loader ≥0.16.0, Fabric API ≥0.114.0+1.21.1.
- Contiene le classi giro5 (`objective/Commitment`, `ReservationBoard`,
  `Blueprint`, `StandingOrders`). NON contiene f9f9f6f: in `NpcLifeMod.class`
  c'è `obiettivo=` ma non `esecutore=`/`surplus=`/`leader=`.
  Quindi **non usare questo jar per giudicare la distribuzione obiettivi**.

### Procedura rebuild locale (dai sorgenti correnti)

Nella VM non c'è `java` di sistema: usare il JDK in `.tools/` e la
`GRADLE_USER_HOME` locale `.gradle-home/` (wrapper Gradle 8.10.2 già
scaricato lì; in `.tools/` c'è anche gradle-8.10.2 diretto).
CI usa `gradle build --no-daemon` (`.github/workflows/build.yml`): in locale
usare `--no-daemon` perché il daemon è instabile in questa VM (morto dopo
~10 s nelle prove del 22/12 mattina, vedi `.gradle-home/daemon/8.10.2/*.log`
e STATO_PROGETTO "build locale bloccata"); la build riuscita del 21/12 sera
(641.811 byte, `build/libs` 21:35) è avvenuta con questo assetto JDK+home locali.

```bash
cd ~/workspace/minecraft_npc_mod
export JAVA_HOME="$PWD/.tools/jdk-21.0.13.1+2"
export GRADLE_USER_HOME="$PWD/.gradle-home"
./gradlew build --no-daemon
# atteso: BUILD SUCCESSFUL, jar in build/libs/npc-life-1.0.0.jar
# (build/libs/npc-life-1.0.0-sources.jar NON va in mods/)
```

Verifica classi/contenuto nel jar nuovo, poi distribuzione:

```bash
ls -l build/libs/npc-life-1.0.0.jar
sha256sum build/libs/npc-life-1.0.0.jar
bash verifica_jar.sh build/libs/npc-life-1.0.0.jar   # fabric.mod.json presente
unzip -l build/libs/npc-life-1.0.0.jar | grep -E 'NpcLifeMod|NpcEntity\.class|objective/(Commitment|ReservationBoard|Blueprint|StandingOrders)\.class'
# controllo stringhe debug f9f9f6f/leader (devono comparire esecutore/surplus):
cd /tmp && rm -rf jarcheck && mkdir jarcheck && cd jarcheck \
  && unzip -q ~/workspace/minecraft_npc_mod/build/libs/npc-life-1.0.0.jar 'it/alex/npclife/NpcLifeMod.class' \
  && strings it/alex/npclife/NpcLifeMod.class | grep -E 'obiettivo=|esecutore=|surplus=|leader='
# distribuzione (solo dopo verifica):
cp ~/workspace/minecraft_npc_mod/build/libs/npc-life-1.0.0.jar \
   ~/workspace/minecraft_npc_mod/server_test/mods/npc-life-1.0.0.jar
cp ~/workspace/minecraft_npc_mod/build/libs/npc-life-1.0.0.jar \
   ~/workspace/your_files/npc-life/npc-life-1.0.0.jar
sha256sum ~/workspace/minecraft_npc_mod/server_test/mods/npc-life-1.0.0.jar \
          ~/workspace/your_files/npc-life/npc-life-1.0.0.jar
```

Se Gradle locale si blocca ancora sul daemon: riprovare `--no-daemon`
(già nel comando), in alternativa `.tools/gradle-8.10.2/bin/gradle build
--no-daemon` con le stesse env; come ultima verifica sintassi senza jar,
`javac` manuale sulle righe modificate (già usato il 22/12 mattina,
`javac-ci.sh` è solo il wrapper annotazioni CI). La fonte affidabile resta
l'artifact Actions della run verde.

### Sequenza prova consigliata prossimo giro

1. Jar nuovo da artifact #174+ o rebuild locale sopra; verifica hash+stringhe.
2. `cd server_test && python3 distant_proof.py --ticks 6000` (sonda:
   incarichi già diversi? `incarichi_duplicati` vuoto?).
3. `python3 distant_proof.py --strict --no-warmup-restart` (criterio:
   rotti>0 e depositati>0, attivi 4/4, dormienti>0 di notte).
4. Quando il leader è integrato nel debug: aggiungere `--require-leader`.
