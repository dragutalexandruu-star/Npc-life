#!/bin/bash
# Test headless prenotazioni/bacheca/standing orders (logica pura, JDK 21).
set -e
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/java"
JAVAC="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/javac"
OUT="$(mktemp -d)"
"$JAVAC" -d "$OUT" \
  src/main/java/it/alex/npclife/objective/SettlementAudit.java \
  src/main/java/it/alex/npclife/objective/ObjectiveEngine.java \
  src/main/java/it/alex/npclife/objective/ReservationBoard.java \
  src/main/java/it/alex/npclife/objective/StandingOrders.java \
  tools/reservations/ReservationBoardTest.java \
  tools/reservations/StandingOrdersTest.java
"$JAVA" -ea -cp "$OUT" ReservationBoardTest
"$JAVA" -ea -cp "$OUT" StandingOrdersTest
