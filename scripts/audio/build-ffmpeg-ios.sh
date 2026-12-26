#!/usr/bin/env bash
# Build reproducible LGPL audio-only FFmpeg 7.1.1 static libraries / XCFramework for iOS.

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
DEVICE_ONLY="${YAWAVE_IOS_DEVICE_ONLY:-0}"
REQUESTED_SDK=""
CREATE_XCFRAMEWORK=1
CLEAN=0
MIN_IOS_VERSION="16.0"

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --sdk <sdk>        Build/restore only a single SDK slice (iphoneos or iphonesimulator)
  --no-xcframework   Skip assembling FFmpeg.xcframework (only populate <sdk>-arm64 slices)
  --device-only      Build only iphoneos arm64 slice (fast path for unsigned IPA CI builds)
  --clean            Remove previous iOS build outputs (and matching cache slices) before building
  -h, --help         Show this help message

Environment variables:
  YAWAVE_FFMPEG_IOS_OUT    Output directory (default: <repo>/third_party/ffmpeg/ios)
  YAWAVE_FFMPEG_IOS_CACHE  Persistent macOS cache root (default: ~/Library/Caches/YaWave/ffmpeg)
  YAWAVE_FFMPEG_WORK_DIR   Download/build scratch dir (default: <cache>/v<ver>-<hash>/.work)
  YAWAVE_IOS_DEVICE_ONLY   Set to 1 to build only iphoneos arm64
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --sdk)
            if [[ $# -lt 2 ]]; then
                echo "Error: --sdk requires an argument (iphoneos or iphonesimulator)." >&2
                usage >&2
                exit 1
            fi
            REQUESTED_SDK="$2"
            shift 2
            ;;
        --no-xcframework)
            CREATE_XCFRAMEWORK=0
            shift
            ;;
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

if [[ -n "${REQUESTED_SDK}" ]]; then
    case "${REQUESTED_SDK}" in
        iphoneos|iphonesimulator)
            SDK_LIST=("${REQUESTED_SDK}")
            SLICES_DESC="${REQUESTED_SDK}-arm64"
            ;;
        *)
            echo "Error: unsupported --sdk '${REQUESTED_SDK}' (expected iphoneos or iphonesimulator)." >&2
            exit 1
            ;;
    esac
elif [[ "${DEVICE_ONLY}" == "1" ]]; then
    SDK_LIST=(iphoneos)
    SLICES_DESC="iphoneos-arm64"
else
    SDK_LIST=(iphoneos iphonesimulator)
    SLICES_DESC="iphoneos-arm64 iphonesimulator-arm64"
fi

COMMON_SHA256="$(yawave_sha256_file "${SCRIPT_DIR}/build-ffmpeg-common.sh")"
CACHE_DIR="${YAWAVE_FFMPEG_IOS_CACHE:-${HOME}/Library/Caches/YaWave/ffmpeg}/v${FFMPEG_VERSION}-${COMMON_SHA256:0:12}"
WORK_DIR="${YAWAVE_FFMPEG_WORK_DIR:-${CACHE_DIR}/.work}"

XCFRAMEWORK_PATH="${OUT_DIR}/FFmpeg.xcframework"
LICENSE_OUT="${OUT_DIR}/COPYING.LGPLv2.1"
MARKER_FILE="${OUT_DIR}/.ffmpeg-version"
EXPECTED_MARKER="$(cat <<EOF
version=${FFMPEG_VERSION}
sha256=${FFMPEG_SHA256}
slices=${SLICES_DESC}
min_ios=${MIN_IOS_VERSION}
common_sha256=${COMMON_SHA256}
EOF
)"

slice_expected_marker() {
    local sdk="$1"
    cat <<EOF
version=${FFMPEG_VERSION}
sha256=${FFMPEG_SHA256}
sdk=${sdk}
arch=arm64
min_ios=${MIN_IOS_VERSION}
common_sha256=${COMMON_SHA256}
EOF
}

slice_is_valid() {
    local dir="$1"
    local expected="$2"
    [[ -f "${dir}/lib/libffmpeg_yawave.a" ]] \
        && [[ -f "${dir}/include/libavcodec/avcodec.h" ]] \
        && [[ -f "${dir}/.ffmpeg-slice-version" ]] \
        && [[ "$(cat "${dir}/.ffmpeg-slice-version")" == "${expected}" ]]
}

print_size() {
    if [[ -d "${XCFRAMEWORK_PATH}" ]]; then
        echo ""
        echo "Final FFmpeg XCFramework size:"
        du -sh "${XCFRAMEWORK_PATH}" | sed 's/^/  /'
    fi
}

