#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CHECK="$ROOT/scripts/check-suwayomi-runtime.sh"
TEMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TEMP_DIR"' EXIT

JAVA_21="$TEMP_DIR/java-21"
JAVA_17="$TEMP_DIR/java-17"

cat >"$JAVA_21" <<'EOF'
#!/usr/bin/env sh
printf '%s\n' 'openjdk version "21.0.2" 2024-01-16' >&2
EOF

cat >"$JAVA_17" <<'EOF'
#!/usr/bin/env sh
printf '%s\n' 'openjdk version "17.0.12" 2024-07-16' >&2
EOF

chmod +x "$JAVA_21" "$JAVA_17"

SUWAYOMI_JAVA="$JAVA_21" bash "$CHECK"

if SUWAYOMI_JAVA="$JAVA_17" bash "$CHECK" >/dev/null 2>&1; then
    echo "Java 17 must be rejected for Suwayomi." >&2
    exit 1
fi

if SUWAYOMI_JAVA="$TEMP_DIR/missing-java" bash "$CHECK" >/dev/null 2>&1; then
    echo "A missing Java executable must be rejected." >&2
    exit 1
fi

echo "Suwayomi runtime requirement tests passed."
