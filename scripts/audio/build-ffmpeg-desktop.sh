#!/usr/bin/env bash
# Build reproducible LGPL audio-only FFmpeg 7.1.1 static libraries for Desktop targets.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=build-ffmpeg-common.sh
source "${SCRIPT_DIR}/build-ffmpeg-common.sh"

OUT_ROOT="${YAWAVE_FFMPEG_DESKTOP_OUT:-${REPO_ROOT}/third_party/ffmpeg/desktop}"
WORK_DIR="${YAWAVE_FFMPEG_WORK_DIR:-${REPO_ROOT}/third_party/ffmpeg/.work}"
TARGET=""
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

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --target <target>   Target triple: linux-x86_64, linux-arm64, windows-x86_64,
                      macos-arm64, macos-x86_64 (default: auto-detected host)
  --clean             Remove previous build outputs for this target before building
  -h, --help          Show this help message

Environment variables:
  YAWAVE_FFMPEG_DESKTOP_OUT   Output root (default: <repo>/third_party/ffmpeg/desktop)
  YAWAVE_FFMPEG_WORK_DIR      Download/build scratch dir
  YAWAVE_FFMPEG_CACHE         Persistent cache root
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
    linux-x86_64|linux-arm64|windows-x86_64|macos-arm64|macos-x86_64)
        ;;
    *)
        echo "Error: unsupported desktop target '${TARGET}'." >&2
        echo "Supported: linux-x86_64, linux-arm64, windows-x86_64, macos-arm64, macos-x86_64" >&2
        exit 1
        ;;
esac

if [[ -n "${YAWAVE_FFMPEG_CACHE:-}" ]]; then
    CACHE_ROOT="${YAWAVE_FFMPEG_CACHE}"
elif [[ "$(uname -s)" == "Darwin" ]]; then
    CACHE_ROOT="${HOME}/Library/Caches/YaWave/ffmpeg"
else
    CACHE_ROOT="${HOME}/.cache/yawave/ffmpeg"
fi

COMMON_SHA256="$(yawave_sha256_file "${SCRIPT_DIR}/build-ffmpeg-common.sh")"
SCRIPT_SHA256="$(yawave_sha256_file "${SCRIPT_DIR}/build-ffmpeg-desktop.sh")"
CACHE_HASH="${COMMON_SHA256:0:12}"
CACHE_DIR="${CACHE_ROOT}/v${FFMPEG_VERSION}-${CACHE_HASH}/${TARGET}"
OUT_DIR="${OUT_ROOT}/${TARGET}"

desktop_outputs_present() {
    local dir="$1"
    local lib
    if [[ ! -d "${dir}/include" || ! -f "${dir}/COPYING.LGPLv2.1" || ! -f "${dir}/.ffmpeg-version" ]]; then
        return 1
    fi
    for lib in libavformat.a libavcodec.a libswresample.a libavutil.a; do
        if [[ ! -f "${dir}/lib/${lib}" ]]; then
            return 1
        fi
    done
    return 0
}

print_sizes() {
    echo ""
    echo "Installed Desktop FFmpeg libraries (${OUT_DIR}):"
    du -h "${OUT_DIR}/lib/libavformat.a" \
          "${OUT_DIR}/lib/libavcodec.a" \
          "${OUT_DIR}/lib/libswresample.a" \
          "${OUT_DIR}/lib/libavutil.a" \
        | sed 's/^/  /'
}

probe_mingw_zlib() {
    local cc_bin="${CC:-gcc}"
    local tmp_dir
    tmp_dir="$(mktemp -d)"
    cat > "${tmp_dir}/zlib_test.c" <<'EOF'
#include <zlib.h>
int main(void) {
    return zlibVersion() == 0;
}
EOF
    if "${cc_bin}" "${tmp_dir}/zlib_test.c" -lz -o "${tmp_dir}/zlib_test.exe" >/dev/null 2>&1; then
        rm -rf "${tmp_dir}"
        return 0
    fi
    rm -rf "${tmp_dir}"
    return 1
}

ZLIB_STATE="enabled"
TARGET_EXTRA_FLAGS=()
EXTRA_CFLAGS=""
EXTRA_LDFLAGS=""

