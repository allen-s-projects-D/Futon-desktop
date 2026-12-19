#!/usr/bin/env bash
set -Eeuo pipefail

FUTON_BIN="$(printenv FUTON_BIN || true)"
if [[ -z "$FUTON_BIN" ]]; then FUTON_BIN="/opt/futon/bin/futon"; fi
SYSTEM_DESKTOP="/usr/share/applications/io.github.landwarderer.futon.desktop"

for tool in dbus-run-session xvfb-run gio update-desktop-database python3; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "Required URL-handler test tool is missing: $tool" >&2
        exit 1
    }
done
[[ -x "$FUTON_BIN" ]] || { echo "Futon launcher not found: $FUTON_BIN" >&2; exit 1; }
[[ -s "$SYSTEM_DESKTOP" ]] || { echo "Installed Futon desktop entry is missing." >&2; exit 1; }

WORK="$(mktemp -d /tmp/futon-url-handler.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT
export HOME="$WORK/home"
export XDG_DATA_HOME="$WORK/data"
export XDG_CONFIG_HOME="$WORK/config"
export XDG_CACHE_HOME="$WORK/cache"
export FUTON_BIN
export FUTON_URL_LOG="$WORK/futon-url.log"
mkdir -p "$HOME" "$XDG_DATA_HOME/applications" "$XDG_CONFIG_HOME" "$XDG_CACHE_HOME" "$WORK/bin"

WRAPPER="$WORK/bin/futon-url-handler"
cat > "$WRAPPER" <<'WRAPPER_EOF'
#!/usr/bin/env bash
set -Eeuo pipefail
exec "$FUTON_BIN" --gtk-smoke-test --gtk-url-smoke-test "$@" >>"$FUTON_URL_LOG" 2>&1
WRAPPER_EOF
chmod 0755 "$WRAPPER"

DESKTOP_ID="io.github.landwarderer.futon.desktop"
TEST_DESKTOP="$XDG_DATA_HOME/applications/$DESKTOP_ID"
sed "s|^Exec=futon %U$|Exec=$WRAPPER %U|" "$SYSTEM_DESKTOP" > "$TEST_DESKTOP"
grep -Fq "Exec=$WRAPPER %U" "$TEST_DESKTOP"
grep -Fq "x-scheme-handler/futon" "$TEST_DESKTOP"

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
    pdf.extend(body)
    pdf.extend(b"\nendobj\n")
xref_offset = len(pdf)
pdf.extend(f"xref\n0 {len(objects) + 1}\n".encode("ascii"))
pdf.extend(b"0000000000 65535 f \n")
for offset in offsets[1:]:
    pdf.extend(f"{offset:010d} 00000 n \n".encode("ascii"))
pdf.extend(
    f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\n"
    f"startxref\n{xref_offset}\n%%EOF\n".encode("ascii")
)
with open(sys.argv[1], "wb") as output:
    output.write(pdf)
PY
URL="$(python3 -c 'import pathlib,sys,urllib.parse; print("futon://open?path=" + urllib.parse.quote(str(pathlib.Path(sys.argv[1]).resolve()), safe=""))' "$PDF")"

dbus-run-session -- xvfb-run -a env \
    GDK_BACKEND=x11 GSK_RENDERER=cairo GTK_A11Y=none \
    bash -Eeuo pipefail -c '
        update-desktop-database "$XDG_DATA_HOME/applications"
        gio mime x-scheme-handler/futon "$1"
        gio mime x-scheme-handler/futon | grep -F "$1"
        gio open "$2"

        for _ in $(seq 1 80); do
            if grep -Fq "GTK_LAUNCH_REQUEST_HANDLED" "$FUTON_URL_LOG"; then
                cat "$FUTON_URL_LOG"
                echo "PASS  GIO dispatched the futon://open URL and GTK handled its target."
                exit 0
            fi
            if grep -Fq "GTK_LAUNCH_REQUEST_FAILED" "$FUTON_URL_LOG"; then
                cat "$FUTON_URL_LOG" >&2
                echo "Futon rejected the URL-handler test target." >&2
                exit 1
            fi
            sleep 0.25
        done

        cat "$FUTON_URL_LOG" >&2 2>/dev/null || true
        echo "GIO did not dispatch the Futon URL handler before the deadline." >&2
        exit 1
    ' _ "$DESKTOP_ID" "$URL"

printf 'Futon custom URL scheme integration test passed.\n'
