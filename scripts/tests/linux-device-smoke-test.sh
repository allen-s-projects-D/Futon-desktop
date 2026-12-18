#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SMOKE="$ROOT/scripts/linux-device-smoke.sh"
TEMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TEMP_DIR"' EXIT

FAKE_FUTON="$TEMP_DIR/futon"
FAKE_FBINK="$TEMP_DIR/fbink"
IMAGE="$TEMP_DIR/test-page.png"
ARGUMENTS="$TEMP_DIR/fbink-arguments.log"

cat >"$FAKE_FUTON" <<'EOF'
#!/usr/bin/env sh
if [ "${1:-}" = "--version" ]; then
    printf '%s\n' 'Futon Desktop 10.0.0'
    exit 0
fi
exit 2
EOF

cat >"$FAKE_FBINK" <<'EOF'
#!/usr/bin/env sh
if [ "${1:-}" = "--help" ]; then
    printf '%s\n' 'Usage: fbink -g --image -W, --waveform MODE'
    exit 0
fi
printf '%s\n' "$@" >"$FBINK_ARGS_LOG"
EOF

chmod +x "$FAKE_FUTON" "$FAKE_FBINK"
printf 'fake PNG payload\n' >"$IMAGE"

FBINK_ARGS_LOG="$ARGUMENTS" \
FUTON_BIN="$FAKE_FUTON" \
FUTON_FBINK="$FAKE_FBINK" \
FUTON_EINK_TEST_IMAGE="$IMAGE" \
FUTON_EINK_WAVEFORM=DU \
bash "$SMOKE" --cli-only --eink-refresh

grep -Fqx -- "-i" "$ARGUMENTS"
grep -Fqx -- "$IMAGE" "$ARGUMENTS"
grep -Fqx -- "-g" "$ARGUMENTS"
grep -Fqx -- "w=-2,h=-2" "$ARGUMENTS"
grep -Fqx -- "-W" "$ARGUMENTS"
grep -Fqx -- "DU" "$ARGUMENTS"
grep -Fqx -- "-w" "$ARGUMENTS"

if FBINK_ARGS_LOG="$ARGUMENTS" \
    FUTON_BIN="$FAKE_FUTON" \
    FUTON_FBINK="$FAKE_FBINK" \
    FUTON_EINK_TEST_IMAGE="$IMAGE" \
    FUTON_EINK_WAVEFORM=UNSUPPORTED \
    bash "$SMOKE" --cli-only --eink-refresh >/dev/null 2>&1; then
    echo "Unsupported E-Ink waveforms must be rejected." >&2
    exit 1
fi

if FUTON_BIN="$FAKE_FUTON" \
    FUTON_FBINK="$FAKE_FBINK" \
    bash "$SMOKE" --cli-only --eink-refresh >/dev/null 2>&1; then
    echo "The E-Ink probe must require an explicit test image." >&2
    exit 1
fi

cat >"$FAKE_FBINK" <<'EOF'
#!/usr/bin/env sh
if [ "${1:-}" = "--help" ]; then
    printf '%s\n' 'Usage: fbink -g --image'
    printf '%s\\n' 'Clear mode honors -W, --waveform when supported.'
    exit 0
fi
exit 0
EOF
chmod +x "$FAKE_FBINK"

if FUTON_BIN="$FAKE_FUTON" \
    FUTON_FBINK="$FAKE_FBINK" \
    FUTON_EINK_TEST_IMAGE="$IMAGE" \
    bash "$SMOKE" --cli-only --eink-refresh >/dev/null 2>&1; then
    echo "The E-Ink probe must reject generic builds without waveform control." >&2
    exit 1
fi

echo "Linux device smoke tests passed."