case "${TARGET}" in
    linux-x86_64)
        TARGET_EXTRA_FLAGS=(--target-os=linux --arch=x86_64 --disable-x86asm)
        EXTRA_CFLAGS="-fPIC -O2"
        ;;
    linux-arm64)
        TARGET_EXTRA_FLAGS=(--target-os=linux --arch=aarch64 --enable-neon)
        EXTRA_CFLAGS="-fPIC -O2"
        ;;
    windows-x86_64)
        TARGET_EXTRA_FLAGS=(--target-os=mingw32 --arch=x86_64 --disable-x86asm)
        EXTRA_CFLAGS="-O2"
        if ! probe_mingw_zlib; then
            echo "Notice: zlib headers/library not found in MinGW toolchain; building FFmpeg with --disable-zlib."
            TARGET_EXTRA_FLAGS+=(--disable-zlib)
            ZLIB_STATE="disabled"
        fi
        ;;
    macos-arm64)
        TARGET_EXTRA_FLAGS=(--target-os=darwin --arch=arm64 --enable-neon)
        if [[ "$(uname -m)" != "arm64" && "$(uname -m)" != "aarch64" ]]; then
            TARGET_EXTRA_FLAGS+=(--enable-cross-compile)
        fi
        EXTRA_CFLAGS="-arch arm64 -mmacosx-version-min=12.0 -fPIC -O2"
        EXTRA_LDFLAGS="-arch arm64 -mmacosx-version-min=12.0"
        ;;
    macos-x86_64)
        TARGET_EXTRA_FLAGS=(--target-os=darwin --arch=x86_64 --disable-x86asm)
        if [[ "$(uname -m)" != "x86_64" ]]; then
            TARGET_EXTRA_FLAGS+=(--enable-cross-compile)
        fi
        EXTRA_CFLAGS="-arch x86_64 -mmacosx-version-min=12.0 -fPIC -O2"
        EXTRA_LDFLAGS="-arch x86_64 -mmacosx-version-min=12.0"
        ;;
esac

EXPECTED_MARKER="$(cat <<EOF
version=${FFMPEG_VERSION}
sha256=${FFMPEG_SHA256}
target=${TARGET}
zlib=${ZLIB_STATE}
common_sha256=${COMMON_SHA256}
script_sha256=${SCRIPT_SHA256}
EOF
)"

if [[ "${CLEAN}" -eq 1 ]]; then
    echo "Cleaning previous Desktop FFmpeg outputs for ${TARGET}..."
    rm -rf "${OUT_DIR}" "${WORK_DIR}/build/desktop-${TARGET}"
fi

if [[ "${CLEAN}" -eq 0 && -f "${OUT_DIR}/.ffmpeg-version" ]]; then
    if [[ "$(cat "${OUT_DIR}/.ffmpeg-version")" == "${EXPECTED_MARKER}" ]] && desktop_outputs_present "${OUT_DIR}"; then
        echo "FFmpeg ${FFMPEG_VERSION} for ${TARGET} is already up to date."
        print_sizes
        exit 0
    fi
fi

if [[ "${CLEAN}" -eq 0 && -f "${CACHE_DIR}/.ffmpeg-version" ]]; then
    if [[ "$(cat "${CACHE_DIR}/.ffmpeg-version")" == "${EXPECTED_MARKER}" ]] && desktop_outputs_present "${CACHE_DIR}"; then
        echo "Restoring cached FFmpeg ${FFMPEG_VERSION} for ${TARGET} from ${CACHE_DIR}"
        rm -rf "${OUT_DIR}"
        mkdir -p "${OUT_DIR}"
        cp -R "${CACHE_DIR}/." "${OUT_DIR}/"
        print_sizes
        exit 0
    fi
fi

yawave_fetch_ffmpeg_source "${WORK_DIR}"
SRC_DIR="${WORK_DIR}/src/ffmpeg-${FFMPEG_VERSION}"
BUILD_DIR="${WORK_DIR}/build/desktop-${TARGET}"
JOBS="$(yawave_cpu_count)"

echo ""
echo "==> Building FFmpeg ${FFMPEG_VERSION} for Desktop target ${TARGET}"
rm -rf "${BUILD_DIR}" "${OUT_DIR}"
mkdir -p "${BUILD_DIR}" "${OUT_DIR}"

(
    cd "${BUILD_DIR}"
    ldflags_arg=()
    if [[ -n "${EXTRA_LDFLAGS}" ]]; then
        ldflags_arg=(--extra-ldflags="${EXTRA_LDFLAGS}")
    fi
    "${SRC_DIR}/configure" \
        --prefix="${OUT_DIR}" \
        "${YAWAVE_FFMPEG_COMMON_FLAGS[@]}" \
        "${TARGET_EXTRA_FLAGS[@]}" \
        --extra-cflags="${EXTRA_CFLAGS}" \
        ${ldflags_arg[@]+"${ldflags_arg[@]}"}
    make -j"${JOBS}"
    make install
)

cp "${SRC_DIR}/COPYING.LGPLv2.1" "${OUT_DIR}/COPYING.LGPLv2.1"
printf '%s\n' "${EXPECTED_MARKER}" > "${OUT_DIR}/.ffmpeg-version"

if ! desktop_outputs_present "${OUT_DIR}"; then
    echo "Error: one or more expected Desktop FFmpeg static libraries are missing in ${OUT_DIR}." >&2
    exit 1
fi

rm -rf "${CACHE_DIR}"
mkdir -p "${CACHE_DIR}"
cp -R "${OUT_DIR}/." "${CACHE_DIR}/"

print_sizes
echo "Done. Cached in ${CACHE_DIR}"
