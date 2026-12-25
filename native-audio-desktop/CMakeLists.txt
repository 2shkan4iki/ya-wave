cmake_minimum_required(VERSION 3.20)
project(yawave_audio_desktop LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)

find_package(JNI REQUIRED)

set(YAWAVE_AUDIO_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(YAWAVE_AUDIO_ENABLE_SANITIZERS OFF CACHE BOOL "" FORCE)
add_subdirectory(../native-audio-core native-audio-core)

set(YAWAVE_MINIAUDIO_DIR
    "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/miniaudio"
    CACHE PATH "Path to directory containing miniaudio.h"
)

if(NOT EXISTS "${YAWAVE_MINIAUDIO_DIR}/miniaudio.h")
    message(FATAL_ERROR
        "miniaudio.h not found at '${YAWAVE_MINIAUDIO_DIR}/miniaudio.h'. "
        "Run scripts/audio/fetch-miniaudio.sh first."
    )
endif()

set(YAWAVE_MINIAUDIO_DEFINES
    MA_NO_DECODING
    MA_NO_ENCODING
    MA_NO_WAV
    MA_NO_FLAC
    MA_NO_MP3
    MA_NO_RESOURCE_MANAGER
    MA_NO_NODE_GRAPH
    MA_NO_ENGINE
    MA_NO_GENERATION
)

add_library(miniaudio_obj OBJECT
    src/miniaudio_impl.c
)

target_include_directories(miniaudio_obj PRIVATE
    "${YAWAVE_MINIAUDIO_DIR}"
)

target_compile_definitions(miniaudio_obj PRIVATE
    ${YAWAVE_MINIAUDIO_DEFINES}
)

if(MSVC)
    target_compile_options(miniaudio_obj PRIVATE /W0)
else()
    target_compile_options(miniaudio_obj PRIVATE -Wno-unused-function -Wno-unused-parameter)
endif()

add_library(yawave_audio SHARED
    src/desktop_audio_engine.cpp
    src/desktop_jni_bridge.cpp
    $<TARGET_OBJECTS:miniaudio_obj>
)

target_include_directories(yawave_audio PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/src"
    "${YAWAVE_MINIAUDIO_DIR}"
)

target_compile_definitions(yawave_audio PRIVATE
    ${YAWAVE_MINIAUDIO_DEFINES}
)

if(MSVC)
    target_compile_options(yawave_audio PRIVATE /W4 /wd4100)
    target_compile_definitions(yawave_audio PRIVATE
        _CRT_SECURE_NO_WARNINGS
        NOMINMAX
        WIN32_LEAN_AND_MEAN
    )
else()
    target_compile_options(yawave_audio PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        -Wno-unused-parameter
    )
endif()

if(WIN32)
    set_target_properties(yawave_audio PROPERTIES PREFIX "")
    target_link_libraries(yawave_audio PRIVATE
        yawave_audio_core
        JNI::JNI
        ole32
        ws2_32
        bcrypt
    )
    if(MINGW)
        target_link_options(yawave_audio PRIVATE
            -static-libgcc
            -static-libstdc++
        )
        set(YW_MINGW_STATIC_LIBS -lwinpthread)
        if(YAWAVE_FFMPEG_LINK_ZLIB)
            list(APPEND YW_MINGW_STATIC_LIBS -lz)
        endif()
        target_link_libraries(yawave_audio PRIVATE
            -Wl,-Bstatic
            ${YW_MINGW_STATIC_LIBS}
            -Wl,-Bdynamic
        )
    endif()
elseif(APPLE)
    target_link_libraries(yawave_audio PRIVATE
        yawave_audio_core
        JNI::JNI
        "-framework CoreAudio"
        "-framework AudioToolbox"
        "-framework CoreFoundation"
        z
    )
else()
    target_link_libraries(yawave_audio PRIVATE
        yawave_audio_core
        JNI::JNI
        dl
        pthread
        m
    )
    target_link_options(yawave_audio PRIVATE
        -Wl,--exclude-libs,ALL
    )
endif()
