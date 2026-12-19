#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
APP_ROOT="$ROOT/build/compose/binaries/main/app/kon"
STAGE="$ROOT/build/linux-package-stage"
DEB_DIR="$ROOT/build/compose/binaries/main/deb"
RPM_DIR="$ROOT/build/compose/binaries/main/rpm"
VERSION="${1:-10.0.0}"
RPM_VARIANT="${2:-fedora}"

case "$RPM_VARIANT" in
    fedora) RPM_ITERATION=1 ;;
    opensuse) RPM_ITERATION=1.opensuse ;;
    *) echo "Unsupported RPM variant: $RPM_VARIANT (expected fedora or opensuse)" >&2; exit 2 ;;
esac
[[ "$VERSION" =~ ^[0-9][0-9A-Za-z.+~:-]*$ ]] || { echo "Invalid package version: $VERSION" >&2; exit 2; }
[[ -x "$APP_ROOT/bin/kon" && -d "$APP_ROOT/lib/runtime" ]] || {
    echo "Missing self-contained Kon jpackage application image: $APP_ROOT" >&2
    exit 1
}
for tool in fpm dpkg-deb rpmbuild rpm; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Required packaging tool is missing: $tool" >&2; exit 1; }
done
case "$(uname -m)" in
    x86_64) DEB_ARCH=amd64; RPM_ARCH=x86_64 ;;
    aarch64|arm64) DEB_ARCH=arm64; RPM_ARCH=aarch64 ;;
    *) echo "Unsupported package architecture: $(uname -m)" >&2; exit 1 ;;
esac

rm -rf "$STAGE"
mkdir -p "$STAGE/opt/kon" "$STAGE/usr/bin" "$STAGE/usr/share/applications" \
    "$STAGE/usr/share/icons/hicolor/scalable/apps" "$STAGE/usr/share/icons/hicolor/256x256/apps" \
    "$STAGE/usr/share/metainfo" "$STAGE/usr/share/doc/kon"
cp -a "$APP_ROOT/." "$STAGE/opt/kon/"
# Legacy executable, systemd launcher and desktop ID forward to Kon after an upgrade.
ln -s kon "$STAGE/opt/kon/bin/futon"
ln -s /opt/kon "$STAGE/opt/futon"
ln -s /opt/kon/bin/kon "$STAGE/usr/bin/kon"
ln -s /opt/kon/bin/kon "$STAGE/usr/bin/futon"
install -m0644 "$ROOT/resources/linux/kon.desktop" "$STAGE/usr/share/applications/io.github.landwarderer.kon.desktop"
install -m0644 "$ROOT/resources/linux/futon.desktop" "$STAGE/usr/share/applications/io.github.landwarderer.futon.desktop"
install -m0644 "$ROOT/resources/linux/io.github.landwarderer.kon.svg" "$STAGE/usr/share/icons/hicolor/scalable/apps/io.github.landwarderer.kon.svg"
install -m0644 "$ROOT/resources/linux/kon.png" "$STAGE/usr/share/icons/hicolor/256x256/apps/io.github.landwarderer.kon.png"
install -m0644 "$ROOT/resources/linux/io.github.landwarderer.kon.metainfo.xml" "$STAGE/usr/share/metainfo/io.github.landwarderer.kon.metainfo.xml"
install -m0644 "$ROOT/LICENSE" "$STAGE/usr/share/doc/kon/copyright"

cat > "$STAGE/usr/share/doc/kon/update-desktop-database.sh" <<'HOOK'
#!/bin/sh
set -eu
if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database -q /usr/share/applications || true; fi
if command -v gtk-update-icon-cache >/dev/null 2>&1; then gtk-update-icon-cache -qtf /usr/share/icons/hicolor || true; fi
exit 0
HOOK
chmod 0755 "$STAGE/usr/share/doc/kon/update-desktop-database.sh"
mkdir -p "$DEB_DIR" "$RPM_DIR"
DEB_OUTPUT="$DEB_DIR/kon_${VERSION}_${DEB_ARCH}.deb"
RPM_OUTPUT="$RPM_DIR/kon-${VERSION}-${RPM_ITERATION}.${RPM_ARCH}.rpm"
rm -f "$RPM_OUTPUT"
if [[ "$RPM_VARIANT" == "fedora" ]]; then rm -f "$DEB_OUTPUT"; fi

if [[ "$RPM_VARIANT" == "fedora" ]]; then
    fpm -s dir -t deb --name kon --version "$VERSION" --iteration 1 --architecture "$DEB_ARCH" \
        --license GPL-3.0-only --vendor "Kon Project" --maintainer "Kon Desktop maintainers" \
        --description "Kon Linux-native manga and light novel reader" \
        --url "https://github.com/allen-s-projects-D/Futon-desktop" \
        --replaces futon --conflicts futon --provides futon \
        --after-install "$STAGE/usr/share/doc/kon/update-desktop-database.sh" \
        --after-remove "$STAGE/usr/share/doc/kon/update-desktop-database.sh" \
        --depends "libgtk-4-1 (>= 4.22.0)" --depends "libadwaita-1-0 (>= 1.9.0)" \
        --depends "gir1.2-gtk-4.0" --depends "gir1.2-adw-1" \
        --package "$DEB_OUTPUT" -C "$STAGE" .
fi
RPM_DEPENDENCIES=(--depends "libgtk-4.so.1()(64bit)" --depends "libadwaita-1.so.0()(64bit)")
if [[ "$RPM_VARIANT" == "fedora" ]]; then
    RPM_DEPENDENCIES+=(--depends "gtk4 >= 4.22.0" --depends "libadwaita >= 1.9.0")
else
    RPM_DEPENDENCIES+=(--depends "libgtk-4-1 >= 4.22.0" --depends "libadwaita-1-0 >= 1.9.0" \
        --depends "typelib-1_0-Gtk-4_0" --depends "typelib-1_0-Adw-1")
fi
fpm -s dir -t rpm --name kon --version "$VERSION" --iteration "$RPM_ITERATION" --architecture "$RPM_ARCH" \
    --license GPL-3.0-only --vendor "Kon Project" --maintainer "Kon Desktop maintainers" \
    --description "Kon Linux-native manga and light novel reader" \
    --url "https://github.com/allen-s-projects-D/Futon-desktop" \
    --replaces futon --conflicts futon --provides futon \
    --after-install "$STAGE/usr/share/doc/kon/update-desktop-database.sh" \
    --after-remove "$STAGE/usr/share/doc/kon/update-desktop-database.sh" \
    "${RPM_DEPENDENCIES[@]}" --package "$RPM_OUTPUT" -C "$STAGE" .
if [[ "$RPM_VARIANT" == "fedora" ]]; then dpkg-deb --info "$DEB_OUTPUT" >/dev/null; fi
rpm -qp --requires "$RPM_OUTPUT" > "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
grep -F "libgtk-4.so.1()(64bit)" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
grep -F "libadwaita-1.so.0()(64bit)" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
if [[ "$RPM_VARIANT" == "fedora" ]]; then
    grep -F "gtk4" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
    grep -F "libadwaita" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
else
    grep -F "typelib-1_0-Gtk-4_0" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
    grep -F "typelib-1_0-Adw-1" "$ROOT/build/rpm-requires-$VERSION-$RPM_VARIANT.txt"
fi
printf 'Created %s\nCreated %s (%s RPM variant)\n' "$DEB_OUTPUT" "$RPM_OUTPUT" "$RPM_VARIANT"
