#!/usr/bin/env bash
set -Eeuo pipefail

KON_BIN="${KON_BIN:-${FUTON_BIN:-/opt/kon/bin/kon}}"
SYSTEM_DESKTOP="/usr/share/applications/io.github.landwarderer.kon.desktop"
LEGACY_DESKTOP="/usr/share/applications/io.github.landwarderer.futon.desktop"

for tool in dbus-run-session xvfb-run gio update-desktop-database python3; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Required URL-handler test tool is missing: $tool" >&2; exit 1; }
done
[[ -x "$KON_BIN" ]] || { echo "Kon launcher not found: $KON_BIN" >&2; exit 1; }
[[ -s "$SYSTEM_DESKTOP" && -s "$LEGACY_DESKTOP" ]] || { echo "Kon desktop entries (new and legacy) are missing." >&2; exit 1; }

WORK="$(mktemp -d /tmp/kon-url-handler.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT
export HOME="$WORK/home"
export XDG_DATA_HOME="$WORK/data"
export XDG_CONFIG_HOME="$WORK/config"
export XDG_CACHE_HOME="$WORK/cache"
export KON_BIN
export KON_URL_LOG="$WORK/kon-url.log"
mkdir -p "$HOME" "$XDG_DATA_HOME/applications" "$XDG_CONFIG_HOME" "$XDG_CACHE_HOME" "$WORK/bin"

WRAPPER="$WORK/bin/kon-url-handler"
cat > "$WRAPPER" <<'WRAPPER_EOF'
#!/usr/bin/env bash
set -Eeuo pipefail
exec "$KON_BIN" --gtk-smoke-test --gtk-url-smoke-test "$@" >>"$KON_URL_LOG" 2>&1
WRAPPER_EOF
chmod 0755 "$WRAPPER"

KON_DESKTOP_ID="io.github.landwarderer.kon.desktop"
LEGACY_DESKTOP_ID="io.github.landwarderer.futon.desktop"
KON_TEST_DESKTOP="$XDG_DATA_HOME/applications/$KON_DESKTOP_ID"
LEGACY_TEST_DESKTOP="$XDG_DATA_HOME/applications/$LEGACY_DESKTOP_ID"
sed "s|^Exec=kon %U$|Exec=$WRAPPER %U|" "$SYSTEM_DESKTOP" > "$KON_TEST_DESKTOP"
sed "s|^Exec=kon %U$|Exec=$WRAPPER %U|" "$LEGACY_DESKTOP" > "$LEGACY_TEST_DESKTOP"
grep -Fq "Exec=$WRAPPER %U" "$KON_TEST_DESKTOP"
grep -Fq "x-scheme-handler/kon" "$KON_TEST_DESKTOP"
grep -Fq "Exec=$WRAPPER %U" "$LEGACY_TEST_DESKTOP"
grep -Fq "x-scheme-handler/futon" "$LEGACY_TEST_DESKTOP"

PDF="$WORK/url-handler-smoke.pdf"
python3 - "$PDF" <<'PY'
import sys

objects = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << >> /Contents 4 0 R >>",
    b"<< /Length 0 >>\nstream\n\nendstream",
]
pdf = bytearray(b"%PDF-1.4\n")
offsets = [0]
for index, body in enumerate(objects, start=1):
    offsets.append(len(pdf))
    pdf.extend(f"{index} 0 obj\n".encode("ascii"))
    pdf.extend(body + b"\nendobj\n")
xref_offset = len(pdf)
pdf.extend(f"xref\n0 {len(objects) + 1}\n".encode("ascii"))
pdf.extend(b"0000000000 65535 f \n")
for offset in offsets[1:]:
    pdf.extend(f"{offset:010d} 00000 n \n".encode("ascii"))
pdf.extend((f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\n"
            f"startxref\n{xref_offset}\n%%EOF\n").encode("ascii"))
with open(sys.argv[1], "wb") as output:
    output.write(pdf)
PY
KON_URL="$(python3 -c 'import pathlib,sys,urllib.parse; print("kon://open?path=" + urllib.parse.quote(str(pathlib.Path(sys.argv[1]).resolve()), safe=""))' "$PDF")"
LEGACY_URL="$(python3 -c 'import pathlib,sys,urllib.parse; print("futon://open?path=" + urllib.parse.quote(str(pathlib.Path(sys.argv[1]).resolve()), safe=""))' "$PDF")"

dbus-run-session -- xvfb-run -a env GDK_BACKEND=x11 GSK_RENDERER=cairo GTK_A11Y=none \
    bash -Eeuo pipefail -c '
        update-desktop-database "$XDG_DATA_HOME/applications"
        gio mime x-scheme-handler/kon "$1"
        gio mime x-scheme-handler/kon | grep -F "$1"
        gio open "$3"
        for _ in $(seq 1 100); do
            if grep -Fq "GTK_LAUNCH_REQUEST_HANDLED" "$KON_URL_LOG" 2>/dev/null; then
                cat "$KON_URL_LOG"
                echo "PASS  GIO dispatched kon://open and GTK handled its target."
                sleep 11
                break
            fi
            sleep 0.25
        done
        grep -Fq "GTK_LAUNCH_REQUEST_HANDLED" "$KON_URL_LOG"
        : > "$KON_URL_LOG"
        update-desktop-database "$XDG_DATA_HOME/applications"
        gio mime x-scheme-handler/futon "$2"
        gio mime x-scheme-handler/futon | grep -F "$2"
        gio open "$4"
        for _ in $(seq 1 100); do
            if grep -Fq "GTK_LAUNCH_REQUEST_HANDLED" "$KON_URL_LOG" 2>/dev/null; then
                cat "$KON_URL_LOG"
                echo "PASS  GIO dispatched legacy futon://open and Kon handled its target."
                exit 0
            fi
            if grep -Fq "GTK_LAUNCH_REQUEST_FAILED" "$KON_URL_LOG" 2>/dev/null; then
                cat "$KON_URL_LOG" >&2
                exit 1
            fi
            sleep 0.25
        done
        cat "$KON_URL_LOG" >&2 2>/dev/null || true
        echo "GIO did not dispatch the legacy Futon URL handler before the deadline." >&2
        exit 1
    ' _ "$KON_DESKTOP_ID" "$LEGACY_DESKTOP_ID" "$KON_URL" "$LEGACY_URL"

printf 'Kon and legacy Futon custom URL integration tests passed.\n'
