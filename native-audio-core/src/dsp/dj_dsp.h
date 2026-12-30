#pragma once

#include <cstdint>
#include <vector>

#include "yawave_audio.h"

namespace yw {

/**
 * Exact 1:1 C++ port of commonMain DjDspProcessor.kt (Zero-allocation RT Float32 processor).
 * Pre-allocates echo buffers for 48 kHz * 0.65s at construction; call
 * ensure_capacity_for_sample_rate() from the control thread before >48 kHz rendering.
 */
class DjDspProcessor {
public:
    static constexpr double kMaxEchoSeconds = 0.65;
    static constexpr int kDefaultEchoCapacity = 32768; /* ceil(0.65 * 48000) + 16 = 31216 */
    static constexpr int kMaxEchoCapacity = 125000;    /* ceil(0.65 * 192000) + 16 = 124816 */

    DjDspProcessor();

    /* Non-RT: grows echo buffers if sample_rate > 48 kHz (clamped to 192 kHz). */
    void ensure_capacity_for_sample_rate(double sample_rate);
    int32_t echo_capacity() const noexcept;

    /* RT-safe: never allocates. Recomputes smoothing alpha and echo window length. */
    void prepare(double sample_rate) noexcept;
    void ensure_sample_rate(double sample_rate) noexcept {
        if (sample_rate != sample_rate_) {
            prepare(sample_rate);
        }
    }
    void reset() noexcept;

    /**
     * Processes one stereo sample pair in-place.
     * When apply_deck_limiter is false (default in AudioEngine), the master limiter
     * is applied once on the summed Master Bus instead of per-deck.
     */
    void process_sample_pair(
        float& left,
        float& right,
        const yw_deck_dsp_frame_t& frame,
        bool apply_deck_limiter = false
    ) noexcept;

    void process_interleaved(
        float* interleaved_stereo,
        int32_t frame_count,
        const yw_deck_dsp_frame_t& frame,
        bool apply_deck_limiter = false
    ) noexcept;

    static float apply_limiter(float sample, yw_limiter_mode_t mode, float ceiling) noexcept;
    static yw_deck_dsp_frame_t neutral_frame() noexcept;

private:
    struct BiquadCoeffs {
        float b0 = 1.0f;
        float b1 = 0.0f;
        float b2 = 0.0f;
        float a1 = 0.0f;
        float a2 = 0.0f;
    };

    float process_sample_internal(
        float sample,
        int ch,
        const yw_deck_dsp_frame_t& frame,
        float delay_samples,
        bool apply_deck_limiter
    ) noexcept;

    float process_crossover_biquad(
        const BiquadCoeffs& c,
        float z[4],
        float x,
        bool order_24db
    ) noexcept;

    void sync_smoothing_on_first_frame(const yw_deck_dsp_frame_t& frame) noexcept;
    void step_control_and_smoothing(const yw_deck_dsp_frame_t& frame) noexcept;
    void ensure_crossover_coeffs(const yw_deck_dsp_frame_t& frame) noexcept;
    void update_color_coeffs(yw_filter_mode_t mode, double fc, double q) noexcept;

    BiquadCoeffs compute_lowpass(double fc, double q) const noexcept;
    BiquadCoeffs compute_highpass(double fc, double q) const noexcept;
    BiquadCoeffs compute_bandpass(double fc, double q) const noexcept;

    float compute_delay_samples(float echo_delay_ms) const noexcept;
    void advance_echo_write_pos() noexcept;

    double sample_rate_{48000.0};

    bool smoothing_initialized_{false};
    float smooth_alpha_{0.004f};
    float smooth_volume_{1.0f};
    float smooth_low_gain_{1.0f};
    float smooth_mid_gain_{1.0f};
    float smooth_high_gain_{1.0f};
    float smooth_echo_wet_{0.0f};
    float smooth_echo_feedback_{0.0f};
    float smooth_cutoff_hz_{20.0f};
    float smooth_filter_q_{0.70710678f};
    int32_t control_counter_{0};

    float current_low_cross_hz_{-1.0f};
    float current_high_cross_hz_{-1.0f};
    bool current_order_24db_{true};

    BiquadCoeffs lp_low_{};
    BiquadCoeffs hp_low_{};
    BiquadCoeffs lp_high_{};
    BiquadCoeffs hp_high_{};

    float lp_low_z_[2][4]{};
    float hp_low_z_[2][4]{};
    float lp_high_z_[2][4]{};
    float hp_high_z_[2][4]{};

    BiquadCoeffs color_{};
    float color_z_[2][2]{};
    yw_filter_mode_t last_color_mode_{YW_FILTER_BYPASS};

    int32_t echo_buffer_len_{0};
    int32_t echo_write_pos_{0};
    std::vector<float> echo_buf_l_;
    std::vector<float> echo_buf_r_;
};

}  // namespace yw
