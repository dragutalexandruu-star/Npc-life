# Istinto di sopravvivenza — design NPC Life

Data: 2026-12-19, dopo primo playtest. Regola di Alex: gli NPC restano come
player; devono imparare a gestire il mondo, anche cose nuove di altre mod.
Niente scorciatoie da entità speciale: percezione, valutazione, azione,
apprendimento da esiti veri (reward/punishment leggero, niente rete neurale).

## Percezione dei pericoli
- **Mob**: tipo (mischia/ranged/creeper), numero, distanza, linea di vista,
  chi stanno bersagliando (me, alleato, bambino, player), salute stimata.
- **Fuoco/lava/cactus**: blocco sotto/adiacente, essere in fiamme, distanza
  dal falò; anello di sicurezza, mai meta dentro il fuoco, mai path attraverso.
- **Acqua profonda**: essere in acqua senza progresso = uscire verso riva/casa;
  mete in acqua rifiutate se esiste alternativa asciutta.
- **Cadute/buchi**: meta con dislivello eccessivo o senza path = fallimento
  registrato, non riprovato identico.
- **Fame/notte**: rientro prima del buio in funzione di distanza; luce e
  recinto come sicurezza, non il centro campo esposto.

## Valutazione minaccia vs capacità (nucleo implementato: CombatPolicy)
Punteggio di potenza propria: tier arma, armatura, scudo, salute, cibo,
alleati armati vicini, personalità (coraggio modula, non suicidio).
Punteggio minaccia: ogni mob pesa per tipo (ranged e creeper di più),
numero conta più che linearmente quando circondano.
- Odds ragionevoli (potenza >= minaccia * soglia): combatti, con strafe
  anti-ranged e copertura.
- Odds cattive: fuggi verso casa/luce/recinto/alleati, schivando.
- Esempio Alex: 5 zombie contro 1 NPC con spada di legno = fuga, sempre.
- Eccezione: difendere bambini/casa senza alternativa alza la soglia di
  coraggio, non la annulla.
- Isteresi: chi sta già combattendo disingaggia a soglia più bassa di chi
  decide di ingaggiare, niente oscillazioni.

## Decisioni
Combatti / fuggi coperto / nasconditi (riparo fuori LOS) / raggruppati
(allarme, max soccorritori, guardia ai minori) / proteggi i deboli
(interposizione caregiver) / monitora (mostro di passaggio: niente provocazione).

## Apprendimento: reward e punishment
Ogni azione rilevante produce un esito valutato e aggiorna valori leggeri
in ExperienceMemory (bandit azione+contesto, già persistito con decadimento):
- Reward: fuga riuscita rinforza la fuga in quelle odds; combattimento vinto
  rinforza l'ingaggio simile; mining riuscito rinforza luogo/metodo;
  costruzione completata, scambio riuscito, aiuto dato/ricevuto.
- Punishment: danno subito, blocco senza progresso, target irraggiungibile,
  vicinanza al fuoco che brucia, acqua che intrappola: il luogo/tipo di
  fallimento viene ricordato, evitato per un periodo, poi la memoria decade.
- Limiti anti-ossessione e anti-paura totale: valori clampati, decadimento
  in giorni vissuti, mai veto eterno su un luogo o un'azione.
- Personalità modula la velocità di apprendimento; bambini e geni imparano
  più in fretta (osservazione inclusa nel design, nucleo: tasso più alto).
- Niente catch-up: si impara solo da tempo vissuto a chunk caricati.

## Memoria dei luoghi pericolosi
Pericoli registrati dove stanno (non dove sta l'NPC), con severità e
decadimento in pochi giorni; influenzano mete e prudenza. Casa/letto fissati
non decadono. Un falò che ha bruciato resta "pericolo" finché l'esperienza
sicura intorno non lo riabilita.

## Bambini, anziani, deboli
Minori: mai combattimento, fuga al caregiver/riparo, caregiver si interpone.
Anziani: capacità ridotta nella valutazione, più prudenza, ruolo guardia solo
se equipaggiati. Feriti/affamati: soglia di fuga più bassa, cibo al riparo.

## Notte, casa, luce, recinto
Rientro serale con anticipo proporzionale alla distanza; riposo al riparo
dentro il recinto, non al falò; luce perimetrale e cancello come sicurezza
vera; guardia/allarme se minaccia rilevante entra nel perimetro.

## Comunicazione
Allarme ai compagni del campo con cooldown; chi riceve valuta da sé
(soccorritori limitati, altri al riparo/guardia minori). Niente telepatia:
raggio, scadenza e validazione della minaccia.

## Esempi numerici (CombatPolicy, verificati da test)
- 1 zombie, spada legno, salute piena: combatti.
- 5 zombie, spada legno, solo: fuggi.
- 5 zombie, spada ferro + armatura + 2 alleati armati: combatti/raggruppati.
- 1 scheletro con LOS, disarmato: riparo/fuga coperta.
- 2 scheletri + 1 zombie, spada pietra, salute 8: fuggi.
- Minore minacciato, adulto armato vicino: interponiti anche a odds peggiori.

## Implementato in questo giro
Valutazione minaccia (CombatPolicy pura + test), fuga intelligente e
raggruppamento via allarme, anello sicurezza fuoco + uscita immediata dalle
fiamme, anti-blocco generale con apprendimento reward/punishment e memoria
dei fallimenti, uscita dall'acqua, campo iniziale difendibile.
## Resta per giri successivi
Arco usato in combattimento, guardia notturna a rotazione, casa con porta
chiusa di notte, percezione cadute avanzata, apprendimento per osservazione
completo, taratura soglie sul playtest.

## Pacchetto conoscenze fondatori (decisione Alex)
Ogni accampamento nasce con 4-6 fondatori, mestieri complementari, che sanno
già: usare e piazzare crafting table; craftare assi, bastoni, attrezzi,
letto, porta, recinto; usare la cassa comune (depositare surplus, ritirare
cibo/materiali per bisogno, senza svuotarla: scorte personali minime);
usare letto e rifugio con porta di notte/pericolo; campfire e forno a
distanza di sicurezza; torce e luce perimetrale; attrezzo giusto per blocco
(ascia legno, piccone pietra/minerali, spada difesa, scudo anti-ranged);
gestire fame e condividere cibo/materiali con compagni in difficoltà;
aprire porte e cancelli senza bloccarsi. Queste conoscenze sono usate nelle
routine quotidiane, non solo presenti in codice: crafting nel lavoro,
cassa nel tick economia, rifugio nel rientro notturno, anello sicurezza
intorno al fuoco, condivisione in famiglia/festa.

Terraforming: se il lotto scelto e' ingombro/irregolare, prima si prepara:
via erba/fiori/arbusti, buche riempite con terra vera raccolta, piattaforma
naturale per capanna/recinto/cantiere e sentieri. Mai costruzioni del
giocatore, alberi grandi solo se necessario con ripiantumazione, niente
scavi enormi. Catena: scelta lotto -> preparazione terreno -> costruzione.

Sonno e phantom: di notte riposo nella capanna con letti (sonno vero nei
letti resta giro successivo); con phantom o volanti/ranged sopra il campo
gli NPC si rifugiano sotto tetto invece di restare allo scoperto, cosi'
l'insonnia del giocatore non massacra i campi senza difesa possibile.