if [[ "${CLEAN}" -eq 1 ]]; then
    echo "Cleaning previous iOS FFmpeg outputs in ${OUT_DIR}"
    rm -rf "${OUT_DIR}" "${WORK_DIR}/build/ios-"* "${WORK_DIR}/install/ios-"*
    for sdk in "${SDK_LIST[@]}"; do
        rm -rf "${CACHE_DIR}/${sdk}-arm64"
    done
fi

mkdir -p "${OUT_DIR}"

SOURCE_FETCHED=0
ANY_SLICE_UPDATED=0
SRC_DIR="${WORK_DIR}/src/ffmpeg-${FFMPEG_VERSION}"
JOBS=""

for sdk in "${SDK_LIST[@]}"; do
    slice_name="${sdk}-arm64"
    slice_out="${OUT_DIR}/${slice_name}"
    slice_cache="${CACHE_DIR}/${slice_name}"
    expected_slice_marker="$(slice_expected_marker "${sdk}")"

    # Fast path 1: repo output slice already up to date.
    if [[ "${CLEAN}" -eq 0 ]] && slice_is_valid "${slice_out}" "${expected_slice_marker}"; then
        echo "FFmpeg ${FFMPEG_VERSION} for iOS (${slice_name}) is already up to date."
        if [[ ! -f "${LICENSE_OUT}" && -f "${slice_out}/COPYING.LGPLv2.1" ]]; then
            cp "${slice_out}/COPYING.LGPLv2.1" "${LICENSE_OUT}"
        fi
        continue
    fi

    # Fast path 2: restore prebuilt slice from persistent macOS cache (survives rsync --delete).
    if [[ "${CLEAN}" -eq 0 ]] && slice_is_valid "${slice_cache}" "${expected_slice_marker}"; then
        echo "Restoring cached FFmpeg ${FFMPEG_VERSION} for iOS (${slice_name}) from ${slice_cache}"
        rm -rf "${slice_out}"
        cp -R "${slice_cache}" "${slice_out}"
        if [[ -f "${slice_out}/COPYING.LGPLv2.1" ]]; then
            cp "${slice_out}/COPYING.LGPLv2.1" "${LICENSE_OUT}"
        fi
        ANY_SLICE_UPDATED=1
        continue
    fi

    # Cache miss: compile slice and populate persistent cache.
    for req_cmd in xcrun libtool; do
        if ! command -v "${req_cmd}" >/dev/null 2>&1; then
            echo "Error: required macOS tool not found in PATH: ${req_cmd}" >&2
            exit 1
        fi
    done

    if [[ "${SOURCE_FETCHED}" -eq 0 ]]; then
        yawave_fetch_ffmpeg_source "${WORK_DIR}"
        JOBS="$(yawave_cpu_count)"
        SOURCE_FETCHED=1
    fi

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

    cc="$(env -u SDKROOT xcrun --sdk "${sdk}" --find clang)"
    sdk_path="$(env -u SDKROOT xcrun --sdk "${sdk}" --show-sdk-path)"
    ar_tool="$(env -u SDKROOT xcrun --sdk "${sdk}" --find ar)"
    ranlib_tool="$(env -u SDKROOT xcrun --sdk "${sdk}" --find ranlib)"
    strip_tool="$(env -u SDKROOT xcrun --sdk "${sdk}" --find strip)"
    nm_tool="$(env -u SDKROOT xcrun --sdk "${sdk}" --find nm)"
    host_cc="$(env -u SDKROOT xcrun --sdk macosx --find clang)"
    host_sdk_path="$(env -u SDKROOT xcrun --sdk macosx --show-sdk-path)"
    build_dir="${WORK_DIR}/build/ios-${slice_name}"
    prefix="${WORK_DIR}/install/ios-${slice_name}"
    merged_lib="${prefix}/lib/libffmpeg_yawave.a"

    echo ""
    echo "==> Building FFmpeg ${FFMPEG_VERSION} for iOS ${sdk} arm64 (min iOS ${MIN_IOS_VERSION})"
    rm -rf "${build_dir}" "${prefix}"
    mkdir -p "${build_dir}" "${prefix}"

    (
        # Scrub Xcode PhaseScriptExecution environment variables (notably SDKROOT=iphoneos)
        # so FFmpeg's host compiler probe compiles against the macOS SDK, not iPhoneOS.
        unset SDKROOT IPHONEOS_DEPLOYMENT_TARGET TVOS_DEPLOYMENT_TARGET \
              WATCHOS_DEPLOYMENT_TARGET XROS_DEPLOYMENT_TARGET MACOSX_DEPLOYMENT_TARGET \
              CC CXX LD AR AS RANLIB STRIP NM CFLAGS CXXFLAGS CPPFLAGS LDFLAGS \
              ARCHS PLATFORM_NAME EFFECTIVE_PLATFORM_NAME
        cd "${build_dir}"
        if ! "${SRC_DIR}/configure" \
            --prefix="${prefix}" \
            --target-os=darwin \
            --arch=arm64 \
            --enable-cross-compile \
            --cc="${cc}" \
            --as="${cc}" \
            --ar="${ar_tool}" \
            --ranlib="${ranlib_tool}" \
            --strip="${strip_tool}" \
            --nm="${nm_tool}" \
            --host-cc="${host_cc}" \
            --host-cflags="-isysroot ${host_sdk_path}" \
            --host-ldflags="-isysroot ${host_sdk_path}" \
            --sysroot="${sdk_path}" \
            --enable-neon \
            ${YAWAVE_FFMPEG_COMMON_FLAGS[@]+"${YAWAVE_FFMPEG_COMMON_FLAGS[@]}"} \
            --extra-cflags="-arch arm64 ${min_flag} -fPIC -O2" \
            --extra-ldflags="-arch arm64 ${min_flag}"; then
            echo "--- ffbuild/config.log (last 40 lines) ---" >&2
            tail -n 40 ffbuild/config.log >&2 || true
            exit 1
        fi
        make -j"${JOBS}"
        make install
    )

    echo "Merging static archives into ${merged_lib}"
    libtool -static -o "${merged_lib}" \
        "${prefix}/lib/libavformat.a" \
        "${prefix}/lib/libavcodec.a" \
        "${prefix}/lib/libswresample.a" \
        "${prefix}/lib/libavutil.a"

    cache_tmp="${slice_cache}.tmp.$$"
    mkdir -p "${CACHE_DIR}"
    rm -rf "${cache_tmp}" "${slice_cache}"
    mkdir -p "${cache_tmp}/lib"
    cp -R "${prefix}/include" "${cache_tmp}/include"
    cp "${merged_lib}" "${cache_tmp}/lib/libffmpeg_yawave.a"
    cp "${SRC_DIR}/COPYING.LGPLv2.1" "${cache_tmp}/COPYING.LGPLv2.1"
    printf '%s\n' "${expected_slice_marker}" > "${cache_tmp}/.ffmpeg-slice-version"
    mv "${cache_tmp}" "${slice_cache}"

    rm -rf "${slice_out}"
    cp -R "${slice_cache}" "${slice_out}"
    cp "${slice_out}/COPYING.LGPLv2.1" "${LICENSE_OUT}"
    ANY_SLICE_UPDATED=1
