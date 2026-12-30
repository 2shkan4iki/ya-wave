#include "dsp/dj_dsp.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace yw {

namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kButterworthQ = 0.70710678118654752440;
constexpr double kLr2Q = 0.5;

inline float finite_or(float v, float fallback) noexcept {
    return std::isfinite(v) ? v : fallback;
}
}  // namespace

DjDspProcessor::DjDspProcessor()
    : echo_buf_l_(kDefaultEchoCapacity, 0.0f),
      echo_buf_r_(kDefaultEchoCapacity, 0.0f) {
    prepare(48000.0);
}

int32_t DjDspProcessor::echo_capacity() const noexcept {
    return static_cast<int32_t>(std::min(echo_buf_l_.size(), echo_buf_r_.size()));
}

void DjDspProcessor::ensure_capacity_for_sample_rate(double sample_rate) {
    const double sr = std::isfinite(sample_rate)
                          ? std::clamp(sample_rate, 8000.0, 192000.0)
                          : 48000.0;
    if (sr <= 48000.0) return;
    const int32_t needed = std::clamp(
        static_cast<int32_t>(std::ceil(kMaxEchoSeconds * sr)) + 16,
        64,
        kMaxEchoCapacity
    );
    if (needed > echo_capacity()) {
        echo_buf_l_.assign(static_cast<size_t>(needed), 0.0f);
        echo_buf_r_.assign(static_cast<size_t>(needed), 0.0f);
        prepare(sr);
    }
}

yw_deck_dsp_frame_t DjDspProcessor::neutral_frame() noexcept {
    yw_deck_dsp_frame_t f{};
    f.enabled = false;
    f.volume = 1.0f;
    f.low_gain = 1.0f;
    f.mid_gain = 1.0f;
    f.high_gain = 1.0f;
    f.low_cross_hz = 250.0f;
    f.high_cross_hz = 3200.0f;
    f.filter_order_24db = true;
    f.filter_mode = YW_FILTER_BYPASS;
    f.filter_cutoff_hz = 20.0f;
    f.filter_q = 0.70710678f;
    f.playback_rate = 1.0f;
    f.preserve_pitch = true;
    f.echo_wet = 0.0f;
    f.echo_feedback = 0.0f;
    f.echo_delay_ms = 320.0f;
    f.limiter_mode = YW_LIMITER_OFF;
    f.limiter_ceiling_linear = 1.0f;
    return f;
}

void DjDspProcessor::prepare(double sample_rate) noexcept {
    const double sr = std::isfinite(sample_rate)
                          ? std::clamp(sample_rate, 8000.0, 192000.0)
                          : 48000.0;
    sample_rate_ = sr;
    smooth_alpha_ = std::clamp(
        static_cast<float>(1.0 - std::exp(-1.0 / (0.005 * sr))),
        0.0005f,
        0.25f
    );
    const int32_t needed = static_cast<int32_t>(std::ceil(kMaxEchoSeconds * sr)) + 16;
    const int32_t cap = std::min(kMaxEchoCapacity, echo_capacity());
    echo_buffer_len_ = (cap >= 64) ? std::clamp(needed, 64, cap) : std::max(0, cap);
    current_low_cross_hz_ = -1.0f;
    current_high_cross_hz_ = -1.0f;
    reset();
}

void DjDspProcessor::reset() noexcept {
    std::memset(lp_low_z_, 0, sizeof(lp_low_z_));
    std::memset(hp_low_z_, 0, sizeof(hp_low_z_));
    std::memset(lp_high_z_, 0, sizeof(lp_high_z_));
    std::memset(hp_high_z_, 0, sizeof(hp_high_z_));
    std::memset(color_z_, 0, sizeof(color_z_));
    const size_t clear_len = std::min<size_t>(
        static_cast<size_t>(std::max(0, echo_buffer_len_)),
        std::min(echo_buf_l_.size(), echo_buf_r_.size())
    );
    if (clear_len > 0) {
        std::memset(echo_buf_l_.data(), 0, clear_len * sizeof(float));
        std::memset(echo_buf_r_.data(), 0, clear_len * sizeof(float));
    }
    echo_write_pos_ = 0;
    smoothing_initialized_ = false;
    control_counter_ = 0;
    last_color_mode_ = YW_FILTER_BYPASS;
}

