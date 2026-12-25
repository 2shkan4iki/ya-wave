#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

#include "dsp/bass_tap.h"
#include "dsp/dj_dsp.h"
#include "dsp/eq_processor.h"

namespace {

constexpr double kPi = 3.14159265358979323846;

float compute_rms(const std::vector<float>& buf, size_t start, size_t end) {
    double sum = 0.0;
    for (size_t i = start; i < end; ++i) {
        sum += static_cast<double>(buf[i]) * static_cast<double>(buf[i]);
    }
    return static_cast<float>(std::sqrt(sum / static_cast<double>(end - start)));
}

void test_eq_parity() {
    /* 1. Soft limiter parity with AudioEq.kt */
    assert(yw::EqProcessor::soft_limit(0.5f) == 0.5f);
    assert(yw::EqProcessor::soft_limit(-0.9f) == -0.9f);
    const float expected_1_5 = 0.9f + 0.1f * static_cast<float>(std::tanh((1.5 - 0.9) / 0.1));
    assert(std::abs(yw::EqProcessor::soft_limit(1.5f) - expected_1_5) < 1e-6f);
    assert(std::abs(yw::EqProcessor::soft_limit(-1.5f) + expected_1_5) < 1e-6f);

    /* 2. Flat 0 dB EQ is unity gain */
    yw::EqProcessor eq;
    eq.prepare(48000.0f);
    yw_eq_settings_t flat{};
    flat.enabled = true;
    flat.preamp = 1.0f;
    eq.update(flat);
    for (int i = 0; i < 1000; ++i) {
        const float x = 0.4f * static_cast<float>(std::sin(2.0 * kPi * 1000.0 * i / 48000.0));
        const float y = eq.process_sample(x, 0);
        assert(std::abs(y - x) < 1e-4f);
    }

    /* 3. +6 dB boost at 1000 Hz (band 4) produces ~2.0x gain at 1000 Hz */
    eq.reset();
    yw_eq_settings_t boost{};
    boost.enabled = true;
    boost.preamp = 1.0f;
    boost.gains_db[4] = 6.0f;
    eq.update(boost);

    std::vector<float> in(4800), out(4800);
    for (int i = 0; i < 4800; ++i) {
        in[i] = 0.2f * static_cast<float>(std::sin(2.0 * kPi * 1000.0 * i / 48000.0));
        out[i] = eq.process_sample(in[i], 0);
    }
    const float rms_in = compute_rms(in, 2400, 4800);
    const float rms_out = compute_rms(out, 2400, 4800);
    const float gain_db = 20.0f * std::log10(rms_out / rms_in);
    assert(std::abs(gain_db - 6.0f) < 0.2f);

    std::printf("[PASS] test_eq_parity (1kHz +6dB measured=%.2f dB)\n", gain_db);
}

void test_dj_dsp_parity() {
    constexpr double kSr = 48000.0;
    yw::DjDspProcessor dsp;

    /* 1. LR2 (12 dB/oct) unity sum at 100 Hz, 1000 Hz, 8000 Hz */
    for (bool order_24 : {false, true}) {
        for (double freq : {100.0, 1000.0, 8000.0}) {
            dsp.prepare(kSr);
            yw_deck_dsp_frame_t f = yw::DjDspProcessor::neutral_frame();
            f.enabled = true;
            f.filter_order_24db = order_24;

            std::vector<float> in(4800), out(4800);
            for (int i = 0; i < 4800; ++i) {
                float l = 0.4f * static_cast<float>(std::sin(2.0 * kPi * freq * i / kSr));
                float r = l;
                in[i] = l;
                dsp.process_sample_pair(l, r, f, true);
                out[i] = l;
            }
            const float ratio = compute_rms(out, 2400, 4800) / compute_rms(in, 2400, 4800);
            assert(std::abs(ratio - 1.0f) < 0.05f);
        }
    }

    /* 2. Color FX LowPass at 500 Hz strongly attenuates 5000 Hz */
    dsp.prepare(kSr);
    yw_deck_dsp_frame_t lpf = yw::DjDspProcessor::neutral_frame();
    lpf.enabled = true;
    lpf.filter_mode = YW_FILTER_LOW_PASS;
    lpf.filter_cutoff_hz = 500.0f;
    lpf.filter_q = 0.70710678f;

    std::vector<float> hi_in(4800), hi_out(4800);
    for (int i = 0; i < 4800; ++i) {
        float l = 0.5f * static_cast<float>(std::sin(2.0 * kPi * 5000.0 * i / kSr));
        float r = l;
        hi_in[i] = l;
        dsp.process_sample_pair(l, r, lpf, false);
        hi_out[i] = l;
    }
    const float lpf_atten = compute_rms(hi_out, 2400, 4800) / compute_rms(hi_in, 2400, 4800);
    assert(lpf_atten < 0.05f);

    /* 3. Color FX HighPass at 2000 Hz strongly attenuates 100 Hz */
    dsp.prepare(kSr);
    yw_deck_dsp_frame_t hpf = yw::DjDspProcessor::neutral_frame();
    hpf.enabled = true;
    hpf.filter_mode = YW_FILTER_HIGH_PASS;
    hpf.filter_cutoff_hz = 2000.0f;
    hpf.filter_q = 0.70710678f;

    std::vector<float> lo_in(4800), lo_out(4800);
    for (int i = 0; i < 4800; ++i) {
        float l = 0.5f * static_cast<float>(std::sin(2.0 * kPi * 100.0 * i / kSr));
        float r = l;
        lo_in[i] = l;
        dsp.process_sample_pair(l, r, hpf, false);
        lo_out[i] = l;
    }
    const float hpf_atten = compute_rms(lo_out, 2400, 4800) / compute_rms(lo_in, 2400, 4800);
    assert(hpf_atten < 0.05f);

    /* 4. Stereo feedback echo produces delayed impulse */
    dsp.prepare(kSr);
    yw_deck_dsp_frame_t echo = yw::DjDspProcessor::neutral_frame();
    echo.enabled = true;
    echo.echo_wet = 0.5f;
    echo.echo_feedback = 0.5f;
    echo.echo_delay_ms = 20.0f; /* 960 samples @ 48 kHz */

    float max_delayed = 0.0f;
    for (int i = 0; i < 2000; ++i) {
        float l = (i < 64) ? 0.5f : 0.0f;
        float r = l;
        dsp.process_sample_pair(l, r, echo, false);
        if (i >= 940 && i <= 1060) {
            max_delayed = std::max(max_delayed, std::abs(l));
        }
    }
    assert(max_delayed > 0.1f);

    /* 5. Limiters: SoftTanh and ClubHard */
    const float st = yw::DjDspProcessor::apply_limiter(2.0f, YW_LIMITER_SOFT_TANH, 0.9f);
    assert(std::abs(st - 0.9f * static_cast<float>(std::tanh(2.0 / 0.9))) < 1e-6f);
    const float ch = yw::DjDspProcessor::apply_limiter(-2.0f, YW_LIMITER_CLUB_HARD, 0.85f);
    assert(std::abs(ch + 0.85f) < 1e-6f);

    std::printf("[PASS] test_dj_dsp_parity (lpf_atten=%.4f hpf_atten=%.4f echo_peak=%.3f)\n",
                lpf_atten, hpf_atten, max_delayed);
}

void test_bass_tap_parity() {
    constexpr double kSr = 48000.0;
    yw::BassTap tap;
    yw::BassTapRing ring;
    tap.prepare(kSr);

    /* Feed 60 Hz sine: rms_low should dominate rms_mid */
    for (int i = 0; i < 4096; ++i) {
        const float x = 0.5f * static_cast<float>(std::sin(2.0 * kPi * 60.0 * i / kSr));
        tap.process_stereo_sample(x, x, ring);
    }
    yw_bass_sample_t samples[8]{};
    const size_t n1 = ring.drain(samples, 8);
    assert(n1 == 4);
    assert(samples[3].rms_low > samples[3].rms_mid * 2.0f);
    assert(std::abs(samples[3].dt_sec - (1024.0f / 48000.0f)) < 1e-5f);

    /* Feed 800 Hz sine: rms_mid should dominate rms_low */
    tap.reset();
    for (int i = 0; i < 4096; ++i) {
        const float x = 0.5f * static_cast<float>(std::sin(2.0 * kPi * 800.0 * i / kSr));
        tap.process_stereo_sample(x, x, ring);
    }
    const size_t n2 = ring.drain(samples, 8);
    assert(n2 == 4);
    assert(samples[3].rms_mid > samples[3].rms_low * 2.0f);

    std::printf("[PASS] test_bass_tap_parity (60Hz low=%.3f mid=%.3f)\n",
                samples[3].rms_low, samples[3].rms_mid);
}

}  // namespace

int main() {
    test_eq_parity();
    test_dj_dsp_parity();
    test_bass_tap_parity();
    return 0;
}