done

if [[ "${CREATE_XCFRAMEWORK}" -eq 0 ]]; then
    exit 0
fi

if [[ "${CLEAN}" -eq 0 && "${ANY_SLICE_UPDATED}" -eq 0 && -f "${MARKER_FILE}" && -d "${XCFRAMEWORK_PATH}" && -f "${LICENSE_OUT}" ]]; then
    if [[ "$(cat "${MARKER_FILE}")" == "${EXPECTED_MARKER}" ]]; then
        echo "FFmpeg ${FFMPEG_VERSION} XCFramework (${SLICES_DESC}) is already up to date."
        print_size
        exit 0
    fi
fi

if ! command -v xcodebuild >/dev/null 2>&1; then
    echo "Error: required macOS tool not found in PATH: xcodebuild" >&2
    exit 1
fi

XCFRAMEWORK_ARGS=()
for sdk in "${SDK_LIST[@]}"; do
    slice_out="${OUT_DIR}/${sdk}-arm64"
    XCFRAMEWORK_ARGS+=(-library "${slice_out}/lib/libffmpeg_yawave.a" -headers "${slice_out}/include")
done

echo ""
echo "==> Creating ${XCFRAMEWORK_PATH}"
rm -rf "${XCFRAMEWORK_PATH}"
xcodebuild -create-xcframework ${XCFRAMEWORK_ARGS[@]+"${XCFRAMEWORK_ARGS[@]}"} -output "${XCFRAMEWORK_PATH}"

printf '%s\n' "${EXPECTED_MARKER}" > "${MARKER_FILE}"

print_size
echo "Done. License copied to ${LICENSE_OUT}"
echo "Marker written to ${MARKER_FILE}"
