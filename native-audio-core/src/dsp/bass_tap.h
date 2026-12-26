#pragma once

#include <cstdint>

#include "dsp/spsc_ring.h"

namespace yw {

/**
 * Exact 1:1 C++ port of commonMain BassMeter.kt dual 1-pole filter RMS extractor.
 * Fed from the Active deck DRY signal (post-RateProcessor, pre-DjDsp, pre-MasterVolume)
 * on the RT thread, emitting one yw_bass_sample_t per 1024 frames into BassTapRing.
 */
class BassTap {
public:
    static constexpr int32_t kBlockSize = 1024;

    BassTap() noexcept;

    void prepare(double sample_rate) noexcept;
    void reset() noexcept;

    void process_stereo_sample(float left, float right, BassTapRing& out_ring) noexcept;

private:
    double sample_rate_{48000.0};
    float alpha_low_{0.0f};
    float alpha_mid_{0.0f};
    float lp_low_{0.0f};
    float lp_mid_{0.0f};
    double sum_sq_low_{0.0};
    double sum_sq_mid_{0.0};
    int32_t frame_count_{0};
};

}  // namespace yw
