cmake_minimum_required(VERSION 3.22.1)
project(yawave_audio LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(YAWAVE_FFMPEG_ANDROID_DIR
    "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/ffmpeg/android"
    CACHE PATH "Directory containing per-ABI prebuilt Android static FFmpeg libraries"
)

set(YAWAVE_FFMPEG_ABI_DIR "${YAWAVE_FFMPEG_ANDROID_DIR}/${ANDROID_ABI}")
if(NOT EXISTS "${YAWAVE_FFMPEG_ABI_DIR}/lib/libavformat.a")
    message(FATAL_ERROR
        "Prebuilt Android FFmpeg libraries not found for ABI ${ANDROID_ABI} under ${YAWAVE_FFMPEG_ANDROID_DIR}. "
        "Run ./scripts/audio/build-ffmpeg-android.sh first."
    )
endif()

set(YAWAVE_FFMPEG_ROOT "${YAWAVE_FFMPEG_ABI_DIR}" CACHE PATH "" FORCE)
set(YAWAVE_AUDIO_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(YAWAVE_AUDIO_ENABLE_SANITIZERS OFF CACHE BOOL "" FORCE)

add_subdirectory(
    "${CMAKE_CURRENT_SOURCE_DIR}/../native-audio-core"
    "${CMAKE_CURRENT_BINARY_DIR}/native-audio-core"
)

find_package(oboe REQUIRED CONFIG)

add_library(yawave_audio SHARED
    src/main/cpp/android_audio_engine.cpp
    src/main/cpp/jni_bridge.cpp
)

target_include_directories(yawave_audio PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/src/main/cpp"
)

target_compile_options(yawave_audio PRIVATE
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_libraries(yawave_audio PRIVATE
    yawave_audio_core
    oboe::oboe
    log
    z
    m
)

target_link_options(yawave_audio PRIVATE
    # Hide symbols from static archives (FFmpeg, yawave_audio_core) so AArch64 NEON
    # PC-relative relocations (R_AARCH64_ADR_PREL_PG_HI21) against internal ff_*
    # tables bind locally in libyawave_audio.so and only JNI entry points are exported.
    "-Wl,--exclude-libs,ALL"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)
