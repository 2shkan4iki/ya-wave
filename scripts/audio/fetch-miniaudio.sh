#!/usr/bin/env bash
# Fetch and verify miniaudio single-header library for desktop native audio builds.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=build-ffmpeg-common.sh
source "${SCRIPT_DIR}/build-ffmpeg-common.sh"

MINIAUDIO_VERSION="0.11.26"
MINIAUDIO_URL="https://raw.githubusercontent.com/mackron/miniaudio/${MINIAUDIO_VERSION}/miniaudio.h"
MINIAUDIO_SHA256="6b376c7fbb1352ba1e0e432ab66069b335ea9405e45cb6c30b97ef0f3c9c3e0e"

if [[ -n "${YAWAVE_MINIAUDIO_CACHE:-}" ]]; then
    CACHE_DIR="${YAWAVE_MINIAUDIO_CACHE}"
elif [[ "$(uname -s)" == "Darwin" ]]; then
    CACHE_DIR="${HOME}/Library/Caches/YaWave/miniaudio"
else
    CACHE_DIR="${HOME}/.cache/yawave/miniaudio"
fi

OUT_DIR="${YAWAVE_MINIAUDIO_OUT:-${REPO_ROOT}/third_party/miniaudio}"
OUT_FILE="${OUT_DIR}/miniaudio.h"
CACHE_FILE="${CACHE_DIR}/miniaudio-${MINIAUDIO_VERSION}.h"
CLEAN=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --clean     Re-copy (and re-fetch if uncached) miniaudio.h
  -h, --help  Show this help message

Environment variables:
  YAWAVE_MINIAUDIO_CACHE  Persistent download cache directory
  YAWAVE_MINIAUDIO_OUT    Output directory (default: <repo>/third_party/miniaudio)
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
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

if [[ "${CLEAN}" -eq 0 && -f "${OUT_FILE}" ]]; then
    if yawave_verify_sha256 "${OUT_FILE}" "${MINIAUDIO_SHA256}" >/dev/null 2>&1; then
        echo "miniaudio ${MINIAUDIO_VERSION} is already up to date at ${OUT_FILE}"
        exit 0
    fi
fi

mkdir -p "${CACHE_DIR}" "${OUT_DIR}"

if [[ -f "${CACHE_FILE}" ]]; then
    if yawave_verify_sha256 "${CACHE_FILE}" "${MINIAUDIO_SHA256}" >/dev/null 2>&1; then
        echo "Using cached miniaudio ${MINIAUDIO_VERSION}: ${CACHE_FILE}"
    else
        echo "Cached miniaudio checksum mismatch; re-downloading..." >&2
        rm -f "${CACHE_FILE}"
    fi
fi

if [[ ! -f "${CACHE_FILE}" ]]; then
    tmp_file="${CACHE_FILE}.tmp.$$"
    rm -f "${tmp_file}"
    echo "Downloading miniaudio ${MINIAUDIO_VERSION} from ${MINIAUDIO_URL}"
    if command -v curl >/dev/null 2>&1; then
        curl -fSL --retry 3 --retry-delay 2 -o "${tmp_file}" "${MINIAUDIO_URL}"
    elif command -v wget >/dev/null 2>&1; then
        wget -O "${tmp_file}" "${MINIAUDIO_URL}"
    else
        echo "Error: neither curl nor wget found in PATH." >&2
        exit 1
    fi

    echo "Verifying miniaudio SHA-256..."
    if ! yawave_verify_sha256 "${tmp_file}" "${MINIAUDIO_SHA256}"; then
        rm -f "${tmp_file}"
        exit 1
    fi
    mv "${tmp_file}" "${CACHE_FILE}"
fi

cp "${CACHE_FILE}" "${OUT_FILE}"
echo "Installed miniaudio ${MINIAUDIO_VERSION} to ${OUT_FILE}"
