# Priorità NPC — scala esplicita anti avanti/indietro

Regola di Alex: un NPC pianifica prima di iniziare (scopo, dimensione,
materiali, tempo stimato), poi **porta a termine** ciò che ha cominciato.
Interrompe solo per un bisogno vero più urgente. Niente progetti
abbandonati a metà senza motivo, niente oscillazioni avanti/indietro.

## Scala (1 = più urgente)

| # | Priorità | Esempi |
|---|----------|--------|
| 1 | Pericolo / fuga | mostro vicino, combattimento, allarme |
| 2 | Fuoco / acqua | brucia, lava, annegamento, uscita dall'acqua |
| 3 | Fame critica / salute | foodLevel ≤ 6 o salute bassa: mangia/cura subito; fame senza cibo pronto ma con crudo: cuoci subito |
| 4 | Notte | va al proprio letto (o giaciglio/rifugio), dorme davvero |
| 5 | Bambini / famiglia | figlio affamato, bisogno familiare vero |
| 6 | Progetto in corso | cantiere graduale: sessione di costruzione da finire |
| 7 | Lavoro del ruolo / bisogno campo | raccolta legno/pietra/carbone/ferro; bisogno campo "prendere X" (legno/pietra/cibo/ferro/lana) con un solo incaricato, deposito in cassa, chiusura a stock raggiunto; caccia rispettosa/raccolta per cibo |
| 8 | Cassa / banco / rifornimento | deposito surplus, ritiro materiali, craft al banco |
| 9 | Sociale / esplorazione | saluti, serata al falò, giro esplorativo |
| 10 | Riposo / gioco | passeggiata, pausa, gioco bambini |

## Isteresi forte

- Un'attività in corso (sessione cantiere, mining, routine cassa/banco)
  viene interrotta **solo** da una priorità strettamente superiore
  (`PriorityScale.canInterrupt`), oppure finisce da sola: progetto
  completato, quota sessione raggiunta, materiali finiti.
- A parità o sotto, la nuova idea aspetta il suo turno. Esempi:
  - cassa (8) non interrompe il cantiere (6): prima finisce la sessione
    o i materiali, poi va in cassa e **riprende** il cantiere;
  - banco (8) non interrompe il mining (7): finisce il blocco/catena,
    poi crafta;
  - notte (4), fame critica (3), pericolo (1) interrompono tutto,
    ma il checkpoint resta salvato e la ripresa è automatica
    (mattina dopo, dopo il pasto, dopo la fuga).
- Materiali finiti non è un abbandono: è una pausa del progetto
  (priorità 6 in attesa) → rifornimento (8) o raccolta (7) → ripresa.

## Impegno / progetto (cantiere graduale)

Prima di iniziare, il costruttore fissa il piano e lo salva in NBT:
lotto riservato, fase/blocchi già piazzati, materiali mancanti stimati.
Il piano sopravvive a notte, reload e interruzioni vere; la mattina
il cantiere ha precedenza su lavoro di ruolo e sociale finché la casa
non è finita (sessioni da 6-10 blocchi, pause di rifornimento tra una
sessione e l'altra). Stesso principio per le routine cassa/banco:
iniziate, si portano a termine salvo priorità superiore.

## Dove è applicata

- `PriorityScale.java` — scala e regola di interruzione (logica pura).
- `NpcEntity.tick()` — cascata ordinata secondo la scala:
  pericolo/fuoco-acqua → fame critica → notte/letto → famiglia →
  progetto → ruolo → cassa/banco → sociale/esplorazione → riposo.
  `currentPriority()` dichiara cosa sta facendo l'NPC;
  `interruptRoutine()` interrompe solo se la scala lo permette.
- `NpcBrainComponent` / DecisionEngine — candidati coerenti con la
  scala: lavoro vietato di notte, riposo obbligato di notte,
  famiglia con figlio affamato quasi sempre vincente, sicurezza
  notturna alta. La cascata resta l'esecutore con isteresi.
- Test scenari logica pura: `tools/priorita/TestPriorityScale.java`.
