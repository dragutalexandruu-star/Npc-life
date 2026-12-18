#!/bin/bash
# Wrapper javac per CI: riespone gli errori come annotazioni GitHub
OUT=$(mktemp)
"$JAVA_HOME/bin/javac" "$@" 2>"$OUT"
CODE=$?
cat "$OUT" >&2
if [ $CODE -ne 0 ]; then
  grep -E "error:|cannot find symbol|incompatible|does not exist|method .* in .* cannot" "$OUT" | head -40 | while IFS= read -r line; do
    echo "::error title=javac::${line}"
  done
  # anche righe di contesto simbolo/posizione
  grep -E "symbol:|location:|required:|found:" "$OUT" | head -40 | while IFS= read -r line; do
    echo "::error title=javac-ctx::${line}"
  done
fi
rm -f "$OUT"
exit $CODE
