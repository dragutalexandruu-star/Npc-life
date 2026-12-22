#!/bin/bash
# Test headless fix deposito serale (logica pura, JDK 21).
set -e
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/java"
JAVAC="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/javac"
OUT="$(mktemp -d)"
"$JAVAC" -d "$OUT" \
  src/main/java/it/alex/npclife/objective/ChestRoutineRules.java \
  src/main/java/it/alex/npclife/objective/ReservationBoard.java \
  tools/chest/ChestRoutineRulesTest.java
"$JAVA" -ea -cp "$OUT" ChestRoutineRulesTest
