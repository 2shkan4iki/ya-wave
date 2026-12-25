#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <vector>

#include "io/file_stream.h"
#include "yawave_audio.h"

namespace fs = std::filesystem;

namespace {

bool run_ffmpeg(const std::string& args) {
#ifdef _WIN32
    const std::string cmd = "ffmpeg -y -hide_banner -loglevel error " + args;
#else
    const std::string cmd = "/usr/bin/ffmpeg -y -hide_banner -loglevel error " + args;
#endif
    return std::system(cmd.c_str()) == 0;
}

struct CaptureState {
    std::vector<int16_t> samples;
    int32_t max_samples{-1};
    int32_t chunks{0};
};

bool capture_cb(void* user_data, const int16_t* samples, int32_t sample_count) {
    auto* st = static_cast<CaptureState*>(user_data);
    assert(samples != nullptr);
    assert(sample_count > 0);
    st->samples.insert(st->samples.end(), samples, samples + sample_count);
    ++st->chunks;
    if (st->max_samples > 0 && static_cast<int32_t>(st->samples.size()) >= st->max_samples) {
        return false; /* cancel early */
    }
    return true;
}

double compute_rms(const std::vector<int16_t>& pcm, size_t start, size_t end) {
    assert(end > start && end <= pcm.size());
    double sum_sq = 0.0;
    for (size_t i = start; i < end; ++i) {
        const double s = static_cast<double>(pcm[i]) / 32768.0;
        sum_sq += s * s;
    }
    return std::sqrt(sum_sq / static_cast<double>(end - start));
}

double estimate_freq_hz(const std::vector<int16_t>& pcm, size_t start, size_t end, double sr) {
    int crossings = 0;
    size_t first = 0;
    size_t last = 0;
    for (size_t i = start + 1; i < end; ++i) {
        if (pcm[i - 1] <= 0 && pcm[i] > 0) {
            if (crossings == 0) first = i;
            last = i;
            ++crossings;
        }
    }
    if (crossings < 2 || last <= first) return 0.0;
    return (static_cast<double>(crossings - 1) / static_cast<double>(last - first)) * sr;
}

void test_windows_and_posix_url_detection() {
    assert(yw::PosixFileStream::is_local_url("C:\\Music\\track.mp3"));
    assert(yw::PosixFileStream::is_local_url("C:/Music/track.mp3"));
    assert(yw::PosixFileStream::is_local_url("\\\\server\\share\\track.mp3"));
    assert(yw::PosixFileStream::is_local_url("file:///C:/Music/track.mp3"));
    assert(yw::PosixFileStream::is_local_url("file://localhost/C:/Music/track.mp3"));
    assert(yw::PosixFileStream::is_local_url("file://server/share/track.mp3"));
    assert(yw::PosixFileStream::is_local_url("/tmp/track.mp3"));
    assert(yw::PosixFileStream::is_local_url("relative/track.mp3"));

    assert(!yw::PosixFileStream::is_local_url("https://example.com/track.mp3"));
    assert(!yw::PosixFileStream::is_local_url("http://example.com/track.mp3"));
    assert(!yw::PosixFileStream::is_local_url("HTTPS://example.com/track.mp3"));
    assert(!yw::PosixFileStream::is_local_url(""));

    assert(yw::PosixFileStream::url_to_local_path("file:///tmp/my%20song.mp3") == "/tmp/my song.mp3");
    assert(yw::PosixFileStream::url_to_local_path("file://localhost/tmp/song.mp3") == "/tmp/song.mp3");
    assert(yw::PosixFileStream::url_to_local_path("C:\\Music\\track.mp3") == "C:\\Music\\track.mp3");
#ifdef _WIN32
    assert(yw::PosixFileStream::url_to_local_path("file:///C:/Music/track%201.mp3") == "C:/Music/track 1.mp3");
    assert(yw::PosixFileStream::url_to_local_path("file://server/share/track.mp3") == "\\\\server\\share\\track.mp3");
#endif
    std::printf("[PASS] test_windows_and_posix_url_detection\n");
}

void verify_analyze_fixture(const std::string& path, double expected_dur_sec, double expected_freq_hz) {
    CaptureState st;
    char err[256]{};
    const int32_t rc = yw_analyze_audio_mono_s16le(
        path.c_str(),
        nullptr,
        8000,
        nullptr,
        &capture_cb,
        &st,
        err,
        sizeof(err)
    );
    if (rc != 0) {
        std::fprintf(stderr, "Analyzer failed for %s: rc=%d err=%s\n", path.c_str(), rc, err);
    }
    assert(rc == 0);
    assert(err[0] == '\0');

    const double expected_samples = expected_dur_sec * 8000.0;
    const double actual_samples = static_cast<double>(st.samples.size());
    /* Allow small codec priming/padding variance (MP3/AAC) */
    assert(std::abs(actual_samples - expected_samples) < 1600.0);

    const size_t start = 1600;
    const size_t end = st.samples.size() - 1600;
    const double rms = compute_rms(st.samples, start, end);
    const double hz = estimate_freq_hz(st.samples, start, end, 8000.0);

    /* FFmpeg lavfi sine defaults to amplitude 0.125 (~ -18 dBFS), so RMS ~= 0.088 */
    if (!(rms > 0.05 && rms < 0.15)) {
        std::fprintf(stderr, "Unexpected RMS for %s: rms=%.4f\n", path.c_str(), rms);
    }
    assert(rms > 0.05 && rms < 0.15);
    assert(std::abs(hz - expected_freq_hz) < 15.0);

    std::printf(
        "[PASS] analyze %-16s samples=%zu chunks=%d rms=%.3f freq=%.1fHz\n",
        fs::path(path).filename().string().c_str(),
        st.samples.size(),
        st.chunks,
        rms,
        hz
    );
}

void verify_early_cancel(const std::string& path) {
    CaptureState st;
    st.max_samples = 2000;
    char err[256]{};
    const int32_t rc = yw_analyze_audio_mono_s16le(
        path.c_str(),
        nullptr,
        8000,
        nullptr,
        &capture_cb,
        &st,
        err,
        sizeof(err)
    );
    assert(rc == 1);
    assert(!st.samples.empty());
    assert(st.samples.size() < 12000);
    std::printf("[PASS] analyze early_cancel samples=%zu chunks=%d\n", st.samples.size(), st.chunks);
}

void verify_error_paths() {
    CaptureState st;
    char err[256]{};

    const int32_t rc_missing = yw_analyze_audio_mono_s16le(
        "/nonexistent/yawave_missing_audio_file.mp3",
        nullptr,
        8000,
        nullptr,
        &capture_cb,
        &st,
        err,
        sizeof(err)
    );
    assert(rc_missing < 0);
    assert(err[0] != '\0');

    err[0] = '\0';
    const int32_t rc_null_cb = yw_analyze_audio_mono_s16le(
        "/tmp/anything.wav",
        nullptr,
        8000,
        nullptr,
        nullptr,
        nullptr,
        err,
        sizeof(err)
    );
    assert(rc_null_cb < 0);
    assert(err[0] != '\0');
    std::printf("[PASS] analyze error_paths\n");
}

}  // namespace

