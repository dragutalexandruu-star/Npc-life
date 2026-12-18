# QA approfondito NPC Life v2 — report

Data: 18/12/2026. Squadra QA in parallelo: codice riga per riga, funzioni in gioco,
performance/area attiva, casi limite/griefing, conflitti Minecraft 1.21.1
(vedi QA_CONFLITTI_MINECRAFT.md). Mappings reali del progetto: Mojang ufficiali.

## Cosa è stato controllato
- Tutti i file Java src/ (entità, campi, registro, config, famiglia, economia)
- Flussi: spawn campi, routine, mining, crafting, famiglia/coppie/nascite, geni,
  interessi infantili, economia bancarella/negozio/dipendente/fornitore, dialoghi, comandi
- Performance: pathfinding, tick LOD, forceload/area attiva, popolazioni, scansioni
- Griefing/exploit: basi player, duplicazioni, economia infinita, sovrappopolazione
- API Minecraft/Fabric 1.21.1 e compatibilità mod comuni (Sodium/Iris/Lithium/
  FerriteCore/EntityCulling: nessun mixin proprio, conflitti non attesi)

## Bug gravi trovati e corretti
1. Crash combattimento: mancava ATTACK_DAMAGE → aggiunto.
2. Economia non partiva: portafoglio 6 < capitale 8 → dotazione 8, gate seme >=1.
3. Arrivi bloccati dalla fase oraria server → scheduler con retry diurno.
4. Mining: tronco più alto irraggiungibile, distruggeva costruzioni player →
   tronco più basso, rivalidazione, mobGriefing, attrezzo giusto, timeout.
5. Casa sovrascriveva pavimento/chest e duplicava assi → controlli + costo reale 84.
6. Costruzioni/piante/falò gratis → costi materiali veri.
7. Notte: NPC non mangiavano/non si difendevano → prima del riposo; mai melee creeper.
8. Furto drop player e inventario perso alla morte → pickup delay/owner, drop completo.
9. Impresa zombie alla morte titolare/dipendente → chiusura/pulizia riferimenti.
10. Wash-trading prezzi → wholesale < retail, domanda netta, fornitore per-UUID.
11. Campi dentro basi player → rifiuto block entity/artificiali raggio 12.
12. Job sempre costruttore per arrivi/comando → job casuale.
13. Accessi blocchi generavano terreno lontano → guardia chunk caricato ovunque.
14. Genealogia adottivi/figliastri, tetto figli coppia corrente, regalo spam cap.
15. Domanda/cooldown economia persi al riavvio → persistiti.

## Area attiva piccola (idea Alex)
Possibile, ma non cerchio 10 blocchi per NPC: Minecraft simula chunk 16x16.
Implementata versione sicura: area condivisa per campo scoperto, copertura
centro ±12 blocchi (4-9 chunk entity-ticking), max 1 campo default (max 2),
budget globale 18 chunk, solo con player online, proprietà chunk tracciata
(non spegne forceload del player), ultimo campo visitato vince.
Regola terreno generato: solo campi scoperti (zone già visitate/generate,
ricarica da disco anche se player è a 10.000 blocchi), mai generazione nuova;
migrazione si ferma al confine dei chunk caricati/generati.
Limiti onesti: niente vita in chunk scaricati senza area attiva; piante/colture
non crescono lontano dal player (niente random tick); costo non zero
(4-9 chunk + entity tick NPC).

## Rimandato v3 (dichiarato)
Filiali/catene, carovane, concorrenza, eredità impresa, socio player, GUI negozio,
automazioni redstone vere dei geni, edifici speciali, matrimonio cerimonia,
reputazione player, migrazione familiare, città/guerre/infezioni, criminalità/gang
(design in staging), Nether/Netherite NPC.

## Rischi residui da verificare in gioco (checklist Alex)
- [ ] Mondo v1 esistente carica senza errori, NPC adulti single
- [ ] Campo nuovo: coppia entro ~1-2 settimane di gioco vissuto, nascita con cibo/posti
- [ ] Bambino segue genitori, gioca col giocattolo, cresce, mestiere/genio da teen
- [ ] Bancarella fondata da sola, vende, dipendente pagato, fornitore consegna
- [ ] Mining legno/pietra, casa costruita con materiali veri
- [ ] Notte con zombie: NPC si difendono/fuggono, minori scappano
- [ ] Allontanarsi 1000+ blocchi: ultimo campo scoperto continua a vivere (area attiva)
- [ ] Ritorno dopo giorni: cambiamenti reali, niente catch-up finto
- [ ] Performance: MSPT con campo da 10 NPC, nessun freeze
- [ ] Salva/ricarica: famiglia, imprese, portafogli intatti