void DjDspProcessor::process_sample_pair(
    float& left,
    float& right,
    const yw_deck_dsp_frame_t& frame,
    bool apply_deck_limiter
) noexcept {
    if (!frame.enabled) return;
    ensure_crossover_coeffs(frame);
    sync_smoothing_on_first_frame(frame);
    step_control_and_smoothing(frame);
    const float delay_samples = compute_delay_samples(frame.echo_delay_ms);
    left = process_sample_internal(left, 0, frame, delay_samples, apply_deck_limiter);
    right = process_sample_internal(right, 1, frame, delay_samples, apply_deck_limiter);
    advance_echo_write_pos();
}

void DjDspProcessor::process_interleaved(
    float* interleaved_stereo,
    int32_t frame_count,
    const yw_deck_dsp_frame_t& frame,
    bool apply_deck_limiter
) noexcept {
    if (!frame.enabled || !interleaved_stereo || frame_count <= 0) return;
    ensure_crossover_coeffs(frame);
    sync_smoothing_on_first_frame(frame);
    const float delay_samples = compute_delay_samples(frame.echo_delay_ms);
    for (int32_t f = 0; f < frame_count; ++f) {
        step_control_and_smoothing(frame);
        float& l = interleaved_stereo[f * 2];
        float& r = interleaved_stereo[f * 2 + 1];
        l = process_sample_internal(l, 0, frame, delay_samples, apply_deck_limiter);
        r = process_sample_internal(r, 1, frame, delay_samples, apply_deck_limiter);
        advance_echo_write_pos();
    }
}

float DjDspProcessor::process_sample_internal(
    float sample,
    int ch,
    const yw_deck_dsp_frame_t& frame,
    float delay_samples,
    bool apply_deck_limiter
) noexcept {
    const float x = std::isfinite(sample) ? sample : 0.0f;

    // 1. 3-band Linkwitz-Riley crossover
    const float low = process_crossover_biquad(lp_low_, lp_low_z_[ch], x, frame.filter_order_24db);
    const float rest = process_crossover_biquad(hp_low_, hp_low_z_[ch], x, frame.filter_order_24db);
    const float mid = process_crossover_biquad(lp_high_, lp_high_z_[ch], rest, frame.filter_order_24db);
    const float high = process_crossover_biquad(hp_high_, hp_high_z_[ch], rest, frame.filter_order_24db);

    const float band_sum = frame.filter_order_24db
                               ? (low * smooth_low_gain_ + mid * smooth_mid_gain_ + high * smooth_high_gain_)
                               : (low * smooth_low_gain_ - mid * smooth_mid_gain_ + high * smooth_high_gain_);

    // 2. Color FX RBJ biquad
    float filtered = band_sum;
    if (frame.filter_mode != YW_FILTER_BYPASS) {
        float* z = color_z_[ch];
        const float y = color_.b0 * band_sum + z[0];
        z[0] = color_.b1 * band_sum - color_.a1 * y + z[1];
        z[1] = color_.b2 * band_sum - color_.a2 * y;
        filtered = y;
    }

    const float dry = filtered * smooth_volume_;

    // 3. Stereo feedback echo ring buffer with fractional linear interpolation
    float* buf = (ch == 0) ? echo_buf_l_.data() : echo_buf_r_.data();
    const int32_t buf_cap = echo_capacity();
    const int32_t eff_len = std::min(echo_buffer_len_, buf_cap);
    float wet_out = dry;
    if (eff_len >= 2 && echo_write_pos_ >= 0 && echo_write_pos_ < eff_len) {
        if (smooth_echo_wet_ > 1e-5f || smooth_echo_feedback_ > 1e-5f) {
            const float clamped_delay = std::clamp(delay_samples, 1.0f, static_cast<float>(eff_len - 1));
            float read_pos = static_cast<float>(echo_write_pos_) - clamped_delay;
            if (read_pos < 0.0f) {
                read_pos += static_cast<float>(eff_len);
            }
            const float floored = std::floor(read_pos);
            const int32_t idx0 = std::clamp(static_cast<int32_t>(floored) % eff_len, 0, eff_len - 1);
            const int32_t idx1 = (idx0 + 1) % eff_len;
            const float frac = read_pos - floored;
            const float delayed = buf[idx0] * (1.0f - frac) + buf[idx1] * frac;

            const float fb = std::clamp(smooth_echo_feedback_, 0.0f, 0.75f);
            const float to_store = static_cast<float>(std::tanh(static_cast<double>(dry + delayed * fb)));
            buf[echo_write_pos_] = std::isfinite(to_store) ? to_store : 0.0f;

            wet_out = dry + delayed * smooth_echo_wet_;
        } else {
            buf[echo_write_pos_] = 0.0f;
        }
    }

    if (apply_deck_limiter) {
        return apply_limiter(wet_out, frame.limiter_mode, frame.limiter_ceiling_linear);
    }
    return wet_out;
}

