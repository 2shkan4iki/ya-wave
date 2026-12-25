#!/usr/bin/env bash
# Shared configuration and helpers for reproducible LGPL audio-only FFmpeg builds.
# shellcheck shell=bash

set -euo pipefail

# shellcheck disable=SC2034
FFMPEG_VERSION="7.1.1"
FFMPEG_TARBALL="ffmpeg-${FFMPEG_VERSION}.tar.xz"
# shellcheck disable=SC2034
FFMPEG_URL="https://ffmpeg.org/releases/${FFMPEG_TARBALL}"
# shellcheck disable=SC2034
FFMPEG_SHA256="733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1"

# Strictly LGPL v2.1+, audio-only, zero networking/TLS, zero video, zero hardware codecs.
# shellcheck disable=SC2034
YAWAVE_FFMPEG_COMMON_FLAGS=(
    --disable-gpl
    --disable-nonfree
    --disable-version3
    --disable-programs
    --disable-doc
    --disable-htmlpages
    --disable-manpages
    --disable-podpages
    --disable-txtpages
    --disable-network
    --disable-autodetect
    --disable-everything
    --disable-avdevice
    --disable-avfilter
    --disable-postproc
    --disable-swscale
    --disable-vulkan
    --disable-audiotoolbox
    --disable-videotoolbox
    --disable-coreimage
    --disable-appkit
    --disable-avfoundation
    --disable-securetransport
    --disable-mediacodec
    --disable-jni
    --disable-iconv
    --disable-bzlib
    --disable-lzma
    --enable-avformat
    --enable-avcodec
    --enable-swresample
    --enable-avutil
    --enable-zlib
    --enable-pic
    --enable-static
    --disable-shared
    --disable-symver
    --disable-debug
    --enable-decoder=mp3,mp3float,mp3adu,mp3adufloat,mp3on4,mp3on4float,aac,aac_fixed,aac_latm,flac,alac,opus,vorbis,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_f32le,pcm_u8
    --enable-demuxer=mov,mp3,flac,ogg,wav,aac,matroska,aiff
    --enable-parser=mpegaudio,aac,aac_latm,flac,opus,vorbis
    --enable-protocol=file
)

yawave_sha256_file() {
    local file="$1"
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "${file}" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "${file}" | awk '{print $1}'
    else
        echo "Error: neither sha256sum nor shasum found in PATH." >&2
        return 1
    fi
}

yawave_verify_sha256() {
    local file="$1"
    local expected="$2"
    local actual
    actual="$(yawave_sha256_file "${file}")"
    if [[ "${actual}" != "${expected}" ]]; then
        echo "Error: SHA-256 mismatch for ${file}" >&2
        echo "  expected: ${expected}" >&2
        echo "  actual:   ${actual}" >&2
        return 1
    fi
}

yawave_cpu_count() {
    if command -v nproc >/dev/null 2>&1; then
        nproc
    elif command -v sysctl >/dev/null 2>&1; then
        sysctl -n hw.ncpu
    else
        echo 4
    fi
}

yawave_fetch_ffmpeg_source() {
    local work_dir="$1"
    local downloads_dir="${work_dir}/downloads"
    local src_root="${work_dir}/src"
    local tarball_path="${downloads_dir}/${FFMPEG_TARBALL}"
    local tmp_tarball="${tarball_path}.tmp"
    local src_dir="${src_root}/ffmpeg-${FFMPEG_VERSION}"

    mkdir -p "${downloads_dir}" "${src_root}"

    if [[ -f "${tarball_path}" ]]; then
        echo "Verifying cached tarball: ${tarball_path}"
        yawave_verify_sha256 "${tarball_path}" "${FFMPEG_SHA256}"
    else
        echo "Downloading FFmpeg ${FFMPEG_VERSION} from ${FFMPEG_URL}"
        rm -f "${tmp_tarball}"
        if command -v curl >/dev/null 2>&1; then
            curl -fSL --retry 3 --retry-delay 2 -o "${tmp_tarball}" "${FFMPEG_URL}"
        elif command -v wget >/dev/null 2>&1; then
            wget -O "${tmp_tarball}" "${FFMPEG_URL}"
        else
            echo "Error: neither curl nor wget found in PATH." >&2
            return 1
        fi
        echo "Verifying downloaded tarball SHA-256..."
        if ! yawave_verify_sha256 "${tmp_tarball}" "${FFMPEG_SHA256}"; then
            rm -f "${tmp_tarball}"
            return 1
        fi
        mv "${tmp_tarball}" "${tarball_path}"
    fi

    if [[ -x "${src_dir}/configure" ]]; then
        echo "Reusing existing FFmpeg source tree: ${src_dir}"
    else
        echo "Extracting ${FFMPEG_TARBALL} into ${src_root}"
        rm -rf "${src_dir}"
        tar -xJf "${tarball_path}" -C "${src_root}"
        if [[ ! -x "${src_dir}/configure" ]]; then
            echo "Error: expected configure script not found at ${src_dir}/configure" >&2
            return 1
        fi
    fi
}
