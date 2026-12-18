#!/usr/bin/env bash
# Test headless del package trade: compila SOLO la logica pura + il main di
# verifica con il JDK in .tools/ (nessuna dipendenza Minecraft/Gradle).
set -euo pipefail
cd "$(dirname "$0")/../.."
JDK="$(ls -d .tools/jdk-*/ | head -n 1)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
# Solo le 3 classi pure elencate: nel package possono esserci classi con
# dipendenze Minecraft (es. TradeRegistry) che qui non devono entrare.
"$JDK/bin/javac" -d "$OUT" \
  src/main/java/it/alex/npclife/trade/BiomeSpecialty.java \
  src/main/java/it/alex/npclife/trade/TradePricing.java \
  src/main/java/it/alex/npclife/trade/TradeOpportunity.java \
  tools/trade/TradeTestMain.java
"$JDK/bin/java" -cp "$OUT" TradeTestMain
