#include "dsp/eq_processor.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace yw {

namespace {
constexpr double kPi = 3.14159265358979323846;
}

EqProcessor::Biquad EqProcessor::Biquad::peaking(float freq, float gain_db, float sample_rate) noexcept {
    const float sr = (std::isfinite(sample_rate) && sample_rate >= 8000.0f) ? sample_rate : 48000.0f;
    const float a = static_cast<float>(std::pow(10.0, static_cast<double>(gain_db / 40.0f)));
    const float clamped_freq = std::min(freq, sr * 0.45f);
    const float w0 = static_cast<float>(2.0 * kPi * static_cast<double>(clamped_freq) / static_cast<double>(sr));
    const float alpha = static_cast<float>(std::sin(static_cast<double>(w0))) / (2.0f * kQ);
    const float cos_w0 = static_cast<float>(std::cos(static_cast<double>(w0)));
    const float a0 = 1.0f + alpha / a;

    Biquad b;
    b.b0 = (1.0f + alpha * a) / a0;
    b.b1 = (-2.0f * cos_w0) / a0;
    b.b2 = (1.0f - alpha * a) / a0;
    b.a1 = (-2.0f * cos_w0) / a0;
    b.a2 = (1.0f - alpha / a) / a0;
    return b;
}

EqProcessor::EqProcessor() noexcept {
    settings_.enabled = false;
    settings_.preamp = 1.0f;
    std::memset(settings_.gains_db, 0, sizeof(settings_.gains_db));
    recompute_filters();
    reset();
}

void EqProcessor::prepare(float sample_rate) noexcept {
    const float sr = (std::isfinite(sample_rate) && sample_rate >= 8000.0f)
                         ? std::clamp(sample_rate, 8000.0f, 192000.0f)
                         : 48000.0f;
    if (std::abs(sr - sample_rate_) < 1e-3f) return;
    sample_rate_ = sr;
    recompute_filters();
    reset();
}

void EqProcessor::reset() noexcept {
    std::memset(state_, 0, sizeof(state_));
}

yw_eq_settings_t EqProcessor::normalize_settings(const yw_eq_settings_t& s) noexcept {
    yw_eq_settings_t out{};
    out.enabled = s.enabled;
    out.preamp = std::isfinite(s.preamp)
                     ? std::clamp(s.preamp, kMinPreamp, kMaxPreamp)
                     : 1.0f;
    for (int i = 0; i < kBandCount; ++i) {
        const float g = s.gains_db[i];
        out.gains_db[i] = std::isfinite(g)
                              ? std::clamp(g, kMinGainDb, kMaxGainDb)
                              : 0.0f;
    }
    return out;
}

void EqProcessor::update(const yw_eq_settings_t& settings) noexcept {
    const yw_eq_settings_t norm = normalize_settings(settings);
    bool changed = (norm.enabled != settings_.enabled) ||
                   (std::abs(norm.preamp - settings_.preamp) > 1e-6f);
    if (!changed) {
        for (int i = 0; i < kBandCount; ++i) {
            if (std::abs(norm.gains_db[i] - settings_.gains_db[i]) > 1e-6f) {
                changed = true;
                break;
            }
        }
    }
    if (!changed) return;
    settings_ = norm;
    recompute_filters();
}

void EqProcessor::recompute_filters() noexcept {
    active_count_ = 0;
    for (int i = 0; i < kBandCount; ++i) {
        if (std::abs(settings_.gains_db[i]) > 1e-6f) {
            filters_[i] = Biquad::peaking(kFreqs[i], settings_.gains_db[i], sample_rate_);
            active_bands_[active_count_++] = i;
        } else {
            filters_[i] = Biquad{};
            std::memset(state_[0][i], 0, sizeof(state_[0][i]));
            std::memset(state_[1][i], 0, sizeof(state_[1][i]));
        }
    }
}

float EqProcessor::soft_limit(float sample) noexcept {
    if (!std::isfinite(sample)) return 0.0f;
    const float mag = std::abs(sample);
    if (mag <= kLimitKnee) return sample;
    const float rise = (1.0f - kLimitKnee) *
                       static_cast<float>(std::tanh(
                           static_cast<double>(mag - kLimitKnee) /
                           static_cast<double>(1.0f - kLimitKnee)));
    return std::copysign(kLimitKnee + rise, sample);
}

float EqProcessor::process_sample(float sample, int channel) noexcept {
    if (!settings_.enabled) return sample;
    const int ch = (channel & 1);
    float y = (std::isfinite(sample) ? sample : 0.0f) * settings_.preamp;
    for (int k = 0; k < active_count_; ++k) {
        const int i = active_bands_[k];
        const Biquad& f = filters_[i];
        float* s = state_[ch][i];
        const float out = f.b0 * y + f.b1 * s[0] + f.b2 * s[1] - f.a1 * s[2] - f.a2 * s[3];
        s[1] = s[0];
        s[0] = y;
        s[3] = s[2];
        s[2] = out;
        y = out;
    }
    return y;
}

void EqProcessor::process_stereo_pair(float& left, float& right) noexcept {
    if (!settings_.enabled) return;
    left = process_sample(left, 0);
    right = process_sample(right, 1);
}

}  // namespace yw
