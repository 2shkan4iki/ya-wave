#include <unistd.h>

#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <thread>
#include <vector>

#include "deck.h"

namespace fs = std::filesystem;

namespace {

bool run_ffmpeg(const std::string& args) {
    const std::string cmd = "/usr/bin/ffmpeg -y -hide_banner -loglevel error " + args;
    return std::system(cmd.c_str()) == 0;
}

double estimate_freq_hz(const std::vector<float>& interleaved, size_t start_f, size_t end_f, double sr) {
    int crossings = 0;
    size_t first = 0;
    size_t last = 0;
    for (size_t i = start_f + 1; i < end_f; ++i) {
        if (interleaved[(i - 1) * 2] <= 0.0f && interleaved[i * 2] > 0.0f) {
            if (crossings == 0) first = i;
            last = i;
            ++crossings;
        }
    }
    if (crossings < 2 || last <= first) return 0.0;
    return (static_cast<double>(crossings - 1) / static_cast<double>(last - first)) * sr;
}

bool wait_for_ready(yw::Deck& deck, int timeout_ms = 5000) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout_ms);
    while (std::chrono::steady_clock::now() < deadline) {
        const yw::DeckState st = deck.state();
        if (st == yw::DeckState::Ready) return true;
        if (st == yw::DeckState::Failed) {
            char err[256]{};
            deck.copy_error(err);
            std::fprintf(stderr, "Deck failed: %s\n", err);
            return false;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return false;
}

void verify_fixture(
    const std::string& path,
    const std::string& expected_codec,
    int64_t expected_dur_ms,
    double expected_freq_hz
) {
    yw::Deck deck;
    yw::DeckLoadSpec spec;
    spec.url = path;
    spec.expect_flac = (expected_codec == "flac");

    yw_http_callbacks_t empty_cb{};
    deck.open_async(spec, empty_cb, 48000);
    assert(wait_for_ready(deck));

    char codec[16]{};
    deck.copy_codec(codec);
    assert(std::string(codec) == expected_codec);

    const int64_t dur = deck.duration_ms();
    assert(std::abs(dur - expected_dur_ms) < 250);

    /* Read ~24000 frames (0.5s) */
    std::vector<float> pcm;
    pcm.reserve(24000 * 2);
    float block[1024 * 2];
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(3);
    while (pcm.size() < 24000 * 2 && std::chrono::steady_clock::now() < deadline) {
        if (deck.try_begin_rt_read()) {
            const size_t n = deck.ring().read_frames(block, 1024);
            deck.end_rt_read();
            if (n > 0) {
                pcm.insert(pcm.end(), block, block + n * 2);
            } else {
                std::this_thread::sleep_for(std::chrono::milliseconds(2));
            }
        }
    }
    assert(pcm.size() >= 20000 * 2);
    const double hz = estimate_freq_hz(pcm, 4000, pcm.size() / 2 - 1000, 48000.0);
    assert(std::abs(hz - expected_freq_hz) < 10.0);

    deck.close_and_join();
    std::printf("[PASS] fixture %-24s codec=%-6s dur=%lldms freq=%.1fHz\n",
                fs::path(path).filename().c_str(),
                codec,
                static_cast<long long>(dur),
                hz);
}

void verify_sample_accurate_start_and_seek(const std::string& dual_tone_path) {
    /* dual_tone_path: 0..1.5s = 220 Hz, 1.5..3.0s = 880 Hz */
    yw::Deck deck;
    yw::DeckLoadSpec spec;
    spec.url = "file://" + dual_tone_path;
    spec.start_position_sec = 1.6f;

    yw_http_callbacks_t empty_cb{};
    deck.open_async(spec, empty_cb, 48000);
    assert(wait_for_ready(deck));

    /* Read the VERY FIRST 16384 frames — must be 880 Hz immediately (zero 220 Hz leak!) */
    std::vector<float> pcm;
    float block[1024 * 2];
    while (pcm.size() < 16384 * 2) {
        if (deck.try_begin_rt_read()) {
            const size_t n = deck.ring().read_frames(block, 1024);
            deck.end_rt_read();
            if (n > 0) pcm.insert(pcm.end(), block, block + n * 2);
            else std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }
    const double hz_start = estimate_freq_hz(pcm, 100, 8000, 48000.0);
    assert(std::abs(hz_start - 880.0) < 15.0);

    /* Now seek back to 0.2s (220 Hz region) and verify! */
    deck.request_seek(0.2f);
    while (deck.seek_in_flight()) {
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(30));

    pcm.clear();
    while (pcm.size() < 16384 * 2) {
        if (deck.try_begin_rt_read()) {
            const size_t n = deck.ring().read_frames(block, 1024);
            deck.end_rt_read();
            if (n > 0) pcm.insert(pcm.end(), block, block + n * 2);
            else std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }
    const double hz_seek = estimate_freq_hz(pcm, 100, 8000, 48000.0);
    assert(std::abs(hz_seek - 220.0) < 15.0);

    deck.close_and_join();
    std::printf("[PASS] sample_accurate_start_and_seek (start@1.6s=%.1fHz, seek@0.2s=%.1fHz)\n",
                hz_start, hz_seek);
}

}  // namespace

int main() {
    const fs::path tmp = fs::temp_directory_path() / ("yawave_deck_test_" + std::to_string(::getpid()));
    fs::create_directories(tmp);

    const std::string wav = (tmp / "tone.wav").string();
    const std::string flac = (tmp / "tone.flac").string();
    const std::string mp3 = (tmp / "tone.mp3").string();
    const std::string m4a_fast = (tmp / "tone_fast.m4a").string();
    const std::string m4a_moov = (tmp / "tone_moov_eof.m4a").string();
    const std::string ogg = (tmp / "tone.ogg").string();
    const std::string opus = (tmp / "tone.opus").string();
    const std::string noext_flac = (tmp / "stream_flac_noext").string();
    const std::string noext_mp3 = (tmp / "stream_mp3_noext").string();
    const std::string dual_tone = (tmp / "dual_tone.flac").string();

    assert(run_ffmpeg("-f lavfi -i sine=frequency=440:sample_rate=48000:duration=2 -ac 2 " + wav));
    assert(run_ffmpeg("-i " + wav + " -c:a flac " + flac));
    assert(run_ffmpeg("-i " + wav + " -c:a libmp3lame -b:a 192k " + mp3));
    assert(run_ffmpeg("-i " + wav + " -c:a aac -b:a 192k -movflags +faststart " + m4a_fast));
    assert(run_ffmpeg("-i " + wav + " -c:a aac -b:a 192k " + m4a_moov));
    assert(run_ffmpeg("-i " + wav + " -c:a libvorbis -q:a 4 " + ogg));
    assert(run_ffmpeg("-i " + wav + " -c:a libopus -b:a 128k " + opus));
    fs::copy_file(flac, noext_flac, fs::copy_options::overwrite_existing);
    fs::copy_file(mp3, noext_mp3, fs::copy_options::overwrite_existing);

    /* Dual-tone fixture: 0..1.5s = 220 Hz, 1.5..3.0s = 880 Hz */
    assert(run_ffmpeg(
        "-f lavfi -i sine=frequency=220:sample_rate=48000:duration=1.5 "
        "-f lavfi -i sine=frequency=880:sample_rate=48000:duration=1.5 "
        "-filter_complex \"[0:a][1:a]concat=n=2:v=0:a=1[out]\" -map \"[out]\" -ac 2 -c:a flac " + dual_tone
    ));

    verify_fixture(wav, "wav", 2000, 440.0);
    verify_fixture(flac, "flac", 2000, 440.0);
    verify_fixture(mp3, "mp3", 2000, 440.0);
    verify_fixture(m4a_fast, "aac", 2000, 440.0);
    verify_fixture(m4a_moov, "aac", 2000, 440.0);
    verify_fixture(ogg, "vorbis", 2000, 440.0);
    verify_fixture(opus, "opus", 2000, 440.0);
    verify_fixture(noext_flac, "flac", 2000, 440.0);
    verify_fixture(noext_mp3, "mp3", 2000, 440.0);
    verify_sample_accurate_start_and_seek(dual_tone);

    fs::remove_all(tmp);
    return 0;
}
