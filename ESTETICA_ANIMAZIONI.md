# Estetica e animazioni NPC Life

Stile rigorosamente Minecraft vanilla, nessuna dipendenza nuova.

## Skin uniche procedurali
Ogni NPC: skin player 64x64 generata deterministicamente da UUID (stessa persona sempre), texture dinamica client, cache LRU max 128, fallback vanilla Steve sicuro.
Varianti: 8 pelli, 12 colori capelli, 8+8 acconciature, 6 occhi, barba/dettagli viso, top mestiere/bambino, 6 pattern, 8 pantaloni x 4 stili, 5 scarpe, 8 accessori, 3 maniche, 8 accenti.
Combinazioni adulto M: 25.480.396.800; adulto F: 20.384.317.440. Test specchio: 2000 semi = 2000 texture distinte.
Limite: mestiere/sesso/età/cultura non sincronizzati: proxy client da nome, scala, attrezzo in mano.

## Animazioni
Camminata vanilla braccia/gambe, testa verso target, pose lavoro/mining/attacco/mangiare con cibo vero in mano/saluto/festa/gioco/riposo, blend morbido, scala bambino continua, oggetto/armatura in mano vanilla.

## Fluidità movimento
Niente repath a meta invariata, rampa velocità e arrivo morbido, rotazioni limitate per tick, sguardi idle solo da fermo, wander con pause naturali, velocità per età/mestiere/stato, watchdog incastro. Niente path smoothing vero (taglierebbe porte/angoli): scelta sicura dichiarata.

## Effetti leggeri
Particelle vanilla solo con player entro 32 blocchi: cuori coppie/nascita, lavoro/mining, falò serale, festa note/stelline, scintille vessillo cultura su palo. Targhetta nome + mestiere leggibile.

## Limiti
Riposo testa china (niente Pose.SLEEPING), costruire istantaneo a distanza come prima, targhetta visibile anche attraverso muri (vanilla), vessilli vecchi restano a terra. Verifica finale in gioco: saluto, mining, pasto, crescita bambino, porte strette, skin diverse.
