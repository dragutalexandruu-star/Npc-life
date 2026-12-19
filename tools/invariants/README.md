# Test di invarianti — NPC Life

Suite headless che verifica gli invarianti della logica pura/quasi pura
della mod, senza avviare Minecraft e senza Gradle:

```bash
tools/invariants/run_invariants.sh
```

Exit code `0` = invarianti ok e probe note ancora riprodotte; `1` =
invariante fallita oppure una probe è cambiata (il codice è stato corretto:
aggiornare `audit_esterna/04_invarianti.md` e la probe corrispondente).

## Cosa copre

| Suite | Invarianti |
|---|---|
| `MoneyInvariants` | portafogli/casse/magazzini mai negativi né sopra tetto, conservazione del denaro e delle merci in fondazione/vendite/chiusura/trasformazioni, prezzi finiti e limitati, anti wash-trading |
| `SalaryInvariants` | stipendio mai doppio lo stesso giorno (idempotenza), niente catch-up, arretrati conservati, dimissioni, fuzz di conservazione |
| `MembershipInvariants` | un campo per centro, una rotta per coppia, un datore per NPC, tetti registri, contatori mai negativi |
| `FamilyInvariants` | coppie uniche, parenti stretti esclusi (simmetria fuzz), freni alle nascite, affinita'/interessi/genio/cultura in range, config clampate |
| `SerializationInvariants` | round-trip save/load di tutte le strutture persistite pure, NBT manomesso clampato/deduplicato, compatibilita' mondi v1 |

Le classi reali sono compilate da `src/` (mai modificate). Le dipendenze
Minecraft (`CompoundTag`, `ItemStack`, registri, `SavedData`, ...) sono
sostituite da stub minimi in `stubs/` con semantica vanilla per le
operazioni usate; ogni divergenza è dichiarata nel javadoc dello stub.
`NpcEntity`/`NpcLifeMod` negli stub sono versioni finte con solo la
superficie che `EconomyService` usa: l'entità vera non è testata qui.

## Cosa NON copre (serve il gioco)

Carovana/migrazione/gruppi di viaggio, AI e tick di `NpcEntity`,
`CampManager`, `TradeService`, `CultureService`, inventario vero degli NPC,
chunk/forceload, salvataggio su disco e coerenza tra registro ed entità dopo
un crash. Dettagli, analisi statica e hook minimi proposti in
`audit_esterna/04_invarianti.md`.

I prezzi del commercio tra biomi hanno già la loro suite in `tools/trade/`
(`run_trade_tests.sh`); qui si testa solo `TradeRegistry`.

## Probe

Le righe `PROBE P-...` nell'output sono violazioni note e documentate
(gap di difesa in profondità: input incoerenti che le API pure non
rifiutano, di solito già impediti dai chiamanti in gioco). Non fanno
fallire la suite finché si riproducono; se una correzione le chiude, la
suite fallisce apposta con `PROBE-CHANGED` finché report e probe non
vengono aggiornati.
