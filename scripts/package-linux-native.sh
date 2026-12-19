#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
APP_ROOT="$ROOT/build/compose/binaries/main/app/futon"
STAGE="$ROOT/build/linux-package-stage"
DEB_DIR="$ROOT/build/compose/binaries/main/deb"
RPM_DIR="$ROOT/build/compose/binaries/main/rpm"
VERSION="${1:-10.0.0}"
RPM_VARIANT="${2:-fedora}"

case "$RPM_VARIANT" in
    fedora)
        RPM_ITERATION=1
        ;;
    opensuse)
        RPM_ITERATION=1.opensuse
        ;;
    *)
        echo "Unsupported RPM variant: $RPM_VARIANT (expected fedora or opensuse)" >&2
        exit 2
        ;;
esac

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
RPM_OUTPUT="$RPM_DIR/futon-${VERSION}-${RPM_ITERATION}.${RPM_ARCH}.rpm"
rm -f "$RPM_OUTPUT"
if [[ "$RPM_VARIANT" == "fedora" ]]; then
    rm -f "$DEB_OUTPUT"
fi

# Java-GI loads GTK/Adwaita through GObject Introspection; the typelib packages
# are required in addition to the GTK shared libraries.
if [[ "$RPM_VARIANT" == "fedora" ]]; then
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
fi

# Fedora contains the GTK and Adwaita typelibs inside the shared-library RPMs.
# openSUSE splits the introspection data into separately named typelib packages.
RPM_DEPENDENCIES=(
    --depends "libgtk-4.so.1()(64bit)"
    --depends "libadwaita-1.so.0()(64bit)"
)
if [[ "$RPM_VARIANT" == "fedora" ]]; then
    RPM_DEPENDENCIES+=(
        --depends "gtk4 >= 4.22.0"
        --depends "libadwaita >= 1.9.0"
    )
else
    RPM_DEPENDENCIES+=(
        --depends "libgtk-4-1 >= 4.22.0"
        --depends "libadwaita-1-0 >= 1.9.0"
        --depends "typelib-1_0-Gtk-4_0"
        --depends "typelib-1_0-Adw-1"
    )
fi

fpm -s dir -t rpm \
    --name futon \
    --version "$VERSION" \
    --iteration "$RPM_ITERATION" \
    --architecture "$RPM_ARCH" \
    --license GPL-3.0-only \
    --vendor Futon \
    --maintainer "Futon Desktop maintainers" \
    --description "Futon manga and light novel reader for Linux" \
    --url "https://github.com/allen-s-projects-D/Futon-desktop" \
    --after-install "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    --after-remove "$STAGE/usr/share/doc/futon/update-desktop-database.sh" \
    "${RPM_DEPENDENCIES[@]}" \
    --package "$RPM_OUTPUT" \
    -C "$STAGE" .

if [[ "$RPM_VARIANT" == "fedora" ]]; then
    dpkg-deb --info "$DEB_OUTPUT" >/dev/null
fi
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