float DjDspProcessor::process_crossover_biquad(
    const BiquadCoeffs& c,
    float z[4],
    float x,
    bool order_24db
) noexcept {
    const float y1 = c.b0 * x + z[0];
    z[0] = c.b1 * x - c.a1 * y1 + z[1];
    z[1] = c.b2 * x - c.a2 * y1;
    if (!order_24db) return y1;
    const float y2 = c.b0 * y1 + z[2];
    z[2] = c.b1 * y1 - c.a1 * y2 + z[3];
    z[3] = c.b2 * y1 - c.a2 * y2;
    return y2;
}

void DjDspProcessor::sync_smoothing_on_first_frame(const yw_deck_dsp_frame_t& frame) noexcept {
    if (smoothing_initialized_) return;
    smoothing_initialized_ = true;
    smooth_volume_ = std::clamp(finite_or(frame.volume, 1.0f), 0.0f, 2.0f);
    smooth_low_gain_ = std::clamp(finite_or(frame.low_gain, 1.0f), 0.0f, 2.0f);
    smooth_mid_gain_ = std::clamp(finite_or(frame.mid_gain, 1.0f), 0.0f, 2.0f);
    smooth_high_gain_ = std::clamp(finite_or(frame.high_gain, 1.0f), 0.0f, 2.0f);
    smooth_echo_wet_ = std::clamp(finite_or(frame.echo_wet, 0.0f), 0.0f, 1.0f);
    smooth_echo_feedback_ = std::clamp(finite_or(frame.echo_feedback, 0.0f), 0.0f, 0.75f);
    smooth_cutoff_hz_ = std::clamp(
        finite_or(frame.filter_cutoff_hz, 20.0f),
        20.0f,
        static_cast<float>(sample_rate_ * 0.45)
    );
    smooth_filter_q_ = std::clamp(finite_or(frame.filter_q, 0.70710678f), 0.5f, 5.0f);
    update_color_coeffs(
        frame.filter_mode,
        static_cast<double>(smooth_cutoff_hz_),
        static_cast<double>(smooth_filter_q_)
    );
    last_color_mode_ = frame.filter_mode;
    control_counter_ = 0;
}

