cmake_minimum_required(VERSION 3.20)
project(yawave_audio_core LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
    set(YAWAVE_AUDIO_IS_TOP_LEVEL ON)
else()
    set(YAWAVE_AUDIO_IS_TOP_LEVEL OFF)
endif()

option(YAWAVE_AUDIO_BUILD_TESTS "Build native-audio-core unit tests" ${YAWAVE_AUDIO_IS_TOP_LEVEL})
option(YAWAVE_AUDIO_ENABLE_SANITIZERS "Enable ASan + UBSan for tests" OFF)

set(YAWAVE_FFMPEG_ROOT "" CACHE PATH "Path to prebuilt static FFmpeg root (include/ and lib/)")

add_library(yawave_audio_core STATIC
    src/c_api.cpp
    src/engine.cpp
    src/deck.cpp
    src/io/file_stream.cpp
    src/io/paged_http_stream.cpp
    src/io/avio_bridge.cpp
    src/dsp/rate_processor.cpp
    src/dsp/dj_dsp.cpp
    src/dsp/eq_processor.cpp
    src/dsp/bass_tap.cpp
)

target_include_directories(yawave_audio_core
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
    PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/src
)

target_compile_options(yawave_audio_core PRIVATE
    -Wall
    -Wextra
    -Wpedantic
    -Wno-unused-parameter
)

find_package(Threads REQUIRED)
target_link_libraries(yawave_audio_core PUBLIC Threads::Threads)

if(YAWAVE_FFMPEG_ROOT)
    target_include_directories(yawave_audio_core PRIVATE "${YAWAVE_FFMPEG_ROOT}/include")
    target_link_libraries(yawave_audio_core PRIVATE
        "${YAWAVE_FFMPEG_ROOT}/lib/libavformat.a"
        "${YAWAVE_FFMPEG_ROOT}/lib/libavcodec.a"
        "${YAWAVE_FFMPEG_ROOT}/lib/libswresample.a"
        "${YAWAVE_FFMPEG_ROOT}/lib/libavutil.a"
    )
    if(UNIX AND NOT APPLE)
        target_link_libraries(yawave_audio_core PRIVATE z m)
    endif()
else()
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(FFMPEG REQUIRED IMPORTED_TARGET
        libavformat
        libavcodec
        libswresample
        libavutil
    )
    target_link_libraries(yawave_audio_core PRIVATE PkgConfig::FFMPEG)
endif()

if(YAWAVE_AUDIO_ENABLE_SANITIZERS)
    set(YW_SAN_FLAGS -fsanitize=address,undefined -fno-omit-frame-pointer -g)
    target_compile_options(yawave_audio_core PUBLIC ${YW_SAN_FLAGS})
    target_link_options(yawave_audio_core PUBLIC ${YW_SAN_FLAGS})
endif()

if(YAWAVE_AUDIO_BUILD_TESTS)
    enable_testing()

    set(YW_TESTS
        test_spsc_and_triple
        test_dsp_parity
        test_rate_processor
        test_paged_http_stream
        test_deck_ffmpeg
        test_engine_transitions
    )

    foreach(test_name IN LISTS YW_TESTS)
        add_executable(${test_name} tests/${test_name}.cpp)
        target_link_libraries(${test_name} PRIVATE yawave_audio_core)
        target_include_directories(${test_name} PRIVATE
            ${CMAKE_CURRENT_SOURCE_DIR}/include
            ${CMAKE_CURRENT_SOURCE_DIR}/src
        )
        target_compile_options(${test_name} PRIVATE -Wall -Wextra -Wpedantic)
        add_test(NAME ${test_name} COMMAND ${test_name})
    endforeach()
endif()
