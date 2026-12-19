#!/bin/bash
# Test headless memoria spaziale (logica pura, solo JDK 21).
set -e
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/java"
JAVAC="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/javac"
OUT="$(mktemp -d)"
"$JAVAC" -d "$OUT" \
  src/main/java/it/alex/npclife/brain/BrainCodec.java \
  src/main/java/it/alex/npclife/brain/SpatialMemory.java \
  tools/spatial/SpatialMemoryTest.java
"$JAVA" -cp "$OUT" SpatialMemoryTest
