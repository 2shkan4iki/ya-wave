#!/usr/bin/env bash
# Build the Desktop native audio shared library (native-audio-desktop) for Linux, Windows, or macOS.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=build-ffmpeg-common.sh
source "${SCRIPT_DIR}/build-ffmpeg-common.sh"

TARGET=""
USE_SYSTEM_FFMPEG=0
CLEAN=0

detect_host_target() {
    local os arch
    os="$(uname -s)"
    arch="$(uname -m)"
    case "${os}" in
        Linux)
            case "${arch}" in
                x86_64|amd64) echo "linux-x86_64" ;;
                aarch64|arm64) echo "linux-arm64" ;;
                *)
                    echo "Error: unsupported Linux architecture '${arch}'." >&2
                    return 1
                    ;;
            esac
            ;;
        Darwin)
            case "${arch}" in
                arm64|aarch64) echo "macos-arm64" ;;
                x86_64|amd64) echo "macos-x86_64" ;;
                *)
                    echo "Error: unsupported macOS architecture '${arch}'." >&2
                    return 1
                    ;;
            esac
            ;;
        MINGW*|MSYS*|CYGWIN*)
            echo "windows-x86_64"
            ;;
        *)
            echo "Error: unsupported host OS '${os}'." >&2
            return 1
            ;;
    esac
}

resolve_java_home() {
    if [[ -n "${JAVA_HOME:-}" && -f "${JAVA_HOME}/include/jni.h" ]]; then
        echo "${JAVA_HOME}"
        return 0
    fi

    local detected=""
    if command -v java >/dev/null 2>&1; then
        detected="$(java -XshowSettings:properties -version 2>&1 \
            | awk -F'=' '/java\.home/ {gsub(/^[ \t]+|[ \t\r]+$/, "", $2); print $2; exit}')"
        if [[ -n "${detected}" && -f "${detected}/include/jni.h" ]]; then
            echo "${detected}"
            return 0
        fi
        if [[ -n "${detected}" && -f "${detected}/../include/jni.h" ]]; then
            (cd "${detected}/.." && pwd)
            return 0
        fi
    fi

    if [[ "$(uname -s)" == "Darwin" && -x /usr/libexec/java_home ]]; then
        detected="$(/usr/libexec/java_home 2>/dev/null || true)"
        if [[ -n "${detected}" && -f "${detected}/include/jni.h" ]]; then
            echo "${detected}"
            return 0
        fi
    fi

    return 1
}

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --target <target>      Target: linux-x86_64, linux-arm64, windows-x86_64,
                         macos-arm64, macos-x86_64 (default: auto-detected host)
  --use-system-ffmpeg    Link against system pkg-config FFmpeg instead of static FFmpeg 7.1.1
  --clean                Clean CMake build directory (and FFmpeg build if not using system FFmpeg)
  -h, --help             Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --target)
            if [[ $# -lt 2 ]]; then
                echo "Error: --target requires a value." >&2
                exit 1
            fi
            TARGET="$2"
            shift 2
            ;;
        --use-system-ffmpeg)
            USE_SYSTEM_FFMPEG=1
            shift
            ;;
        --clean)
            CLEAN=1
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "Error: unknown argument: $1" >&2
            usage >&2
            exit 1
            ;;
    esac
done

if [[ -z "${TARGET}" ]]; then
    TARGET="$(detect_host_target)"
fi

case "${TARGET}" in
    linux-x86_64|linux-arm64)
        LIB_NAME="libyawave_audio.so"
        ;;
    windows-x86_64)
        LIB_NAME="yawave_audio.dll"
        ;;
    macos-arm64|macos-x86_64)
        LIB_NAME="libyawave_audio.dylib"
        ;;
    *)
        echo "Error: unsupported desktop target '${TARGET}'." >&2
        exit 1
        ;;
esac

if ! RESOLVED_JAVA_HOME="$(resolve_java_home)"; then
    echo "Error: could not locate a JDK with include/jni.h. Please export JAVA_HOME." >&2
    exit 1
fi
if [[ "${TARGET}" == "windows-x86_64" ]] && command -v cygpath >/dev/null 2>&1; then
    RESOLVED_JAVA_HOME="$(cygpath -m "${RESOLVED_JAVA_HOME}")"
fi
export JAVA_HOME="${RESOLVED_JAVA_HOME}"
echo "Using JAVA_HOME: ${JAVA_HOME}"

"${SCRIPT_DIR}/fetch-miniaudio.sh"

CMAKE_EXTRA_ARGS=(
    -DCMAKE_BUILD_TYPE=Release
    "-DYAWAVE_MINIAUDIO_DIR=${REPO_ROOT}/third_party/miniaudio"
)

