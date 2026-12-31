#!/usr/bin/env bash
set -euo pipefail

# Packages Compose Desktop Linux distributable into an x86_64 AppImage.
# Usage: ./packaging/linux/build-appimage.sh <dist_dir> <version> <output_dir>

DIST_DIR="${1:?Usage: $0 <dist_dir> <version> <output_dir>}"
VERSION="${2:?Usage: $0 <dist_dir> <version> <output_dir>}"
OUTPUT_DIR="${3:?Usage: $0 <dist_dir> <version> <output_dir>}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
ICON_SRC="$ROOT_DIR/desktopApp/src/main/resources/yawave-icon.png"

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

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

APPDIR="$WORK_DIR/YaWave.AppDir"
mkdir -p "$APPDIR/usr/lib/ya-wave" "$APPDIR/usr/share/icons/hicolor/256x256/apps" "$APPDIR/usr/share/applications" "$APPDIR/usr/share/metainfo"

cp -a "$DIST_DIR/." "$APPDIR/usr/lib/ya-wave/"
cp "$ICON_SRC" "$APPDIR/ya-wave.png"
cp "$ICON_SRC" "$APPDIR/.DirIcon"
cp "$ICON_SRC" "$APPDIR/usr/share/icons/hicolor/256x256/apps/ya-wave.png"

cat > "$APPDIR/ya-wave.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=YaWave
Comment=Cross-platform Yandex Music client
Exec=ya-wave %U
Icon=ya-wave
Categories=AudioVideo;Audio;Music;Player;
MimeType=x-scheme-handler/yandexmusic;x-scheme-handler/yawave-sync;
Terminal=false
StartupWMClass=com-yawave-app-MainKt
Actions=wave;likes;play-pause;next;

[Desktop Action wave]
Name=My Wave
Name[ru]=Моя волна
Exec=ya-wave --jump-wave

[Desktop Action likes]
Name=Liked Tracks
Name[ru]=Мне нравится
Exec=ya-wave --jump-likes

[Desktop Action play-pause]
Name=Play / Pause
Name[ru]=Пауза / Продолжить
Exec=ya-wave --jump-play-pause

[Desktop Action next]
Name=Next Track
Name[ru]=Следующий трек
Exec=ya-wave --jump-next
EOF
cp "$APPDIR/ya-wave.desktop" "$APPDIR/usr/share/applications/ya-wave.desktop"

RELEASE_DATE="$(date -u +%Y-%m-%d)"
cat > "$APPDIR/usr/share/metainfo/ya-wave.appdata.xml" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<component type="desktop-application">
  <id>io.github.kajitsy.YaWave</id>
  <name>YaWave</name>
  <summary>Cross-platform Yandex Music client</summary>
  <metadata_license>CC0-1.0</metadata_license>
  <project_license>MIT</project_license>
  <description>
    <p>YaWave is an unofficial cross-platform Yandex Music client with My Wave, lossless audio, DJ crossover mixing, synchronized lyrics, and offline downloads.</p>
  </description>
  <launchable type="desktop-id">ya-wave.desktop</launchable>
  <url type="homepage">https://github.com/2shkan4iki/ya-wave</url>
  <developer id="io.github.kajitsy">
    <name>YaWave</name>
  </developer>
  <content_rating type="oars-1.1" />
  <releases>
    <release version="$VERSION" date="$RELEASE_DATE" />
  </releases>
</component>
EOF

cat > "$APPDIR/AppRun" <<EOF
#!/usr/bin/env bash
set -euo pipefail
HERE="\$(dirname "\$(readlink -f "\$0")")"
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
  "\$HERE/usr/lib/ya-wave/bin/$APP_BIN" "\$@"
EOF
chmod +x "$APPDIR/AppRun"

if command -v appstreamcli >/dev/null 2>&1; then
  cp "$APPDIR/usr/share/metainfo/ya-wave.appdata.xml" "$WORK_DIR/io.github.kajitsy.YaWave.appdata.xml"
  appstreamcli validate --no-net "$WORK_DIR/io.github.kajitsy.YaWave.appdata.xml"
fi

APPIMAGETOOL_BIN="${APPIMAGETOOL:-}"
if [ -z "$APPIMAGETOOL_BIN" ]; then
  if command -v appimagetool >/dev/null 2>&1; then
    APPIMAGETOOL_BIN="$(command -v appimagetool)"
  else
    APPIMAGETOOL_VERSION="${APPIMAGETOOL_VERSION:-1.9.1}"
    APPIMAGETOOL_SHA256="${APPIMAGETOOL_SHA256:-ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0}"
    APPIMAGETOOL_BIN="$WORK_DIR/appimagetool-x86_64.AppImage"
    curl -fsSL -o "$APPIMAGETOOL_BIN" \
      "https://github.com/AppImage/appimagetool/releases/download/${APPIMAGETOOL_VERSION}/appimagetool-x86_64.AppImage"
    echo "${APPIMAGETOOL_SHA256}  ${APPIMAGETOOL_BIN}" | sha256sum -c -
    chmod +x "$APPIMAGETOOL_BIN"
  fi
fi

mkdir -p "$OUTPUT_DIR"
OUTPUT_DIR="$(cd "$OUTPUT_DIR" && pwd)"
OUT_FILE="$OUTPUT_DIR/ya-wave-${VERSION}-linux-x86_64.AppImage"

export ARCH="x86_64"
export APPIMAGE_EXTRACT_AND_RUN=1
"$APPIMAGETOOL_BIN" --no-appstream "$APPDIR" "$OUT_FILE"
chmod +x "$OUT_FILE"

echo "Built AppImage: $OUT_FILE"
ls -lh "$OUT_FILE"
