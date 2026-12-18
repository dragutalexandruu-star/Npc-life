# Item speciali NPC Life (18/12/2026)

Principio (Alex): item vanilla dove bastano, speciali solo dove servono,
texture propria 16×16 stile vanilla per ogni funzione nuova.

## Creati e collegati a sistemi veri (v2)
| Item | Funzione | Come si ottiene | Uso |
|---|---|---|---|
| Rimedio erboristico | Guarisce NPC ferito/malato (+affinità) o il player; non consumato se sano | Bottiglia + foglie medicinali + bacche dolci (o dente di leone selvatico) | Click destro su NPC, o in aria su di sé |
| Erba medicinale (pianta) | Risorsa naturale e coltivabile per la cura | Natura: prati/foreste temperate, rara, solo chunk nuovi. Semi dal raccolto maturo | Pianta i semi su terra/erba/arato, cresce in 4 fasi, farina d'ossa ok |
| Foglie medicinali / Semi | Ingrediente / ripianto | Raccolto pianta matura (foglie 1–2, semi 0–2) | Ricetta rimedio / semina |
| Trottola di legno | Giocattolo: regalo ai bambini → interesse meccanica | Assi di quercia + bastoni | Click destro su un bambino |
| Libro della cronaca | Storia del campo raccontata dall'NPC | Libro + piuma + sacca d'inchiostro | Click destro su NPC, non si consuma |
| Vessillo del campo | Identità culturale: valori, colore, piatto tipico, eroe | Lana bianca + bastone | Click destro su NPC, non si consuma |
| Cassetta degli attrezzi | Ripara attrezzi/armatura equipaggiati dell'NPC (+affinità), 12 usi | 6 ferro + 2 cuoio + cassa | Click destro su NPC |
| Contratto commerciale | Stato vero dell'impresa del titolare (cassa, dipendenti, reputazione, vendite) | 2 carta + sacca d'inchiostro | Click destro sul titolare |

Tutti in creativa (Attrezzi e utilità), nomi it/en, ricette con sblocco
nel libro ricette, modelli e texture propri generati via script
(`tools/generate_item_textures.py`, PNG rigenerate in build da
`tools/item_textures.b64`).

## Rimandati (con motivo)
- **Monete lumi rame/argento/oro**: texture già pronte, ma nascono con
  zecca/città/banca v3; ora prezzi e portafogli sono in smeraldi, item
  senza sistema sarebbero decorativi. Mai ricetta di crafting (conio).
- **Lettera/pacco postale**: serve il postino tra 2+ villaggi (v3).
- **Distintivo guardia / documenti**: guardie e legge v3, mafia v4.
- **Chiave magazzino/casa**: nessun sistema serrature; casse vere aperte.
- **Trattato diplomatico**: diplomazia tra città v3.
- **Cura specifica infezioni**: con le epidemie v3 (il rimedio anticipa).

## Garanzia risorse vicino ai campi (regola Alex)
Ogni risorsa naturale non craftabile necessaria a espansione/evoluzione
deve stare vicino agli accampamenti, o gli accampamenti nascono vicino a
lei. Implementato in `CampResources`:
- scelta sito: tra i punti idonei vince quello con più risorse vere
  intorno (acqua, legno, cibo, erbe medicinali, pietra, carbone, ferro);
- semina controllata alla fondazione (anche campi pre-generati): ciò che
  manca entro 6–14 blocchi viene seminato in piccola quantità — erbe
  medicinali mature, bacche dolci, alberelli di quercia, affioramento
  pietra/carbone/ferro, minuscolo stagno 2×2 — solo aria libera sopra
  erba/terra, solo chunk già caricati, mai su costruzioni player,
  tetto 28 blocchi per campo.
- Nessun villaggio condannato perché la risorsa chiave è introvabile.
  Ogni futura risorsa essenziale va aggiunta a `CampResources`.