FFMPEG_ROOT=""
if [[ "${USE_SYSTEM_FFMPEG}" -eq 0 ]]; then
    ffmpeg_args=(--target "${TARGET}")
    if [[ "${CLEAN}" -eq 1 ]]; then
        ffmpeg_args+=(--clean)
    fi
    "${SCRIPT_DIR}/build-ffmpeg-desktop.sh" "${ffmpeg_args[@]}"
    FFMPEG_ROOT="${REPO_ROOT}/third_party/ffmpeg/desktop/${TARGET}"
    CMAKE_EXTRA_ARGS+=("-DYAWAVE_FFMPEG_ROOT=${FFMPEG_ROOT}")
    if [[ -f "${FFMPEG_ROOT}/.ffmpeg-version" ]] && grep -q '^zlib=disabled$' "${FFMPEG_ROOT}/.ffmpeg-version"; then
        CMAKE_EXTRA_ARGS+=(-DYAWAVE_FFMPEG_LINK_ZLIB=OFF)
    fi
else
    echo "Using system FFmpeg via pkg-config (--use-system-ffmpeg)."
fi

case "${TARGET}" in
    macos-arm64)
        CMAKE_EXTRA_ARGS+=(
            -DCMAKE_OSX_ARCHITECTURES=arm64
            -DCMAKE_OSX_DEPLOYMENT_TARGET=12.0
        )
        ;;
    macos-x86_64)
        CMAKE_EXTRA_ARGS+=(
            -DCMAKE_OSX_ARCHITECTURES=x86_64
            -DCMAKE_OSX_DEPLOYMENT_TARGET=12.0
        )
        ;;
    windows-x86_64)
        if [[ -z "${CMAKE_GENERATOR:-}" ]]; then
            if command -v ninja >/dev/null 2>&1; then
                CMAKE_EXTRA_ARGS+=(-G Ninja)
            elif command -v mingw32-make >/dev/null 2>&1; then
                CMAKE_EXTRA_ARGS+=(-G "MinGW Makefiles")
            fi
        fi
        ;;
esac

BUILD_DIR="${REPO_ROOT}/native-audio-desktop/build/${TARGET}"
INSTALL_DIR="${REPO_ROOT}/third_party/native-audio-desktop/${TARGET}"

if [[ "${CLEAN}" -eq 1 ]]; then
    rm -rf "${BUILD_DIR}"
fi

JOBS="$(yawave_cpu_count)"

echo "==> Configuring native-audio-desktop for ${TARGET}"
cmake -S "${REPO_ROOT}/native-audio-desktop" -B "${BUILD_DIR}" "${CMAKE_EXTRA_ARGS[@]}"

echo "==> Building native-audio-desktop for ${TARGET}"
cmake --build "${BUILD_DIR}" --config Release --parallel "${JOBS}"

BUILT_LIB=""
for candidate in \
    "${BUILD_DIR}/${LIB_NAME}" \
    "${BUILD_DIR}/Release/${LIB_NAME}"; do
    if [[ -f "${candidate}" ]]; then
        BUILT_LIB="${candidate}"
        break
    fi
done

if [[ -z "${BUILT_LIB}" ]]; then
    echo "Error: expected built library ${LIB_NAME} not found under ${BUILD_DIR}" >&2
    exit 1
fi

mkdir -p "${INSTALL_DIR}"
cp "${BUILT_LIB}" "${INSTALL_DIR}/${LIB_NAME}"

if [[ -n "${FFMPEG_ROOT}" && -f "${FFMPEG_ROOT}/COPYING.LGPLv2.1" ]]; then
    cp "${FFMPEG_ROOT}/COPYING.LGPLv2.1" "${INSTALL_DIR}/COPYING.LGPLv2.1"
else
    cat > "${INSTALL_DIR}/COPYING.LGPLv2.1" <<'EOF'
This development build links against the host system's FFmpeg libraries (LGPL v2.1+).
For distributable builds, run build-desktop-native.sh without --use-system-ffmpeg to bundle
the full LGPL v2.1 license text from FFmpeg 7.1.1.
EOF
fi

cat > "${INSTALL_DIR}/NOTICE.txt" <<EOF
YaWave Desktop Native Audio Library (${TARGET})

This component incorporates or links against the following third-party libraries:

1. FFmpeg (${FFMPEG_VERSION}, audio-only LGPL v2.1+ configuration)
   - License: GNU Lesser General Public License v2.1 or later (see COPYING.LGPLv2.1)
   - Website: https://ffmpeg.org/

2. miniaudio (v0.11.26)
   - License: Public Domain (Unlicense) or MIT-0
   - Website: https://miniaud.io/
EOF

echo ""
echo "Installed ${INSTALL_DIR}/${LIB_NAME}:"
ls -lh "${INSTALL_DIR}/${LIB_NAME}"