int main() {
    test_windows_and_posix_url_detection();
    verify_error_paths();

    const auto stamp = std::chrono::steady_clock::now().time_since_epoch().count();
    const fs::path tmp = fs::temp_directory_path() / ("yawave_analyzer_test_" + std::to_string(stamp));
    fs::create_directories(tmp);

    const std::string wav = (tmp / "tone.wav").string();
    const std::string flac = (tmp / "tone.flac").string();
    const std::string mp3 = (tmp / "tone.mp3").string();
    const std::string m4a = (tmp / "tone.m4a").string();

    assert(run_ffmpeg("-f lavfi -i sine=frequency=440:sample_rate=48000:duration=2 -ac 2 " + wav));
    assert(run_ffmpeg("-i " + wav + " -c:a flac " + flac));
    assert(run_ffmpeg("-i " + wav + " -c:a libmp3lame -b:a 192k " + mp3));
    assert(run_ffmpeg("-i " + wav + " -c:a aac -b:a 192k -movflags +faststart " + m4a));

    verify_analyze_fixture(wav, 2.0, 440.0);
    verify_analyze_fixture(flac, 2.0, 440.0);
    verify_analyze_fixture(mp3, 2.0, 440.0);
    verify_analyze_fixture(m4a, 2.0, 440.0);
    verify_early_cancel(flac);

    fs::remove_all(tmp);
    return 0;
}
