#!/usr/bin/env bash
# Build reproducible LGPL audio-only FFmpeg 7.1.1 static libraries for Android.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

# shellcheck source=build-ffmpeg-common.sh
source "${SCRIPT_DIR}/build-ffmpeg-common.sh"

OUT_DIR="${YAWAVE_FFMPEG_ANDROID_OUT:-${REPO_ROOT}/third_party/ffmpeg/android}"
WORK_DIR="${YAWAVE_FFMPEG_WORK_DIR:-${REPO_ROOT}/third_party/ffmpeg/.work}"
ABIS="${YAWAVE_ANDROID_ABIS:-arm64-v8a armeabi-v7a x86_64}"
API="${YAWAVE_ANDROID_API:-26}"
CLEAN=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --abis "<list>"   Space-separated Android ABIs (default: "arm64-v8a armeabi-v7a x86_64")
  --api <level>     Android API level (default: 26)
  --clean           Remove previous Android build outputs before building
  -h, --help        Show this help message

Environment variables:
  YAWAVE_FFMPEG_ANDROID_OUT   Output directory (default: <repo>/third_party/ffmpeg/android)
  YAWAVE_FFMPEG_WORK_DIR      Download/build scratch dir (default: <repo>/third_party/ffmpeg/.work)
  YAWAVE_ANDROID_ABIS         Default ABI list
  YAWAVE_ANDROID_API          Default API level
  ANDROID_NDK_HOME / ANDROID_NDK_ROOT / ANDROID_NDK_LATEST_HOME / ANDROID_HOME / ANDROID_SDK_ROOT
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --abis)
            if [[ $# -lt 2 ]]; then
                echo "Error: --abis requires a value." >&2
                exit 1
            fi
            ABIS="$2"
            shift 2
            ;;
        --api)
            if [[ $# -lt 2 ]]; then
                echo "Error: --api requires a value." >&2
                exit 1
            fi
            API="$2"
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

if [[ ! "${API}" =~ ^[0-9]+$ ]] || [[ "${API}" -lt 21 ]]; then
    echo "Error: invalid Android API level '${API}' (expected integer >= 21)." >&2
    exit 1
fi

read -r -a ABI_LIST <<< "${ABIS//,/ }"
if [[ ${#ABI_LIST[@]} -eq 0 ]]; then
    echo "Error: --abis must specify at least one ABI." >&2
    exit 1
fi
NORMALIZED_ABIS="${ABI_LIST[*]}"

resolve_ndk() {
    local candidate=""
    for var_name in ANDROID_NDK_HOME ANDROID_NDK_ROOT ANDROID_NDK_LATEST_HOME; do
        candidate="${!var_name:-}"
        if [[ -n "${candidate}" && -d "${candidate}/toolchains/llvm/prebuilt" ]]; then
            echo "${candidate}"
            return 0
        fi
    done

    local sdk_root=""
    for sdk_var in ANDROID_HOME ANDROID_SDK_ROOT; do
        sdk_root="${!sdk_var:-}"
        if [[ -n "${sdk_root}" && -d "${sdk_root}/ndk" ]]; then
            candidate="$(find "${sdk_root}/ndk" -mindepth 1 -maxdepth 1 -type d -exec basename {} \; \
                | sort -t. -k1,1n -k2,2n -k3,3n -k4,4n \
                | tail -n 1)"
            if [[ -n "${candidate}" ]]; then
                candidate="${sdk_root}/ndk/${candidate}"
            fi
            if [[ -n "${candidate}" && -d "${candidate}/toolchains/llvm/prebuilt" ]]; then
                echo "${candidate}"
                return 0
            fi
        fi
    done

    return 1
}

resolve_llvm_prebuilt() {
    local ndk_dir="$1"
    local prebuilt_root="${ndk_dir}/toolchains/llvm/prebuilt"
    local host_os
    host_os="$(uname -s)"
    local preferred=""

    if [[ "${host_os}" == "Darwin" ]]; then
        for d in "${prebuilt_root}/darwin-arm64" "${prebuilt_root}/darwin-x86_64"; do
            if [[ -d "${d}" ]]; then
                preferred="${d}"
                break
            fi
        done
    elif [[ "${host_os}" == "Linux" ]]; then
        if [[ -d "${prebuilt_root}/linux-x86_64" ]]; then
            preferred="${prebuilt_root}/linux-x86_64"
        fi
    fi

    if [[ -z "${preferred}" ]]; then
        preferred="$(find "${prebuilt_root}" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
    fi

    if [[ -z "${preferred}" || ! -d "${preferred}/bin" ]]; then
        return 1
    fi
    echo "${preferred}"
}

print_sizes() {
    echo ""
    echo "Installed Android FFmpeg libraries (${OUT_DIR}):"
    local abi
    for abi in "${ABI_LIST[@]}"; do
        echo "  ${abi}:"
        du -h "${OUT_DIR}/${abi}/lib/libavformat.a" \
              "${OUT_DIR}/${abi}/lib/libavcodec.a" \
              "${OUT_DIR}/${abi}/lib/libswresample.a" \
              "${OUT_DIR}/${abi}/lib/libavutil.a" \
            | sed 's/^/    /'
    done
}

android_outputs_present() {
    local abi lib
    for abi in "${ABI_LIST[@]}"; do
        if [[ ! -d "${OUT_DIR}/${abi}/include" ]]; then
            return 1
        fi
        for lib in libavformat.a libavcodec.a libswresample.a libavutil.a; do
            if [[ ! -f "${OUT_DIR}/${abi}/lib/${lib}" ]]; then
                return 1
            fi
        done
    done
    return 0
}

COMMON_SHA256="$(yawave_sha256_file "${SCRIPT_DIR}/build-ffmpeg-common.sh")"
MARKER_FILE="${OUT_DIR}/.ffmpeg-version"
EXPECTED_MARKER="$(cat <<EOF
version=${FFMPEG_VERSION}
sha256=${FFMPEG_SHA256}
abis=${NORMALIZED_ABIS}
api=${API}
common_sha256=${COMMON_SHA256}
EOF
)"

if [[ "${CLEAN}" -eq 1 ]]; then
    echo "Cleaning previous Android FFmpeg outputs in ${OUT_DIR}"
    rm -rf "${OUT_DIR}" "${WORK_DIR}/build/android-"*
fi

if [[ "${CLEAN}" -eq 0 && -f "${MARKER_FILE}" ]]; then
    if [[ "$(cat "${MARKER_FILE}")" == "${EXPECTED_MARKER}" ]] && android_outputs_present; then
        echo "FFmpeg ${FFMPEG_VERSION} for Android (${NORMALIZED_ABIS}, API ${API}) is already up to date."
        print_sizes
        exit 0
    fi
fi

if ! NDK_DIR="$(resolve_ndk)"; then
    cat >&2 <<'EOF'
Error: Android NDK not found.

Set one of the following environment variables to your NDK directory:
  export ANDROID_NDK_HOME=/path/to/android-sdk/ndk/<version>
  export ANDROID_NDK_ROOT=/path/to/android-sdk/ndk/<version>
Or ensure ANDROID_HOME / ANDROID_SDK_ROOT points to an SDK containing ndk/<version>.
Example install command:
  sdkmanager "ndk;27.2.12479018"
EOF
    exit 1
fi

if ! LLVM_PREBUILT="$(resolve_llvm_prebuilt "${NDK_DIR}")"; then
    echo "Error: could not locate LLVM prebuilt toolchain under ${NDK_DIR}/toolchains/llvm/prebuilt" >&2
    exit 1
fi

TOOLCHAIN="${LLVM_PREBUILT}/bin"
SYSROOT="${LLVM_PREBUILT}/sysroot"

for tool in llvm-ar llvm-nm llvm-ranlib llvm-strip; do
    if [[ ! -x "${TOOLCHAIN}/${tool}" ]]; then
        echo "Error: required NDK tool not found: ${TOOLCHAIN}/${tool}" >&2
        exit 1
    fi
done

echo "Using Android NDK: ${NDK_DIR}"
echo "Using LLVM toolchain: ${TOOLCHAIN}"
echo "Target ABIs: ${NORMALIZED_ABIS} (API ${API})"

yawave_fetch_ffmpeg_source "${WORK_DIR}"
SRC_DIR="${WORK_DIR}/src/ffmpeg-${FFMPEG_VERSION}"
JOBS="$(yawave_cpu_count)"

mkdir -p "${OUT_DIR}"

for abi in "${ABI_LIST[@]}"; do
    abi_extra_flags=()
    abi_extra_cflags=""
    case "${abi}" in
        arm64-v8a)
            arch="aarch64"
            cpu="armv8-a"
            cc="${TOOLCHAIN}/aarch64-linux-android${API}-clang"
            abi_extra_flags=(--enable-neon)
            ;;
        armeabi-v7a)
            arch="arm"
            cpu="armv7-a"
            cc="${TOOLCHAIN}/armv7a-linux-androideabi${API}-clang"
            # --disable-asm avoids text relocations on 32-bit Android.
            abi_extra_flags=(--disable-asm)
            abi_extra_cflags="-march=armv7-a -mfloat-abi=softfp -mfpu=neon"
            ;;
        x86_64)
            arch="x86_64"
            cpu=""
            cc="${TOOLCHAIN}/x86_64-linux-android${API}-clang"
            # --disable-x86asm avoids requiring nasm/yasm on the build host.
            abi_extra_flags=(--disable-x86asm)
            ;;
        *)
            echo "Error: unsupported Android ABI '${abi}' (supported: arm64-v8a, armeabi-v7a, x86_64)." >&2
            exit 1
            ;;
    esac

    if [[ ! -x "${cc}" ]]; then
        echo "Error: NDK compiler not found for ABI ${abi} at API ${API}: ${cc}" >&2
        exit 1
    fi

    extra_cflags="-fPIC -O2${abi_extra_cflags:+ ${abi_extra_cflags}}"
    extra_ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
    build_dir="${WORK_DIR}/build/android-${abi}"
    prefix="${OUT_DIR}/${abi}"

    echo ""
    echo "==> Building FFmpeg ${FFMPEG_VERSION} for Android ${abi} (API ${API})"
    rm -rf "${build_dir}" "${prefix}"
    mkdir -p "${build_dir}" "${prefix}"

    (
        cd "${build_dir}"
        cpu_flag=()
        if [[ -n "${cpu}" ]]; then
            cpu_flag=(--cpu="${cpu}")
        fi
        "${SRC_DIR}/configure" \
            --prefix="${prefix}" \
            --target-os=android \
            --arch="${arch}" \
            ${cpu_flag[@]+"${cpu_flag[@]}"} \
            --enable-cross-compile \
            --sysroot="${SYSROOT}" \
            --cc="${cc}" \
            --as="${cc}" \
            --ar="${TOOLCHAIN}/llvm-ar" \
            --nm="${TOOLCHAIN}/llvm-nm" \
            --ranlib="${TOOLCHAIN}/llvm-ranlib" \
            --strip="${TOOLCHAIN}/llvm-strip" \
            "${YAWAVE_FFMPEG_COMMON_FLAGS[@]}" \
            ${abi_extra_flags[@]+"${abi_extra_flags[@]}"} \
            --extra-cflags="${extra_cflags}" \
            --extra-ldflags="${extra_ldflags}"
        make -j"${JOBS}"
        make install
    )
done

if ! android_outputs_present; then
    echo "Error: one or more expected Android FFmpeg static libraries are missing." >&2
    exit 1
fi

cp "${SRC_DIR}/COPYING.LGPLv2.1" "${OUT_DIR}/COPYING.LGPLv2.1"
printf '%s\n' "${EXPECTED_MARKER}" > "${MARKER_FILE}"
print_sizes
echo "Done. Marker written to ${MARKER_FILE}"
