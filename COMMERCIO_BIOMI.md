# Commercio tra biomi — gruppo con zaini (implementato)

Idea Alex: una città in taiga incontra tramite esplorazione un villaggio
in pianura o in un'altra foresta, e si vendono ciò che nell'altra zona
non c'è. Semplificazione Alex: niente carovana grande all'inizio —
un piccolo gruppo di NPC con **zaini sulle spalle** che viaggia tra
villaggi. Complesso per gli NPC nel mondo, semplice per noi.
Carovane grandi solo in futuro, se servono.

## Come funziona in gioco

- **Specializzazione da bioma** (`trade/BiomeSpecialty.java`, logica pura):
  taiga = abete/bacche/pelli, desidera grano/patate/pesce/sabbia;
  pianura = grano/patate/carote, desidera abete/ferro/pesce/sabbia;
  costa = pesce/alghe; montagna = pietrisco/ferro/carbone;
  deserto = sabbia/cactus; palude = funghi/argilla; neve = ghiaccio;
  foresta = quercia/mele; più giungla, savana, calanchi.
- **Incontro tramite esplorazione**: i villaggi non si conoscono finché
  un gruppo con gli zaini non arriva fisicamente a piedi all'altro
  campo. Solo allora nasce la rotta (persistita in
  `data/npclife_trade.dat`, con relazione -100..100 mossa solo da
  scambi veri e cronaca culturale del primo incontro).
- **Gruppo con zaini**: 2 NPC adulti (mercante/esploratore + compagno),
  campo mai svuotato (servono almeno 4 adulti, una partenza alla volta).
  Item speciale `npclife:backpack` (Zaino da viaggio, texture 16x16
  vanilla-style, ricetta cuoio+cassa) e **rendering sulla schiena**
  ancorato al busto (`client/BackpackLayer.java`, flag sincronizzato).
- **Viaggio vero, niente teleport merci**: il carico è merce vera
  comprata dalle scorte di un'impresa del campo (o raccolta) e sta
  nell'inventario del capo gruppo. Cammino a tappe solo in chunk
  caricati; terreno avanti non caricato = il gruppo si ferma e aspetta
  (pausa come vanilla, mai generazione di terreno lontano, mai
  forceload extra). Di notte riposa sul posto, mangia e si difende.
- **Scambio vero all'arrivo**: vende il carico a un'impresa locale al
  prezzo di scarsità+distanza, compra la specialità locale e torna a
  casa a rivenderla. Denaro sempre trasferito tra casse/portafogli,
  mai creato; niente duplicazioni (tutto-o-niente con ripristino).
- **Prezzi** (`trade/TradePricing.java`): base × scarsità locale
  (abbondante 0.55-0.85, desiderata 1.40-1.90) × premio distanza
  (fino a ~1.9x), con tetti anti-prezzi-assurdi. Esempio verificato:
  abete taiga→pianura a 1000 blocchi, acquisto 0.27, vendita 1.03,
  pacco x4 = 4 smeraldi; grano pianura→taiga profitto 0.36/unità.
- **Player**: può comprare specialità lontane arrivate col gruppo
  (prezzo alto, è merce rara) o fare da intermediario: vende a un NPC
  ciò che lì manca a prezzo di scarsità (click destro con la merce in
  mano, prima del commercio normale). Dialogo NPC dice cosa abbonda e
  cosa manca nel suo territorio.
- **Cultura/relazioni**: primo incontro e commerci entrano nella
  cronaca di entrambi i campi; la relazione della rotta sale a ogni
  scambio completato.

## Config (`config/npclife.properties`)

- `tradeEnabled=true` (kill-switch)
- `tradeMaxDistanceBlocks=2400` (128..20000)
- `tradeTripCooldownDays=3` tra due viaggi sulla stessa rotta
- `tradeDepartureChance=0.25` a ogni controllo raro (~1/min)

Diagnostica console-safe: `/npc trade status` (rotte, distanze,
relazioni, viaggi completati).

## Limiti onesti / tappe

- **v2 (questo)**: gruppo con zaini, incontro, scambi, prezzi,
  player intermediario. Il viaggio avanza solo dove i chunk sono
  caricati (player vicino, area attiva, strada pre-generata e
  ricaricata): campi lontanissimi con player altrove = gruppo in
  pausa, non arrivo simulato. È la regola "vita vera o pausa".
- **v3**: carovane grandi se servono, filiali di negozi in altri
  villaggi, rotte con tappe/ostelli, scorte stagionali, prezzi che
  reagiscono allo storico degli scambi, zaino come contenitore vero
  con capacità, guardie di scorta.
- Serve almeno un'impresa con scorte/cassa ai due campi per lo
  scambio completo; senza, il gruppo esplora, si conosce e torna
  (l'incontro e la rotta restano).

## Verifica

- Logica pura: `bash tools/trade/run_trade_tests.sh` — 166 controlli
  (specialità, prezzi, opportunità taiga<->pianura con numeri).
- Build GitHub Actions verde + avvio headless: vedi report finale
  della sessione (jar con classi trade, `/npc trade status`).
- In gioco da provare insieme: due campi scoperti in biomi diversi,
  partenza del gruppo la mattina, zaini visibili, arrivo, scambio,
  ritorno con specialità lontana.
