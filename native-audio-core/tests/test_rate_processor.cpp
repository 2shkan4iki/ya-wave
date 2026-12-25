#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "dsp/rate_processor.h"
#include "dsp/spsc_ring.h"

namespace {

constexpr double kPi = 3.14159265358979323846;

double estimate_frequency_hz(const std::vector<float>& interleaved, size_t start_frame, size_t end_frame, double sr) {
    /* Zero-crossing estimator on left channel */
    int crossings = 0;
    size_t first_cross = 0;
    size_t last_cross = 0;
    for (size_t i = start_frame + 1; i < end_frame; ++i) {
        const float prev = interleaved[(i - 1) * 2];
        const float curr = interleaved[i * 2];
        if (prev <= 0.0f && curr > 0.0f) {
            if (crossings == 0) first_cross = i;
            last_cross = i;
            ++crossings;
        }
    }
    if (crossings < 2 || last_cross <= first_cross) return 0.0;
    const double periods = static_cast<double>(crossings - 1);
    const double frames = static_cast<double>(last_cross - first_cross);
    return (periods / frames) * sr;
}

void test_bypass_bit_exact() {
    yw::PcmRingBuffer ring(8192);
    yw::RateProcessor rp;

    std::vector<float> src(2048 * 2);
    for (size_t i = 0; i < 2048; ++i) {
        src[i * 2] = static_cast<float>(std::sin(2.0 * kPi * 440.0 * static_cast<double>(i) / 48000.0));
        src[i * 2 + 1] = static_cast<float>(std::cos(2.0 * kPi * 440.0 * static_cast<double>(i) / 48000.0));
    }
    assert(ring.write_frames(src.data(), 2048) == 2048);

    std::vector<float> out(2048 * 2, 0.0f);
    const yw::RateRenderResult r = rp.render(ring, out.data(), 2048, 1.0f, true, false);
    assert(r.frames_produced == 2048);
    assert(r.source_frames_consumed == 2048.0);
    for (size_t i = 0; i < src.size(); ++i) {
        assert(out[i] == src[i]);
    }
    std::printf("[PASS] test_bypass_bit_exact\n");
}

void test_varispeed_frequency_shift() {
    constexpr double kSr = 48000.0;
    constexpr int32_t kSrcFrames = 48000;
    yw::PcmRingBuffer ring(65536);
    yw::RateProcessor rp;

    std::vector<float> src(static_cast<size_t>(kSrcFrames) * 2);
    for (int32_t i = 0; i < kSrcFrames; ++i) {
        const float s = 0.6f * static_cast<float>(std::sin(2.0 * kPi * 440.0 * i / kSr));
        src[static_cast<size_t>(i) * 2] = s;
        src[static_cast<size_t>(i) * 2 + 1] = s;
    }
    assert(ring.write_frames(src.data(), kSrcFrames) == kSrcFrames);

    constexpr float kRate = 1.02f;
    std::vector<float> out;
    out.reserve(kSrcFrames * 2);
    float block[512 * 2];
    double total_consumed = 0.0;

    for (int b = 0; b < 60; ++b) {
        const yw::RateRenderResult r = rp.render(ring, block, 512, kRate, false, false);
        assert(r.frames_produced == 512);
        total_consumed += r.source_frames_consumed;
        out.insert(out.end(), block, block + r.frames_produced * 2);
    }

    const double measured_hz = estimate_frequency_hz(out, 2000, out.size() / 2 - 1000, kSr);
    const double expected_hz = 440.0 * kRate; /* 448.8 Hz */
    assert(std::abs(measured_hz - expected_hz) < 1.0);
    assert(std::abs(total_consumed - (60.0 * 512.0 * kRate)) < 1e-3);
    std::printf("[PASS] test_varispeed_frequency_shift (expected=%.2f Hz, measured=%.2f Hz)\n",
                expected_hz, measured_hz);
}

void test_wsola_pitch_preservation() {
    constexpr double kSr = 48000.0;
    constexpr int32_t kSrcFrames = 96000;
    yw::PcmRingBuffer ring(131072);
    yw::RateProcessor rp;

    std::vector<float> src(static_cast<size_t>(kSrcFrames) * 2);
    for (int32_t i = 0; i < kSrcFrames; ++i) {
        const float s = 0.6f * static_cast<float>(std::sin(2.0 * kPi * 440.0 * i / kSr));
        src[static_cast<size_t>(i) * 2] = s;
        src[static_cast<size_t>(i) * 2 + 1] = s;
    }
    assert(ring.write_frames(src.data(), kSrcFrames) == kSrcFrames);

    constexpr float kRate = 1.15f;
    std::vector<float> out;
    float block[512 * 2];
    double total_consumed = 0.0;

    for (int b = 0; b < 80; ++b) {
        const yw::RateRenderResult r = rp.render(ring, block, 512, kRate, true, false);
        assert(r.frames_produced == 512);
        total_consumed += r.source_frames_consumed;
        for (int i = 0; i < r.frames_produced * 2; ++i) {
            assert(std::isfinite(block[i]));
            assert(std::abs(block[i]) <= 1.2f);
        }
        out.insert(out.end(), block, block + r.frames_produced * 2);
    }

    const double measured_hz = estimate_frequency_hz(out, 4096, out.size() / 2 - 2048, kSr);
    /* Pitch must remain ~440 Hz (not shifted to 506 Hz!) */
    assert(std::abs(measured_hz - 440.0) < 5.0);
    assert(std::abs(total_consumed - (80.0 * 512.0 * kRate)) < 1e-3);
    std::printf("[PASS] test_wsola_pitch_preservation (rate=%.2fx, measured=%.2f Hz)\n",
                kRate, measured_hz);
}

void test_wsola_eof_terminates_cleanly() {
    constexpr double kSr = 48000.0;
    constexpr int32_t kSrcFrames = 24000; /* 0.5s finite sine */

    for (const float rate : {1.15f, 0.85f}) {
        yw::PcmRingBuffer ring(32768);
        yw::RateProcessor rp;

        std::vector<float> src(static_cast<size_t>(kSrcFrames) * 2);
        for (int32_t i = 0; i < kSrcFrames; ++i) {
            const float s = 0.5f * static_cast<float>(std::sin(2.0 * kPi * 440.0 * i / kSr));
            src[static_cast<size_t>(i) * 2] = s;
            src[static_cast<size_t>(i) * 2 + 1] = s;
        }
        assert(ring.write_frames(src.data(), kSrcFrames) == kSrcFrames);

        float block[512 * 2];
        int32_t total_out_frames = 0;
        bool reached_eof = false;

        /* Must reach EOF cleanly within a tight bounded iteration count (no infinite loop!) */
        for (int iter = 0; iter < 200; ++iter) {
            const yw::RateRenderResult r = rp.render(ring, block, 512, rate, true, true);
            for (int i = 0; i < r.frames_produced * 2; ++i) {
                assert(std::isfinite(block[i]));
            }
            total_out_frames += r.frames_produced;
            if (r.frames_produced == 0) {
                reached_eof = true;
                break;
            }
        }

        assert(reached_eof);
        const double expected_frames = static_cast<double>(kSrcFrames) / static_cast<double>(rate);
        assert(total_out_frames > static_cast<int32_t>(expected_frames * 0.7));
        assert(total_out_frames < static_cast<int32_t>(expected_frames * 1.3));
        std::printf("[PASS] test_wsola_eof_terminates_cleanly (rate=%.2fx, out_frames=%d, expected~%.0f)\n",
                    rate, total_out_frames, expected_frames);
    }
}

}  // namespace

int main() {
    test_bypass_bit_exact();
    test_varispeed_frequency_shift();
    test_wsola_pitch_preservation();
    test_wsola_eof_terminates_cleanly();
    return 0;
}
