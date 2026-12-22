#!/bin/bash
# Test headless leader/vice/successione/assegnazioni (logica pura, JDK 21).
set -e
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/java"
JAVAC="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/javac"
OUT="$(mktemp -d)"
"$JAVAC" -d "$OUT" \
  src/main/java/it/alex/npclife/objective/ReservationBoard.java \
  src/main/java/it/alex/npclife/objective/LeaderBoard.java \
  tools/leader/LeaderBoardTest.java
"$JAVA" -ea -cp "$OUT" LeaderBoardTest
