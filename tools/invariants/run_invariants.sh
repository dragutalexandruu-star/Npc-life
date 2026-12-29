#!/usr/bin/env bash
# Test di invarianti headless della mod NPC Life.
# Compila le classi REALI elencate sotto (lette da src/, mai modificate)
# insieme a stub minimi di Minecraft (stubs/) e alle suite in tests/.
# Nessuna dipendenza Gradle/Minecraft: basta un JDK 21.
#
# Exit code: 0 = invarianti ok e probe note ancora riprodotte;
#            1 = invariante fallita o probe cambiata (aggiornare il report).
set -euo pipefail
cd "$(dirname "$0")/../.."

# JDK: prima quello del progetto (.tools/), poi JAVA_HOME, poi PATH.
JAVAC=""
JAVA=""
for candidate in .tools/jdk-*/bin/javac; do
  if [ -x "$candidate" ]; then
    JAVAC="$candidate"
    JAVA="$(dirname "$candidate")/java"
    break
  fi
done
if [ -z "$JAVAC" ] && [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JAVAC="$JAVA_HOME/bin/javac"
  JAVA="$JAVA_HOME/bin/java"
fi
if [ -z "$JAVAC" ] && command -v javac >/dev/null 2>&1; then
  JAVAC="$(command -v javac)"
  JAVA="$(command -v java)"
fi
if [ -z "$JAVAC" ]; then
  echo "ERRORE: nessun JDK trovato (.tools/jdk-*, JAVA_HOME, PATH)." >&2
  exit 2
fi

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

# Classi reali sotto test: logica pura o quasi pura (economia, famiglia,
# cultura, registri). Escluse di proposito le classi legate al mondo/entita'
# (NpcEntity, CampManager, TradeService, CultureService, items, client):
# i loro invarianti non sono testabili headless, vedi
# audit_esterna/04_invarianti.md. NpcEntity/NpcLifeMod qui sono STUB
# (tools/invariants/stubs), non le classi vere.
"$JAVAC" -encoding UTF-8 -d "$OUT" \
  $(find tools/invariants/stubs tools/invariants/tests -name '*.java' | sort) \
  src/main/java/it/alex/npclife/BrainNbt.java \
  src/main/java/it/alex/npclife/CampRegistry.java \
  src/main/java/it/alex/npclife/brain/BrainCodec.java \
  src/main/java/it/alex/npclife/brain/SpatialMemory.java \
  src/main/java/it/alex/npclife/culture/CultureConfig.java \
  src/main/java/it/alex/npclife/culture/CultureProfile.java \
  src/main/java/it/alex/npclife/economy/BusinessData.java \
  src/main/java/it/alex/npclife/economy/BusinessRules.java \
  src/main/java/it/alex/npclife/economy/EconomyConfig.java \
  src/main/java/it/alex/npclife/economy/EconomyService.java \
  src/main/java/it/alex/npclife/economy/NpcEconomyData.java \
  src/main/java/it/alex/npclife/economy/PriceCatalog.java \
  src/main/java/it/alex/npclife/economy/PriceEngine.java \
  src/main/java/it/alex/npclife/economy/ShopInventory.java \
  src/main/java/it/alex/npclife/family/Affinity.java \
  src/main/java/it/alex/npclife/family/ChildhoodInterests.java \
  src/main/java/it/alex/npclife/family/CreativeGenius.java \
  src/main/java/it/alex/npclife/family/FamilyConfig.java \
  src/main/java/it/alex/npclife/family/FamilyData.java \
  src/main/java/it/alex/npclife/family/FamilyRules.java \
  src/main/java/it/alex/npclife/family/Genealogy.java \
  src/main/java/it/alex/npclife/family/LifeStage.java \
  src/main/java/it/alex/npclife/objective/ChestRoutineRules.java \
  src/main/java/it/alex/npclife/objective/BuildRules.java \
  src/main/java/it/alex/npclife/objective/LeaderBoard.java \
  src/main/java/it/alex/npclife/objective/ReservationBoard.java \
  src/main/java/it/alex/npclife/trade/TradeRegistry.java

"$JAVA" -cp "$OUT" invariants.InvariantMain
