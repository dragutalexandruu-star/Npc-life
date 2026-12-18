# QA giro 2 — priorità errori avvio/ingresso mondo (18/12/2026)

Squadra parallela 5 ambiti: codice riga per riga, ingresso mondo, performance/pregen/preset, conflitti Minecraft 1.21.1/NBT/v1, test headless (230/231 pass).
Verdetto: nessun crash certo a installazione pulita mondo nuovo/v1. Trovati e corretti errori di avvio reali:

## Corretti
1. Modello uovo spawn mancante (errore log + cubo viola/nero) → creato models/item/npc_spawn_egg.json; icona dichiarata in fabric.mod.json.
2. Dipendenze troppo permissive (MC 1.21.2+ accettata poi crash API) → minecraft 1.21.1 esatta, fabric-api >=0.114.0+1.21.1.
3. Config escape unicode malformato = crash onInitialize → catch IllegalArgumentException, default, file originale non sovrascritto; scrittura config atomica temp+rename.
4. Tick server senza isolamento (errore = crash-loop ingresso) → guard per sottosistema pregen/scoperta/area attiva/arrivi/economia/cultura/spawn, mondo resta giocabile.
5. SavedData senza tetti in lettura (freeze ingresso salvataggio corrotto) → tetti campi/chunk posseduti/imprese, record impresa illeggibile saltato con warn.
6. placeIfAir CampManager caricava/generava chunk sincrono → guardia hasChunkAt.
7. Pacing pregen 10x più veloce del config → ritmo sano = valore config.
8. Disco pieno/ignoto fail-open → fail-closed: niente nuove richieste, mondo giocabile.
9. /npc pregen status richiedeva permesso 2 (singleplayer senza trucchi non poteva fermarla) → status per tutti, stop/resume op o proprietario singleplayer.
10. Overflow domanda economia (test headless) → somma long con tetto.

## Verificato a posto
Entrypoint main/client, separazione client/server (nessun import client in src/main, server dedicato sicuro staticamente), nessun mixin, registrazioni entità/uovo/comandi, NBT simmetrico e mondo v1 che carica (adulto single, default), attributi incl. ATTACK_DAMAGE, guardie chunk/mobGriefing, forceload proprietà/budget, lang en/it chiavi registro, JSON validi, geni 8.0% simulati, popolazione mai oltre tetto.

## Non verificato / rischi onesti
- Server dedicato headless NON avviato: download jar Fabric richiede via libera esplicito Alex; artifact GitHub non scaricabile senza auth. Avvio reale resta da provare.
- Pregen parte di default anche in mondi v1/esistenti (12 campi, budget preset): comportamento voluto ma da sapere; stop ora accessibile in singleplayer.
- Texture NPC villager su modello player: visivo glitchato, nessun errore log. Serve texture player 64x64.
- Messaggi chat hardcoded italiano; altre lingue vedono italiano.
- Gameplay non priorità in questo giro: bug residui noti in report agenti (oggetto in mano sovrascritto, persistenza totale, portali/dimensioni, inventario senza slot) da correggere prima/durante test insieme.

## Checklist ingresso
Backup mondo v1; jar+Fabric API 0.114.0; mondo nuovo survival trucchi OFF: messaggi, bossbar, /npc pregen status|stop|resume; esci/rientra budget non azzerato; creativa /npc spawn|camp, uovo; copia mondo v1 vicino campo; config ostile escape rotto; mobGriefing=false.
