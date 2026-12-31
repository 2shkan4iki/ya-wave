#!/usr/bin/env bash
set -euo pipefail

# Packages Compose Desktop Linux distributable into an Arch Linux .pkg.tar.zst package.
# Works on both Arch Linux and Ubuntu CI runners (requires tar + zstd).
# Usage: ./packaging/linux/build-arch-pkg.sh <dist_dir> <version> <output_dir>

DIST_DIR="${1:?Usage: $0 <dist_dir> <version> <output_dir>}"
VERSION="${2:?Usage: $0 <dist_dir> <version> <output_dir>}"
OUTPUT_DIR="${3:?Usage: $0 <dist_dir> <version> <output_dir>}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
ICON_SRC="$ROOT_DIR/desktopApp/src/main/resources/yawave-icon.png"
LICENSE_SRC="$ROOT_DIR/LICENSE"

if [ ! -d "$DIST_DIR" ]; then
  echo "Distributable directory not found: $DIST_DIR" >&2
  exit 1
fi

APP_BIN=""
for candidate in "$DIST_DIR/bin/YaWave" "$DIST_DIR/bin/ya-wave"; do
  if [ -x "$candidate" ]; then
    APP_BIN="$(basename "$candidate")"
    break
  fi
done

if [ -z "$APP_BIN" ]; then
  echo "Could not find YaWave launcher binary in $DIST_DIR/bin" >&2
  ls -la "$DIST_DIR/bin" || true
  exit 1
fi

# Arch pkgver cannot contain hyphens
ARCH_PKGVER="$(printf '%s' "$VERSION" | tr '-' '_')"
ARCH_PKGREL="1"
BUILD_DATE="$(date +%s)"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

PKG_ROOT="$WORK_DIR/pkgroot"
mkdir -p \
  "$PKG_ROOT/opt/ya-wave" \
  "$PKG_ROOT/usr/bin" \
  "$PKG_ROOT/usr/share/applications" \
  "$PKG_ROOT/usr/share/icons/hicolor/256x256/apps" \
  "$PKG_ROOT/usr/share/licenses/ya-wave"

cp -a "$DIST_DIR/." "$PKG_ROOT/opt/ya-wave/"
cat > "$PKG_ROOT/usr/bin/ya-wave" <<EOF
#!/usr/bin/env bash
set -euo pipefail
PULSE_APP_NAME="\$(printenv PULSE_PROP_application.name 2>/dev/null || true)"
PULSE_MEDIA_ROLE="\$(printenv PULSE_PROP_media.role 2>/dev/null || true)"
PULSE_ICON_NAME="\$(printenv PULSE_PROP_application.icon_name 2>/dev/null || true)"
exec env \\
  "PULSE_PROP_application.name=\${PULSE_APP_NAME:-YaWave}" \\
  "PULSE_PROP_media.role=\${PULSE_MEDIA_ROLE:-music}" \\
  "PULSE_PROP_application.icon_name=\${PULSE_ICON_NAME:-ya-wave}" \\
  "MALLOC_ARENA_MAX=\${MALLOC_ARENA_MAX:-2}" \\
  "MALLOC_MMAP_THRESHOLD_=\${MALLOC_MMAP_THRESHOLD_:-131072}" \\
  "MALLOC_TRIM_THRESHOLD_=\${MALLOC_TRIM_THRESHOLD_:-131072}" \\
  "/opt/ya-wave/bin/$APP_BIN" "\$@"
EOF
chmod +x "$PKG_ROOT/usr/bin/ya-wave"
cp "$ICON_SRC" "$PKG_ROOT/usr/share/icons/hicolor/256x256/apps/ya-wave.png"
if [ -f "$LICENSE_SRC" ]; then
  cp "$LICENSE_SRC" "$PKG_ROOT/usr/share/licenses/ya-wave/LICENSE"
fi

cat > "$PKG_ROOT/usr/share/applications/ya-wave.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=YaWave
Comment=Cross-platform Yandex Music client
Exec=/usr/bin/ya-wave %U
Icon=ya-wave
Categories=AudioVideo;Audio;Music;Player;
MimeType=x-scheme-handler/yandexmusic;x-scheme-handler/yawave-sync;
Terminal=false
StartupWMClass=com-yawave-app-MainKt
Actions=wave;likes;play-pause;next;

[Desktop Action wave]
Name=My Wave
Name[ru]=Моя волна
Exec=/usr/bin/ya-wave --jump-wave

[Desktop Action likes]
Name=Liked Tracks
Name[ru]=Мне нравится
Exec=/usr/bin/ya-wave --jump-likes

[Desktop Action play-pause]
Name=Play / Pause
Name[ru]=Пауза / Продолжить
Exec=/usr/bin/ya-wave --jump-play-pause

[Desktop Action next]
Name=Next Track
Name[ru]=Следующий трек
Exec=/usr/bin/ya-wave --jump-next
EOF

INSTALLED_SIZE="$(du -sb "$PKG_ROOT" | awk '{print $1}')"

cat > "$PKG_ROOT/.PKGINFO" <<EOF
pkgname = ya-wave
pkgbase = ya-wave
pkgver = ${ARCH_PKGVER}-${ARCH_PKGREL}
pkgdesc = Cross-platform Yandex Music client
url = https://github.com/2shkan4iki/ya-wave
builddate = ${BUILD_DATE}
packager = YaWave CI <noreply@github.com>
size = ${INSTALLED_SIZE}
arch = x86_64
license = MIT
EOF

mkdir -p "$OUTPUT_DIR"
OUTPUT_DIR="$(cd "$OUTPUT_DIR" && pwd)"
OUT_FILE="$OUTPUT_DIR/ya-wave-${VERSION}-linux-x86_64.pkg.tar.zst"

# Pack with GNU tar + zstd, placing .PKGINFO first as pacman expects
(
  cd "$PKG_ROOT"
  tar --owner=0 --group=0 -cf - .PKGINFO opt usr | zstd -19 -T0 -f -o "$OUT_FILE"
)

echo "Built Arch package: $OUT_FILE"
ls -lh "$OUT_FILE"
