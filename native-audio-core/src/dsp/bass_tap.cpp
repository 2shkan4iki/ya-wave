#include "dsp/bass_tap.h"

#include <algorithm>
#include <cmath>

namespace yw {

namespace {
constexpr double kPi = 3.14159265358979323846;
}

BassTap::BassTap() noexcept {
    prepare(48000.0);
}

void BassTap::prepare(double sample_rate) noexcept {
    const double sr = (std::isfinite(sample_rate) && sample_rate >= 8000.0)
                          ? std::clamp(sample_rate, 8000.0, 192000.0)
                          : 44100.0;
    sample_rate_ = sr;
    alpha_low_ = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 160.0 / sr));
    alpha_mid_ = static_cast<float>(1.0 - std::exp(-2.0 * kPi * 1800.0 / sr));
    reset();
}

void BassTap::reset() noexcept {
    lp_low_ = 0.0f;
    lp_mid_ = 0.0f;
    sum_sq_low_ = 0.0;
    sum_sq_mid_ = 0.0;
    frame_count_ = 0;
}

void BassTap::process_stereo_sample(float left, float right, BassTapRing& out_ring) noexcept {
    const float l = std::isfinite(left) ? left : 0.0f;
    const float r = std::isfinite(right) ? right : 0.0f;
    const float mono = 0.5f * (l + r);

    lp_low_ += alpha_low_ * (mono - lp_low_);
    lp_mid_ += alpha_mid_ * (mono - lp_mid_);
    const float mid = lp_mid_ - lp_low_;

    sum_sq_low_ += static_cast<double>(lp_low_) * static_cast<double>(lp_low_);
    sum_sq_mid_ += static_cast<double>(mid) * static_cast<double>(mid);
    ++frame_count_;

    if (frame_count_ >= kBlockSize) {
        const float rms_low = std::sqrt(static_cast<float>(sum_sq_low_ / static_cast<double>(frame_count_)));
        const float rms_mid = std::sqrt(static_cast<float>(sum_sq_mid_ / static_cast<double>(frame_count_)));
        const float dt_sec = static_cast<float>(static_cast<double>(frame_count_) / sample_rate_);

        yw_bass_sample_t sample{};
        sample.rms_low = std::isfinite(rms_low) ? rms_low : 0.0f;
        sample.rms_mid = std::isfinite(rms_mid) ? rms_mid : 0.0f;
        sample.dt_sec = dt_sec;
        (void)out_ring.push(sample);

        sum_sq_low_ = 0.0;
        sum_sq_mid_ = 0.0;
        frame_count_ = 0;
    }
}

}  // namespace yw
