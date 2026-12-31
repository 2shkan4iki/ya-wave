#!/usr/bin/env bash
set -euo pipefail

# Packages Compose Desktop Linux distributable into an x86_64 Flatpak bundle.
# Usage: ./packaging/linux/build-flatpak.sh <dist_dir> <version> <output_dir>

DIST_DIR="${1:?Usage: $0 <dist_dir> <version> <output_dir>}"
VERSION="${2:?Usage: $0 <dist_dir> <version> <output_dir>}"
OUTPUT_DIR="${3:?Usage: $0 <dist_dir> <version> <output_dir>}"

APP_ID="io.github.kajitsy.YaWave"
FLATHUB_REPO="https://flathub.org/repo/flathub.flatpakrepo"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
ICON_SRC="$ROOT_DIR/desktopApp/src/main/resources/yawave-icon.png"

if [ ! -d "$DIST_DIR" ]; then
  echo "Distributable directory not found: $DIST_DIR" >&2
  exit 1
fi

if ! command -v flatpak >/dev/null 2>&1 || ! command -v flatpak-builder >/dev/null 2>&1; then
  echo "flatpak and flatpak-builder are required to build a Flatpak bundle." >&2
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

SRC_DIR="$WORK_DIR/src"
mkdir -p "$SRC_DIR/ya-wave"
cp -a "$DIST_DIR/." "$SRC_DIR/ya-wave/"
cp "$ICON_SRC" "$SRC_DIR/$APP_ID.png"

cat > "$SRC_DIR/ya-wave-launcher.sh" <<EOF
#!/usr/bin/env bash
set -euo pipefail
PULSE_APP_NAME="\$(printenv PULSE_PROP_application.name 2>/dev/null || true)"
PULSE_MEDIA_ROLE="\$(printenv PULSE_PROP_media.role 2>/dev/null || true)"
PULSE_ICON_NAME="\$(printenv PULSE_PROP_application.icon_name 2>/dev/null || true)"
exec env \\
  "PULSE_PROP_application.name=\${PULSE_APP_NAME:-YaWave}" \\
  "PULSE_PROP_media.role=\${PULSE_MEDIA_ROLE:-music}" \\
  "PULSE_PROP_application.icon_name=\${PULSE_ICON_NAME:-$APP_ID}" \\
  "MALLOC_ARENA_MAX=\${MALLOC_ARENA_MAX:-2}" \\
  "MALLOC_MMAP_THRESHOLD_=\${MALLOC_MMAP_THRESHOLD_:-131072}" \\
  "MALLOC_TRIM_THRESHOLD_=\${MALLOC_TRIM_THRESHOLD_:-131072}" \\
  "/app/lib/ya-wave/bin/$APP_BIN" "\$@"
EOF
chmod +x "$SRC_DIR/ya-wave-launcher.sh"

cat > "$SRC_DIR/$APP_ID.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=YaWave
Comment=Cross-platform Yandex Music client
Exec=ya-wave %U
Icon=$APP_ID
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

RELEASE_DATE="$(date -u +%Y-%m-%d)"
cat > "$SRC_DIR/$APP_ID.metainfo.xml" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<component type="desktop-application">
  <id>$APP_ID</id>
  <name>YaWave</name>
  <summary>Cross-platform Yandex Music client</summary>
  <metadata_license>CC0-1.0</metadata_license>
  <project_license>MIT</project_license>
  <description>
    <p>YaWave is an unofficial cross-platform Yandex Music client with My Wave, lossless audio, DJ crossover mixing, synchronized lyrics, and offline downloads.</p>
  </description>
  <launchable type="desktop-id">$APP_ID.desktop</launchable>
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

cat > "$WORK_DIR/$APP_ID.yml" <<EOF
app-id: $APP_ID
runtime: org.freedesktop.Platform
runtime-version: '26.08'
sdk: org.freedesktop.Sdk
command: ya-wave
finish-args:
  - --share=network
  - --share=ipc
  - --socket=x11
  - --socket=wayland
  - --socket=pulseaudio
  - --device=dri
  - --talk-name=org.freedesktop.Notifications
  - --talk-name=org.kde.StatusNotifierWatcher
  - --own-name=org.mpris.MediaPlayer2.YaWave
  - --filesystem=xdg-music
  - --filesystem=xdg-download
modules:
  - name: ya-wave
    buildsystem: simple
    sources:
      - type: dir
        path: src
    build-commands:
      - mkdir -p /app/lib /app/bin /app/share/icons/hicolor/256x256/apps /app/share/applications /app/share/metainfo
      - cp -a ya-wave /app/lib/ya-wave
      - install -Dm755 ya-wave-launcher.sh /app/bin/ya-wave
      - install -Dm644 $APP_ID.png /app/share/icons/hicolor/256x256/apps/$APP_ID.png
      - install -Dm644 $APP_ID.desktop /app/share/applications/$APP_ID.desktop
      - install -Dm644 $APP_ID.metainfo.xml /app/share/metainfo/$APP_ID.metainfo.xml
EOF

mkdir -p "$OUTPUT_DIR"
OUTPUT_DIR="$(cd "$OUTPUT_DIR" && pwd)"
OUT_FILE="$OUTPUT_DIR/ya-wave-${VERSION}-linux-x86_64.flatpak"

flatpak remote-add --user --if-not-exists flathub "$FLATHUB_REPO"
flatpak-builder --user --install-deps-from=flathub --force-clean \
  --repo="$WORK_DIR/repo" "$WORK_DIR/build" "$WORK_DIR/$APP_ID.yml"
flatpak build-bundle --runtime-repo="$FLATHUB_REPO" \
  "$WORK_DIR/repo" "$OUT_FILE" "$APP_ID"

echo "Built Flatpak: $OUT_FILE"
ls -lh "$OUT_FILE"
