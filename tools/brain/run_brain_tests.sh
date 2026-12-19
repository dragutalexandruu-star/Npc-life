#!/usr/bin/env bash
# Test headless del package brain: compila SOLO la logica pura + il main di
# verifica con il JDK in .tools/ (nessuna dipendenza Minecraft/Gradle).
set -euo pipefail
cd "$(dirname "$0")/../.."
JDK="$(ls -d .tools/jdk-*/ | head -n 1)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JDK/bin/javac" -d "$OUT" \
  src/main/java/it/alex/npclife/brain/GoalKind.java \
  src/main/java/it/alex/npclife/brain/BrainCodec.java \
  src/main/java/it/alex/npclife/brain/DecisionCandidate.java \
  src/main/java/it/alex/npclife/brain/DecisionContext.java \
  src/main/java/it/alex/npclife/brain/DecisionEngine.java \
  src/main/java/it/alex/npclife/brain/ExperienceMemory.java \
  tools/brain/BrainTestMain.java
"$JDK/bin/java" -cp "$OUT" BrainTestMain
