#!/usr/bin/env bash
set -euo pipefail

usage() {
  echo "Usage: $0 --publish DIR --arch amd64|arm64 --version VERSION [--icon ICO_OR_PNG] [--output DIR]" >&2
  exit 2
}

PUBLISH=""
ARCH=""
VERSION=""
ICON=""
OUTPUT="."

while [[ $# -gt 0 ]]; do
  case "$1" in
    --publish) PUBLISH="$2"; shift 2 ;;
    --arch) ARCH="$2"; shift 2 ;;
    --version) VERSION="$2"; shift 2 ;;
    --icon) ICON="$2"; shift 2 ;;
    --output) OUTPUT="$2"; shift 2 ;;
    -h|--help) usage ;;
    *) usage ;;
  esac
done

[[ -n "$PUBLISH" && -n "$ARCH" && -n "$VERSION" ]] || usage
[[ -d "$PUBLISH" ]] || { echo "Publish directory not found: $PUBLISH" >&2; exit 1; }
[[ "$ARCH" == "amd64" || "$ARCH" == "arm64" ]] || { echo "Invalid architecture: $ARCH" >&2; exit 1; }

BINARY=""
for candidate in "$PUBLISH/NAI-Bridge" "$PUBLISH/NAI-Bridge.dll"; do
  if [[ -e "$candidate" ]]; then
    BINARY="$candidate"
    break
  fi
done
[[ -n "$BINARY" ]] || { echo "NAI-Bridge binary missing in $PUBLISH" >&2; exit 1; }

PKG_NAME="nai-bridge_${VERSION}_${ARCH}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
DEST="$WORK/$PKG_NAME"

mkdir -p \
  "$DEST/DEBIAN" \
  "$DEST/opt/nai-bridge" \
  "$DEST/usr/bin" \
  "$DEST/usr/share/applications" \
  "$DEST/usr/share/icons/hicolor/256x256/apps" \
  "$DEST/usr/share/pixmaps"

cp -a "$PUBLISH"/. "$DEST/opt/nai-bridge/"
if [[ -f "$DEST/opt/nai-bridge/NAI-Bridge" ]]; then
  chmod 755 "$DEST/opt/nai-bridge/NAI-Bridge"
fi

cat > "$DEST/usr/bin/nai-bridge" << 'EOF'
#!/bin/sh
cd /opt/nai-bridge || exit 1
exec /opt/nai-bridge/NAI-Bridge "$@"
EOF
chmod 755 "$DEST/usr/bin/nai-bridge"

install_icon() {
  local src="${1:-}"
  local dest="$DEST/usr/share/icons/hicolor/256x256/apps/nai-bridge.png"
  [[ -n "$src" && -f "$src" ]] || return 1

  case "$src" in
    *.png|*.PNG)
      cp "$src" "$dest"
      return 0
      ;;
  esac

  if command -v python3 >/dev/null 2>&1; then
    if python3 - "$src" "$dest" << 'PY'
import sys

src, dest = sys.argv[1], sys.argv[2]
try:
    from PIL import Image, IcoImagePlugin

    with open(src, "rb") as fh:
        ico = IcoImagePlugin.IcoFile(fh)
        largest = max(ico.sizes(), key=lambda size: size[0] * size[1])
        image = ico.getimage(largest).convert("RGBA")
    if image.size != (256, 256):
        image = image.resize((256, 256), Image.Resampling.LANCZOS)
    image.save(dest, "PNG")
except Exception as exc:
    print(f"icon conversion failed: {exc}", file=sys.stderr)
    sys.exit(1)
PY
    then
      return 0
    fi
  fi

  if command -v magick >/dev/null 2>&1; then
    magick "${src}[0]" -resize 256x256 "$dest" && return 0
  fi
  if command -v convert >/dev/null 2>&1; then
    convert "${src}[0]" -resize 256x256 "$dest" && return 0
  fi
  return 1
}

HAS_ICON=0
if install_icon "$ICON"; then
  cp "$DEST/usr/share/icons/hicolor/256x256/apps/nai-bridge.png" \
    "$DEST/usr/share/pixmaps/nai-bridge.png"
  HAS_ICON=1
else
  rm -rf "$DEST/usr/share/icons" "$DEST/usr/share/pixmaps"
fi

{
  cat << 'EOF'
[Desktop Entry]
Type=Application
Name=NAI Bridge
Comment=Client bureau NovelAI
Exec=nai-bridge
Terminal=false
Categories=Network;Graphics;
StartupNotify=true
StartupWMClass=NAI-Bridge
EOF
  if [[ "$HAS_ICON" -eq 1 ]]; then
    echo "Icon=nai-bridge"
  fi
} > "$DEST/usr/share/applications/nai-bridge.desktop"

SIZE="$(du -sk --exclude=DEBIAN "$DEST" | cut -f1)"

cat > "$DEST/DEBIAN/control" << EOF
Package: nai-bridge
Version: ${VERSION}
Section: net
Priority: optional
Architecture: ${ARCH}
Maintainer: Jfdedit3 <168921810+Jfdedit3@users.noreply.github.com>
Depends: libgtk-3-0 | libgtk-3-0t64, libwebkit2gtk-4.1-0 | libwebkit2gtk-4.1-0t64
Installed-Size: ${SIZE}
Homepage: https://github.com/Jfdedit3/Nai-bridge
Description: NAI Bridge for Linux
 Desktop client for NovelAI, packaged for Debian and Ubuntu, including
 arm64 environments such as Droi.
EOF

mkdir -p "$OUTPUT"
DEB="$(cd "$OUTPUT" && pwd)/${PKG_NAME}.deb"
dpkg-deb --root-owner-group --build "$DEST" "$DEB" >/dev/null
echo "Built $DEB"
dpkg-deb --info "$DEB"
echo "Contents:"
dpkg-deb --contents "$DEB"
