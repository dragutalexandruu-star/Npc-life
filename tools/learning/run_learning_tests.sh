#!/usr/bin/env bash
# Test puri P0 learning: compila SOLO ExperienceMemory+BrainCodec e il
# main di verifica con il JDK in .tools/ (nessuna dipendenza Minecraft).
set -euo pipefail
cd "$(dirname "$0")/../.."
JDK="$(ls -d .tools/jdk-*/ | head -n 1)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JDK/bin/javac" -d "$OUT" \
  src/main/java/it/alex/npclife/brain/BrainCodec.java \
  src/main/java/it/alex/npclife/brain/ExperienceMemory.java \
  tools/learning/LearningP0Test.java
"$JDK/bin/java" -cp "$OUT" LearningP0Test
