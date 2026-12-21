#!/bin/bash
# Test headless blueprint/work-order (logica pura, solo JDK 21).
set -e
cd "$(dirname "$0")/../.."
JAVA="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/java"
JAVAC="${JAVA_HOME:-$PWD/.tools/jdk-21.0.13.1+2}/bin/javac"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JAVAC" -d "$OUT" \
  src/main/java/it/alex/npclife/objective/Blueprint.java \
  tools/blueprint/BlueprintTest.java
"$JAVA" -cp "$OUT" BlueprintTest