void DjDspProcessor::step_control_and_smoothing(const yw_deck_dsp_frame_t& frame) noexcept {
    const float a = smooth_alpha_;
    smooth_volume_ += a * (std::clamp(finite_or(frame.volume, 1.0f), 0.0f, 2.0f) - smooth_volume_);
    smooth_low_gain_ += a * (std::clamp(finite_or(frame.low_gain, 1.0f), 0.0f, 2.0f) - smooth_low_gain_);
    smooth_mid_gain_ += a * (std::clamp(finite_or(frame.mid_gain, 1.0f), 0.0f, 2.0f) - smooth_mid_gain_);
    smooth_high_gain_ += a * (std::clamp(finite_or(frame.high_gain, 1.0f), 0.0f, 2.0f) - smooth_high_gain_);
    smooth_echo_wet_ += a * (std::clamp(finite_or(frame.echo_wet, 0.0f), 0.0f, 1.0f) - smooth_echo_wet_);
    smooth_echo_feedback_ += a * (std::clamp(finite_or(frame.echo_feedback, 0.0f), 0.0f, 0.75f) - smooth_echo_feedback_);

    const float target_fc = std::clamp(
        finite_or(frame.filter_cutoff_hz, 20.0f),
        20.0f,
        static_cast<float>(sample_rate_ * 0.45)
    );
    const float target_q = std::clamp(finite_or(frame.filter_q, 0.70710678f), 0.5f, 5.0f);
    smooth_cutoff_hz_ += a * (target_fc - smooth_cutoff_hz_);
    smooth_filter_q_ += a * (target_q - smooth_filter_q_);

    if (frame.filter_mode != last_color_mode_) {
        if (frame.filter_mode == YW_FILTER_BYPASS || last_color_mode_ == YW_FILTER_BYPASS) {
            std::memset(color_z_, 0, sizeof(color_z_));
        }
        last_color_mode_ = frame.filter_mode;
        update_color_coeffs(
            frame.filter_mode,
            static_cast<double>(smooth_cutoff_hz_),
            static_cast<double>(smooth_filter_q_)
        );
        control_counter_ = 0;
    } else if ((control_counter_ & 31) == 0 && frame.filter_mode != YW_FILTER_BYPASS) {
        update_color_coeffs(
            frame.filter_mode,
            static_cast<double>(smooth_cutoff_hz_),
            static_cast<double>(smooth_filter_q_)
        );
    }
    ++control_counter_;
}

void DjDspProcessor::ensure_crossover_coeffs(const yw_deck_dsp_frame_t& frame) noexcept {
    const float low_hz = std::clamp(
        finite_or(frame.low_cross_hz, 250.0f),
        40.0f,
        static_cast<float>(sample_rate_ * 0.40)
    );
    const float high_hz = std::clamp(
        finite_or(frame.high_cross_hz, 3200.0f),
        low_hz + 200.0f,
        static_cast<float>(sample_rate_ * 0.45)
    );
    if (std::abs(low_hz - current_low_cross_hz_) <= 1.0f &&
        std::abs(high_hz - current_high_cross_hz_) <= 1.0f &&
        frame.filter_order_24db == current_order_24db_) {
        return;
    }
    current_low_cross_hz_ = low_hz;
    current_high_cross_hz_ = high_hz;
    current_order_24db_ = frame.filter_order_24db;

    const double q = frame.filter_order_24db ? kButterworthQ : kLr2Q;
    lp_low_ = compute_lowpass(static_cast<double>(low_hz), q);
    hp_low_ = compute_highpass(static_cast<double>(low_hz), q);
    lp_high_ = compute_lowpass(static_cast<double>(high_hz), q);
    hp_high_ = compute_highpass(static_cast<double>(high_hz), q);
}

void DjDspProcessor::update_color_coeffs(yw_filter_mode_t mode, double fc, double q) noexcept {
    const double safe_fc = std::clamp(fc, 20.0, sample_rate_ * 0.45);
    const double safe_q = std::clamp(q, 0.5, 5.0);
    switch (mode) {
        case YW_FILTER_BYPASS:
            color_ = BiquadCoeffs{};
            break;
        case YW_FILTER_HIGH_PASS:
            color_ = compute_highpass(safe_fc, safe_q);
            break;
        case YW_FILTER_LOW_PASS:
            color_ = compute_lowpass(safe_fc, safe_q);
            break;
        case YW_FILTER_BAND_PASS:
            color_ = compute_bandpass(safe_fc, safe_q);
            break;
    }
}

