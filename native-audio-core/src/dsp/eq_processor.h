#pragma once

#include <cstdint>

#include "yawave_audio.h"

namespace yw {

/**
 * Exact 1:1 C++ port of commonMain AudioEq.kt (10-band RBJ peaking EQ + preamp + soft limiter).
 * Strictly allocation-free on RT thread.
 */
class EqProcessor {
public:
    static constexpr int kBandCount = 10;
    static constexpr float kFreqs[kBandCount] = {
        60.0f, 170.0f, 310.0f, 600.0f, 1000.0f,
        3000.0f, 6000.0f, 12000.0f, 14000.0f, 16000.0f
    };
    static constexpr float kQ = 1.4f;
    static constexpr float kMinGainDb = -12.0f;
    static constexpr float kMaxGainDb = 12.0f;
    static constexpr float kMinPreamp = 0.5f;
    static constexpr float kMaxPreamp = 1.5f;
    static constexpr float kLimitKnee = 0.9f;

    struct Biquad {
        float b0 = 1.0f;
        float b1 = 0.0f;
        float b2 = 0.0f;
        float a1 = 0.0f;
        float a2 = 0.0f;

        static Biquad peaking(float freq, float gain_db, float sample_rate) noexcept;
    };

    EqProcessor() noexcept;

    void prepare(float sample_rate) noexcept;
    void reset() noexcept;
    void update(const yw_eq_settings_t& settings) noexcept;

    float process_sample(float sample, int channel) noexcept;
    void process_stereo_pair(float& left, float& right) noexcept;

    static float soft_limit(float sample) noexcept;
    static yw_eq_settings_t normalize_settings(const yw_eq_settings_t& s) noexcept;

private:
    void recompute_filters() noexcept;

    float sample_rate_{48000.0f};
    yw_eq_settings_t settings_{};
    Biquad filters_[kBandCount]{};
    int active_bands_[kBandCount]{};
    int active_count_{0};
    /* Direct Form I state: [channel 0..1][band 0..9][x1, x2, y1, y2] */
    float state_[2][kBandCount][4]{};
};

}  // namespace yw
