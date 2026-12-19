#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
APP_ROOT="$ROOT/build/compose/binaries/main/app/futon"
STAGE="$ROOT/build/linux-package-stage"
DEB_DIR="$ROOT/build/compose/binaries/main/deb"
RPM_DIR="$ROOT/build/compose/binaries/main/rpm"
VERSION="${1:-10.0.0}"

[[ "$VERSION" =~ ^[0-9][0-9A-Za-z.+~:-]*$ ]] || {
    echo "Invalid package version: $VERSION" >&2
    exit 2
}
[[ -x "$APP_ROOT/bin/futon" && -d "$APP_ROOT/lib/runtime" ]] || {
    echo "Missing self-contained jpackage application image: $APP_ROOT" >&2
    exit 1
}
for tool in fpm dpkg-deb rpmbuild rpm; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "Required packaging tool is missing: $tool" >&2
        exit 1
    }
done

case "$(uname -m)" in
    x86_64)
        DEB_ARCH=amd64
        RPM_ARCH=x86_64
        ;;
    aarch64|arm64)
        DEB_ARCH=arm64
        RPM_ARCH=aarch64
        ;;
    *)
        echo "Unsupported package architecture: $(uname -m)" >&2
        exit 1
        ;;
esac

rm -rf "$STAGE"
mkdir -p \
    "$STAGE/opt/futon" \
    "$STAGE/usr/bin" \
    "$STAGE/usr/share/applications" \
    "$STAGE/usr/share/icons/hicolor/scalable/apps" \
    "$STAGE/usr/share/icons/hicolor/256x256/apps" \
    "$STAGE/usr/share/metainfo" \
    "$STAGE/usr/share/doc/futon"
cp -a "$APP_ROOT/." "$STAGE/opt/futon/"
ln -s /opt/futon/bin/futon "$STAGE/usr/bin/futon"

install -m0644 "$ROOT/resources/linux/futon.desktop" \
    "$STAGE/usr/share/applications/io.github.landwarderer.futon.desktop"
install -m0644 "$ROOT/resources/linux/io.github.landwarderer.futon.svg" \
    "$STAGE/usr/share/icons/hicolor/scalable/apps/io.github.landwarderer.futon.svg"
install -m0644 "$ROOT/resources/linux/futon.png" \
    "$STAGE/usr/share/icons/hicolor/256x256/apps/io.github.landwarderer.futon.png"
install -m0644 "$ROOT/resources/linux/io.github.landwarderer.futon.metainfo.xml" \
    "$STAGE/usr/share/metainfo/io.github.landwarderer.futon.metainfo.xml"
install -m0644 "$ROOT/LICENSE" "$STAGE/usr/share/doc/futon/copyright"

cat > "$STAGE/usr/share/doc/futon/update-desktop-database.sh" <<'HOOK'
#!/bin/sh
set -eu
if command -v update-desktop-database >/dev/null 2>&1; then
    update-desktop-database -q /usr/share/applications || true
fi
if command -v gtk-update-icon-cache >/dev/null 2>&1; then
    gtk-update-icon-cache -qtf /usr/share/icons/hicolor || true
fi
exit 0
HOOK
chmod 0755 "$STAGE/usr/share/doc/futon/update-desktop-database.sh"

mkdir -p "$DEB_DIR" "$RPM_DIR"
DEB_OUTPUT="$DEB_DIR/futon_${VERSION}_${DEB_ARCH}.deb"
RPM_OUTPUT="$RPM_DIR/futon-${VERSION}-1.${RPM_ARCH}.rpm"
rm -f "$DEB_OUTPUT" "$RPM_OUTPUT"

# Java-GI loads GTK/Adwaita through GObject Introspection; the typelib packages
# are required in addition to the GTK shared libraries.
fpm -s dir -t deb \
    --name futon \
    --version "$VERSION" \
    --iteration 1 \
    --architecture "$DEB_ARCH" \
    --license GPL-3.0-only \
    --vendor Futon \
    --maintainer "Futon Desktop maintainers" \
    --description "Futon manga and light novel reader for Linux" \
    --url "https://github.com/allen-s-projects-D/Futon-desktop" \
    --after-install "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    --after-remove "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    --depends "libgtk-4-1 (>= 4.22.0)" \
    --depends "libadwaita-1-0 (>= 1.9.0)" \
    --depends "gir1.2-gtk-4.0" \
    --depends "gir1.2-adw-1" \
    --package "$DEB_OUTPUT" \
    -C "$STAGE" .

# RPM shared-library and GObject Introspection capabilities resolve the correct
# provider packages across Fedora and openSUSE (where typelibs are separate RPMs).
fpm -s dir -t rpm \
    --name futon \
    --version "$VERSION" \
    --iteration 1 \
    --architecture "$RPM_ARCH" \
    --license GPL-3.0-only \
    --vendor Futon \
    --maintainer "Futon Desktop maintainers" \
    --description "Futon manga and light novel reader for Linux" \
    --url "https://github.com/allen-s-projects-D/Futon-desktop" \
    --after-install "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    --after-remove "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    --depends "gtk4" \
    --depends "libadwaita" \
    --depends "libgtk-4.so.1()(64bit)" \
    --depends "libadwaita-1.so.0()(64bit)" \
    --depends "typelib(Gtk)" \
    --depends "typelib(Adw)" \
    --package "$RPM_OUTPUT" \
    -C "$STAGE" .

dpkg-deb --info "$DEB_OUTPUT" >/dev/null
rpm -qp --requires "$RPM_OUTPUT" > "$ROOT/build/rpm-requires-$VERSION.txt"
grep -F "libgtk-4.so.1()(64bit)" "$ROOT/build/rpm-requires-$VERSION.txt"
grep -F "libadwaita-1.so.0()(64bit)" "$ROOT/build/rpm-requires-$VERSION.txt"
printf 'Created %s\nCreated %s\n' "$DEB_OUTPUT" "$RPM_OUTPUT"