DjDspProcessor::BiquadCoeffs DjDspProcessor::compute_lowpass(double fc, double q) const noexcept {
    const double w0 = 2.0 * kPi * fc / sample_rate_;
    const double c = std::cos(w0);
    const double s = std::sin(w0);
    const double alpha = s / (2.0 * q);
    const double inv_a0 = 1.0 / (1.0 + alpha);
    BiquadCoeffs b;
    b.b0 = static_cast<float>(((1.0 - c) * 0.5) * inv_a0);
    b.b1 = static_cast<float>((1.0 - c) * inv_a0);
    b.b2 = static_cast<float>(((1.0 - c) * 0.5) * inv_a0);
    b.a1 = static_cast<float>((-2.0 * c) * inv_a0);
    b.a2 = static_cast<float>((1.0 - alpha) * inv_a0);
    return b;
}

DjDspProcessor::BiquadCoeffs DjDspProcessor::compute_highpass(double fc, double q) const noexcept {
    const double w0 = 2.0 * kPi * fc / sample_rate_;
    const double c = std::cos(w0);
    const double s = std::sin(w0);
    const double alpha = s / (2.0 * q);
    const double inv_a0 = 1.0 / (1.0 + alpha);
    BiquadCoeffs b;
    b.b0 = static_cast<float>(((1.0 + c) * 0.5) * inv_a0);
    b.b1 = static_cast<float>((-(1.0 + c)) * inv_a0);
    b.b2 = static_cast<float>(((1.0 + c) * 0.5) * inv_a0);
    b.a1 = static_cast<float>((-2.0 * c) * inv_a0);
    b.a2 = static_cast<float>((1.0 - alpha) * inv_a0);
    return b;
}

DjDspProcessor::BiquadCoeffs DjDspProcessor::compute_bandpass(double fc, double q) const noexcept {
    const double w0 = 2.0 * kPi * fc / sample_rate_;
    const double c = std::cos(w0);
    const double s = std::sin(w0);
    const double alpha = s / (2.0 * q);
    const double inv_a0 = 1.0 / (1.0 + alpha);
    BiquadCoeffs b;
    b.b0 = static_cast<float>(alpha * inv_a0);
    b.b1 = 0.0f;
    b.b2 = static_cast<float>((-alpha) * inv_a0);
    b.a1 = static_cast<float>((-2.0 * c) * inv_a0);
    b.a2 = static_cast<float>((1.0 - alpha) * inv_a0);
    return b;
}

float DjDspProcessor::compute_delay_samples(float echo_delay_ms) const noexcept {
    const float ms = std::clamp(finite_or(echo_delay_ms, 320.0f), 10.0f, 620.0f);
    const float max_delay = std::max(1.0f, static_cast<float>(echo_buffer_len_ - 2));
    return std::clamp(
        static_cast<float>(static_cast<double>(ms) * 0.001 * sample_rate_),
        1.0f,
        max_delay
    );
}

void DjDspProcessor::advance_echo_write_pos() noexcept {
    if (echo_buffer_len_ <= 0) {
        echo_write_pos_ = 0;
        return;
    }
    ++echo_write_pos_;
    if (echo_write_pos_ >= echo_buffer_len_) {
        echo_write_pos_ = 0;
    }
}

float DjDspProcessor::apply_limiter(float sample, yw_limiter_mode_t mode, float ceiling) noexcept {
    if (!std::isfinite(sample)) return 0.0f;
    const float ceil = std::clamp(finite_or(ceiling, 1.0f), 0.05f, 2.0f);
    switch (mode) {
        case YW_LIMITER_OFF:
            return sample;
        case YW_LIMITER_SOFT_TANH:
            return ceil * static_cast<float>(std::tanh(static_cast<double>(sample / ceil)));
        case YW_LIMITER_CLUB_HARD:
            return std::clamp(sample, -ceil, ceil);
    }
    return sample;
}

}  // namespace yw
