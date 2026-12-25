#!/usr/bin/env bash
# Build reproducible LGPL audio-only FFmpeg 7.1.1 XCFramework for iOS.

set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "Error: $(basename "$0") must be run on macOS (detected: $(uname -s))." >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=build-ffmpeg-common.sh
source "${SCRIPT_DIR}/build-ffmpeg-common.sh"

OUT_DIR="${YAWAVE_FFMPEG_IOS_OUT:-${REPO_ROOT}/third_party/ffmpeg/ios}"
WORK_DIR="${YAWAVE_FFMPEG_WORK_DIR:-${REPO_ROOT}/third_party/ffmpeg/.work}"
DEVICE_ONLY="${YAWAVE_IOS_DEVICE_ONLY:-0}"
CLEAN=0
MIN_IOS_VERSION="16.0"

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --device-only   Build only iphoneos arm64 slice (fast path for unsigned IPA CI builds)
  --clean         Remove previous iOS build outputs before building
  -h, --help      Show this help message

Environment variables:
  YAWAVE_FFMPEG_IOS_OUT    Output directory (default: <repo>/third_party/ffmpeg/ios)
  YAWAVE_FFMPEG_WORK_DIR   Download/build scratch dir (default: <repo>/third_party/ffmpeg/.work)
  YAWAVE_IOS_DEVICE_ONLY   Set to 1 to build only iphoneos arm64
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --device-only)
            DEVICE_ONLY=1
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

if [[ "${DEVICE_ONLY}" == "1" ]]; then
    SDK_LIST=(iphoneos)
    SLICES_DESC="iphoneos-arm64"
else
    SDK_LIST=(iphoneos iphonesimulator)
    SLICES_DESC="iphoneos-arm64 iphonesimulator-arm64"
fi

XCFRAMEWORK_PATH="${OUT_DIR}/FFmpeg.xcframework"
LICENSE_OUT="${OUT_DIR}/COPYING.LGPLv2.1"
MARKER_FILE="${OUT_DIR}/.ffmpeg-version"
COMMON_SHA256="$(yawave_sha256_file "${SCRIPT_DIR}/build-ffmpeg-common.sh")"
EXPECTED_MARKER="$(cat <<EOF
version=${FFMPEG_VERSION}
sha256=${FFMPEG_SHA256}
slices=${SLICES_DESC}
min_ios=${MIN_IOS_VERSION}
common_sha256=${COMMON_SHA256}
EOF
)"

print_size() {
    echo ""
    echo "Final FFmpeg XCFramework size:"
    du -sh "${XCFRAMEWORK_PATH}" | sed 's/^/  /'
}

if [[ "${CLEAN}" -eq 1 ]]; then
    echo "Cleaning previous iOS FFmpeg outputs in ${OUT_DIR}"
    rm -rf "${OUT_DIR}" "${WORK_DIR}/build/ios-"* "${WORK_DIR}/install/ios-"*
fi

if [[ "${CLEAN}" -eq 0 && -f "${MARKER_FILE}" && -d "${XCFRAMEWORK_PATH}" && -f "${LICENSE_OUT}" ]]; then
    if [[ "$(cat "${MARKER_FILE}")" == "${EXPECTED_MARKER}" ]]; then
        echo "FFmpeg ${FFMPEG_VERSION} for iOS (${SLICES_DESC}) is already up to date."
        print_size
        exit 0
    fi
fi

for req_cmd in xcrun libtool xcodebuild; do
    if ! command -v "${req_cmd}" >/dev/null 2>&1; then
        echo "Error: required macOS tool not found in PATH: ${req_cmd}" >&2
        exit 1
    fi
done

yawave_fetch_ffmpeg_source "${WORK_DIR}"
SRC_DIR="${WORK_DIR}/src/ffmpeg-${FFMPEG_VERSION}"
JOBS="$(yawave_cpu_count)"

mkdir -p "${OUT_DIR}"

XCFRAMEWORK_ARGS=()

for sdk in "${SDK_LIST[@]}"; do
    case "${sdk}" in
        iphoneos)
            min_flag="-mios-version-min=${MIN_IOS_VERSION}"
            ;;
        iphonesimulator)
            min_flag="-mios-simulator-version-min=${MIN_IOS_VERSION}"
            ;;
        *)
            echo "Error: unsupported iOS SDK '${sdk}'." >&2
            exit 1
            ;;
    esac

    cc="$(xcrun --sdk "${sdk}" --find clang)"
    sdk_path="$(xcrun --sdk "${sdk}" --show-sdk-path)"
    build_dir="${WORK_DIR}/build/ios-${sdk}-arm64"
    prefix="${WORK_DIR}/install/ios-${sdk}-arm64"
    merged_lib="${prefix}/lib/libffmpeg_yawave.a"

    echo ""
    echo "==> Building FFmpeg ${FFMPEG_VERSION} for iOS ${sdk} arm64 (min iOS ${MIN_IOS_VERSION})"
    rm -rf "${build_dir}" "${prefix}"
    mkdir -p "${build_dir}" "${prefix}"

    (
        cd "${build_dir}"
        "${SRC_DIR}/configure" \
            --prefix="${prefix}" \
            --target-os=darwin \
            --arch=arm64 \
            --enable-cross-compile \
            --cc="${cc}" \
            --as="${cc}" \
            --sysroot="${sdk_path}" \
            --enable-neon \
            "${YAWAVE_FFMPEG_COMMON_FLAGS[@]}" \
            --extra-cflags="-arch arm64 ${min_flag} -fPIC -O2" \
            --extra-ldflags="-arch arm64 ${min_flag}"
        make -j"${JOBS}"
        make install
    )

    echo "Merging static archives into ${merged_lib}"
    libtool -static -o "${merged_lib}" \
        "${prefix}/lib/libavformat.a" \
        "${prefix}/lib/libavcodec.a" \
        "${prefix}/lib/libswresample.a" \
        "${prefix}/lib/libavutil.a"

    XCFRAMEWORK_ARGS+=(-library "${merged_lib}" -headers "${prefix}/include")
done

echo ""
echo "==> Creating ${XCFRAMEWORK_PATH}"
rm -rf "${XCFRAMEWORK_PATH}"
xcodebuild -create-xcframework "${XCFRAMEWORK_ARGS[@]}" -output "${XCFRAMEWORK_PATH}"

cp "${SRC_DIR}/COPYING.LGPLv2.1" "${LICENSE_OUT}"
printf '%s\n' "${EXPECTED_MARKER}" > "${MARKER_FILE}"

print_size
echo "Done. License copied to ${LICENSE_OUT}"
echo "Marker written to ${MARKER_FILE}"
