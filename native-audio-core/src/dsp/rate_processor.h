#pragma once

#include <cstdint>
#include <vector>

#include "dsp/spsc_ring.h"

namespace yw {

struct RateRenderResult {
    int32_t frames_produced = 0;
    double source_frames_consumed = 0.0;
};

/**
 * Real-time playback rate & pitch-preserving time-stretch processor.
 * - |rate - 1.0| < 1e-4: exact 1:1 bypass.
 * - preserve_pitch == false: 4-point Catmull-Rom / Cubic Hermite varispeed (rate 0.5..2.0).
 * - preserve_pitch == true: Stereo-linked WSOLA (Hann W=2048, Hs=1024, +/-256 search,
 *   4x decimated mono NCC, identical shift on L/R).
 * - Smooth 128-frame crossfade on mode transitions.
 * - Zero heap allocations during render().
 */
class RateProcessor {
public:
    static constexpr int32_t kWsolaWindow = 2048;
    static constexpr int32_t kWsolaHopS = 1024;
    static constexpr int32_t kWsolaSearchRadius = 256;
    static constexpr int32_t kWsolaDecimation = 4;
    static constexpr int32_t kWsolaDecimWindow = kWsolaWindow / kWsolaDecimation;
    static constexpr int32_t kWsolaSearchMonoSize = kWsolaWindow + 2 * kWsolaSearchRadius;
    static constexpr int32_t kModeCrossfadeFrames = 128;

    static constexpr int32_t kInCapacity = 16384;
    static constexpr int32_t kOutCapacity = 8192;

    RateProcessor();

    void reset() noexcept;

    /**
     * Renders up to max_frames stereo Float32 interleaved frames from ring into out_interleaved.
     * Strictly allocation-free and lock-free.
     */
    RateRenderResult render(
        PcmRingBuffer& ring,
        float* out_interleaved,
        int32_t max_frames,
        float rate,
        bool preserve_pitch,
        bool source_eof
    ) noexcept;

    /* Number of unconsumed source frames currently buffered inside RateProcessor. */
    int32_t buffered_input_frames() const noexcept;

private:
    enum class Mode : uint8_t {
        Bypass = 0,
        Varispeed = 1,
        Wsola = 2
    };

    void pull_from_ring(PcmRingBuffer& ring, int32_t desired_frames) noexcept;
    void discard_input(int32_t frames) noexcept;

    RateRenderResult render_bypass(
        PcmRingBuffer& ring,
        float* out_interleaved,
        int32_t max_frames
    ) noexcept;

    RateRenderResult render_varispeed(
        PcmRingBuffer& ring,
        float* out_interleaved,
        int32_t max_frames,
        double rate,
        bool source_eof
    ) noexcept;

    RateRenderResult render_wsola(
        PcmRingBuffer& ring,
        float* out_interleaved,
        int32_t max_frames,
        double rate,
        bool source_eof
    ) noexcept;

    bool synthesize_wsola_hop(double rate, bool source_eof) noexcept;
    int32_t find_best_wsola_delta(int32_t nominal_pos, int32_t ref_pos) noexcept;

    void apply_mode_crossfade(float* out_interleaved, int32_t frames) noexcept;

    static float catmull_rom(float y0, float y1, float y2, float y3, float t) noexcept;

    Mode active_mode_{Mode::Bypass};

    /* Mode transition crossfade state */
    int32_t xfade_remaining_{0};
    float last_out_l_{0.0f};
    float last_out_r_{0.0f};

    /* Pre-allocated stereo input staging buffer (linearized on compaction) */
    std::vector<float> in_buf_;
    int32_t in_count_{0};
    int32_t real_in_count_{0};

    /* Varispeed fractional phase within in_buf_ */
    double varispeed_phase_{0.0};
    bool varispeed_primed_{false};

    /* WSOLA precomputed Hann window and overlap-add synthesis buffer */
    std::vector<float> hann_;
    std::vector<float> ola_buf_;        /* size: kWsolaWindow * 2 (tail overlap) */
    std::vector<float> out_buf_;        /* ready synthesized stereo frames */
    std::vector<float> wsola_ref_mono_; /* pre-allocated decimated mono reference template */
    std::vector<float> wsola_cand_mono_;/* pre-allocated mono search window scratch */
    int32_t out_read_{0};
    int32_t out_count_{0};
    double wsola_nominal_pos_{0.0};
    int32_t wsola_prev_actual_pos_{0};
    bool wsola_primed_{false};
};

}  // namespace yw
