#!/usr/bin/env bash
# Test headless acqua/barche: logica pura brain + memoria, solo JDK.
set -euo pipefail
cd "$(dirname "$0")/../.."
JDK="$(ls -d .tools/jdk-*/ | head -n 1)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JDK/bin/javac" -d "$OUT" \
  src/main/java/it/alex/npclife/brain/BrainCodec.java \
  src/main/java/it/alex/npclife/brain/ExperienceMemory.java \
  src/main/java/it/alex/npclife/brain/WaterNavigation.java \
  tools/water/WaterNavigationTestMain.java
"$JDK/bin/java" -cp "$OUT" WaterNavigationTestMain
