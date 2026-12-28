#include "dsp/rate_processor.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>

namespace yw {

namespace {
constexpr double kPi = 3.14159265358979323846;
}

RateProcessor::RateProcessor()
    : in_buf_(static_cast<size_t>(kInCapacity) * 2, 0.0f),
      hann_(static_cast<size_t>(kWsolaWindow), 0.0f),
      ola_buf_(static_cast<size_t>(kWsolaWindow) * 2, 0.0f),
      out_buf_(static_cast<size_t>(kOutCapacity) * 2, 0.0f),
      wsola_ref_mono_(static_cast<size_t>(kWsolaDecimWindow), 0.0f),
      wsola_cand_mono_(static_cast<size_t>(kWsolaSearchMonoSize), 0.0f) {
    /* Periodic Hann window: w[i] + w[i + W/2] == 1.0 exactly (COLA at 50% overlap). */
    for (int32_t i = 0; i < kWsolaWindow; ++i) {
        hann_[static_cast<size_t>(i)] = static_cast<float>(
            0.5 * (1.0 - std::cos(2.0 * kPi * static_cast<double>(i) / static_cast<double>(kWsolaWindow)))
        );
    }
    reset();
}

void RateProcessor::reset() noexcept {
    active_mode_ = Mode::Bypass;
    xfade_remaining_ = 0;
    last_out_l_ = 0.0f;
    last_out_r_ = 0.0f;
    in_count_ = 0;
    real_in_count_ = 0;
    varispeed_phase_ = 0.0;
    varispeed_primed_ = false;
    std::memset(ola_buf_.data(), 0, ola_buf_.size() * sizeof(float));
    out_read_ = 0;
    out_count_ = 0;
    wsola_nominal_pos_ = 0.0;
    wsola_prev_actual_pos_ = 0;
    wsola_primed_ = false;
}

int32_t RateProcessor::buffered_input_frames() const noexcept {
    return real_in_count_ + out_count_;
}

void RateProcessor::pull_from_ring(PcmRingBuffer& ring, int32_t desired_frames) noexcept {
    if (in_count_ > real_in_count_) {
        in_count_ = real_in_count_;
    }
    if (desired_frames <= in_count_) return;
    const int32_t space = kInCapacity - in_count_;
    const int32_t to_pull = std::min(desired_frames - in_count_, space);
    if (to_pull <= 0) return;
    const size_t got = ring.read_frames(
        in_buf_.data() + static_cast<size_t>(in_count_) * 2,
        static_cast<size_t>(to_pull)
    );
    in_count_ += static_cast<int32_t>(got);
    real_in_count_ = in_count_;
}

void RateProcessor::discard_input(int32_t frames) noexcept {
    if (frames <= 0) return;
    if (frames >= in_count_) {
        in_count_ = 0;
        real_in_count_ = 0;
        return;
    }
    const int32_t rem = in_count_ - frames;
    std::memmove(
        in_buf_.data(),
        in_buf_.data() + static_cast<size_t>(frames) * 2,
        static_cast<size_t>(rem) * 2 * sizeof(float)
    );
    in_count_ = rem;
    real_in_count_ = std::max(0, real_in_count_ - frames);
}

float RateProcessor::catmull_rom(float y0, float y1, float y2, float y3, float t) noexcept {
    const float t2 = t * t;
    const float t3 = t2 * t;
    return 0.5f * (
        (2.0f * y1) +
        (-y0 + y2) * t +
        (2.0f * y0 - 5.0f * y1 + 4.0f * y2 - y3) * t2 +
        (-y0 + 3.0f * y1 - 3.0f * y2 + y3) * t3
    );
}

void RateProcessor::apply_mode_crossfade(float* out_interleaved, int32_t frames) noexcept {
    if (xfade_remaining_ <= 0 || frames <= 0) return;
    const int32_t n = std::min(frames, xfade_remaining_);
    for (int32_t i = 0; i < n; ++i) {
        const float alpha = static_cast<float>(kModeCrossfadeFrames - xfade_remaining_ + 1) /
                            static_cast<float>(kModeCrossfadeFrames);
        const float one_minus = 1.0f - alpha;
        out_interleaved[i * 2] = last_out_l_ * one_minus + out_interleaved[i * 2] * alpha;
        out_interleaved[i * 2 + 1] = last_out_r_ * one_minus + out_interleaved[i * 2 + 1] * alpha;
        --xfade_remaining_;
    }
}

RateRenderResult RateProcessor::render(
    PcmRingBuffer& ring,
    float* out_interleaved,
    int32_t max_frames,
    float rate_f,
    bool preserve_pitch,
    bool source_eof
) noexcept {
    if (!out_interleaved || max_frames <= 0) {
        return {};
    }

    const double rate = std::isfinite(rate_f)
                            ? std::clamp(static_cast<double>(rate_f), 0.5, 2.0)
                            : 1.0;

    Mode target_mode = Mode::Bypass;
    if (std::abs(rate - 1.0) >= 1e-4) {
        target_mode = preserve_pitch ? Mode::Wsola : Mode::Varispeed;
    }

    if (target_mode != active_mode_) {
        /* Smooth 128-frame crossfade on mode transitions */
        xfade_remaining_ = kModeCrossfadeFrames;
        if (target_mode == Mode::Bypass) {
            /* Discard any unplayed WSOLA synthesis tail; keep raw in_buf_ */
            out_read_ = 0;
            out_count_ = 0;
            wsola_primed_ = false;
            varispeed_primed_ = false;
            varispeed_phase_ = 0.0;
        } else if (target_mode == Mode::Varispeed) {
            out_read_ = 0;
            out_count_ = 0;
            wsola_primed_ = false;
            varispeed_primed_ = false;
            varispeed_phase_ = 0.0;
        } else {
            varispeed_primed_ = false;
            varispeed_phase_ = 0.0;
            std::memset(ola_buf_.data(), 0, ola_buf_.size() * sizeof(float));
            out_read_ = 0;
            out_count_ = 0;
            wsola_nominal_pos_ = 0.0;
            wsola_prev_actual_pos_ = 0;
            wsola_primed_ = false;
        }
        active_mode_ = target_mode;
    }

    RateRenderResult res{};
    switch (active_mode_) {
        case Mode::Bypass:
            res = render_bypass(ring, out_interleaved, max_frames);
            break;
        case Mode::Varispeed:
            res = render_varispeed(ring, out_interleaved, max_frames, rate, source_eof);
            break;
        case Mode::Wsola:
            res = render_wsola(ring, out_interleaved, max_frames, rate, source_eof);
            break;
    }

    if (res.frames_produced > 0) {
        apply_mode_crossfade(out_interleaved, res.frames_produced);
        last_out_l_ = out_interleaved[(res.frames_produced - 1) * 2];
        last_out_r_ = out_interleaved[(res.frames_produced - 1) * 2 + 1];
    }
    return res;
}

RateRenderResult RateProcessor::render_bypass(
    PcmRingBuffer& ring,
    float* out_interleaved,
    int32_t max_frames
) noexcept {
    int32_t produced = 0;

    /* Drain any leftover real frames in in_buf_ first (e.g., after switching from Varispeed/WSOLA). */
    if (in_count_ > real_in_count_) {
        in_count_ = real_in_count_;
    }
    if (in_count_ > 0) {
        const int32_t from_in = std::min(max_frames, in_count_);
        std::memcpy(
            out_interleaved,
            in_buf_.data(),
            static_cast<size_t>(from_in) * 2 * sizeof(float)
        );
        discard_input(from_in);
        produced += from_in;
    }

    if (produced < max_frames) {
        const size_t got = ring.read_frames(
            out_interleaved + static_cast<size_t>(produced) * 2,
            static_cast<size_t>(max_frames - produced)
        );
        produced += static_cast<int32_t>(got);
    }

    return {produced, static_cast<double>(produced)};
}

RateRenderResult RateProcessor::render_varispeed(
    PcmRingBuffer& ring,
    float* out_interleaved,
    int32_t max_frames,
    double rate,
    bool source_eof
) noexcept {
    /* We need 4 points [idx-1, idx, idx+1, idx+2] around varispeed_phase_. */
    if (!varispeed_primed_) {
        /* Drop any trailing WSOLA zero-padding before priming varispeed. */
        if (in_count_ > real_in_count_) {
            in_count_ = real_in_count_;
        }
        /* Prepend 1 zero frame as y[-1] history so index 1 is the first real sample. */
        if (in_count_ == 0) {
            in_buf_[0] = 0.0f;
            in_buf_[1] = 0.0f;
            in_count_ = 1;
            real_in_count_ = 1;
            varispeed_phase_ = 1.0;
        } else {
            /* Already have samples in in_buf_; keep phase at 1.0 if enough, else 0.0 */
            varispeed_phase_ = (in_count_ >= 2) ? 1.0 : 0.0;
        }
        varispeed_primed_ = true;
    }

    const int32_t needed_in = static_cast<int32_t>(std::ceil(varispeed_phase_ + static_cast<double>(max_frames) * rate)) + 4;
    pull_from_ring(ring, std::min(needed_in, kInCapacity));

    int32_t produced = 0;
    double consumed = 0.0;

    while (produced < max_frames) {
        const int32_t idx = static_cast<int32_t>(std::floor(varispeed_phase_));
        if (idx + 2 >= in_count_) {
            if (!source_eof) {
                /* Try pulling more from ring once if space permits after compaction. */
                if (idx > 1) {
                    const int32_t shift = idx - 1;
                    discard_input(shift);
                    varispeed_phase_ -= static_cast<double>(shift);
                    pull_from_ring(ring, std::min(needed_in, kInCapacity));
                    const int32_t new_idx = static_cast<int32_t>(std::floor(varispeed_phase_));
                    if (new_idx + 2 >= in_count_) {
                        break;
                    }
                    continue;
                }
                break;
            } else {
                /* EOF: stop once phase reaches end of real audio. */
                if (idx >= in_count_) {
                    in_count_ = 0;
                    real_in_count_ = 0;
                    break;
                }
            }
        }

        const int32_t i0 = std::clamp(idx - 1, 0, in_count_ - 1);
        const int32_t i1 = std::clamp(idx, 0, in_count_ - 1);
        const int32_t i2 = std::clamp(idx + 1, 0, in_count_ - 1);
        const int32_t i3 = std::clamp(idx + 2, 0, in_count_ - 1);
        const float frac = static_cast<float>(varispeed_phase_ - static_cast<double>(idx));

        out_interleaved[produced * 2] = catmull_rom(
            in_buf_[static_cast<size_t>(i0) * 2],
            in_buf_[static_cast<size_t>(i1) * 2],
            in_buf_[static_cast<size_t>(i2) * 2],
            in_buf_[static_cast<size_t>(i3) * 2],
            frac
        );
        out_interleaved[produced * 2 + 1] = catmull_rom(
            in_buf_[static_cast<size_t>(i0) * 2 + 1],
            in_buf_[static_cast<size_t>(i1) * 2 + 1],
            in_buf_[static_cast<size_t>(i2) * 2 + 1],
            in_buf_[static_cast<size_t>(i3) * 2 + 1],
            frac
        );

        ++produced;
        varispeed_phase_ += rate;
        consumed += rate;
    }

    /* Compact consumed input while keeping 1 history frame before floor(phase). */
    const int32_t keep_from = static_cast<int32_t>(std::floor(varispeed_phase_)) - 1;
    if (keep_from > 0) {
        const int32_t shift = std::min(keep_from, in_count_);
        discard_input(shift);
        varispeed_phase_ -= static_cast<double>(shift);
    }

    return {produced, consumed};
}

int32_t RateProcessor::find_best_wsola_delta(int32_t nominal_pos, int32_t ref_pos) noexcept {
    /* Compare candidate [nominal_pos + delta .. +W) against reference [ref_pos .. +W)
     * using 4x decimated mono signed squared normalized correlation (avoids per-candidate sqrt). */
    if (ref_pos < 0 || ref_pos + kWsolaWindow > in_count_) {
        return 0;
    }

    int32_t min_delta = -kWsolaSearchRadius;
    int32_t max_delta = kWsolaSearchRadius;
    if (nominal_pos + min_delta < 0) {
        min_delta = -nominal_pos;
    }
    if (nominal_pos + max_delta + kWsolaWindow > in_count_) {
        max_delta = in_count_ - kWsolaWindow - nominal_pos;
    }
    if (min_delta > max_delta) {
        return 0;
    }

    float ref_energy = 0.0f;
    for (int32_t j = 0; j < kWsolaDecimWindow; ++j) {
        const size_t ridx = static_cast<size_t>(ref_pos + j * kWsolaDecimation) * 2;
        const float rm = 0.5f * (in_buf_[ridx] + in_buf_[ridx + 1]);
        wsola_ref_mono_[static_cast<size_t>(j)] = rm;
        ref_energy += rm * rm;
    }
    if (ref_energy <= 1e-12f) {
        return 0;
    }

    /* Pre-downmix candidate search span to mono once per hop (covers all integer deltas). */
    const int32_t cand_base = nominal_pos + min_delta;
    const int32_t cand_span = (max_delta - min_delta) + (kWsolaDecimWindow - 1) * kWsolaDecimation + 1;
    for (int32_t i = 0; i < cand_span; ++i) {
        const size_t cidx = static_cast<size_t>(cand_base + i) * 2;
        wsola_cand_mono_[static_cast<size_t>(i)] = 0.5f * (in_buf_[cidx] + in_buf_[cidx + 1]);
    }

    /* ref_energy is constant across all deltas in this hop, so maximizing signed dot^2 / cand_energy
     * preserves exact ordering of dot / sqrt(ref_energy * cand_energy) with zero sqrt calls. */
    auto eval_score = [&](int32_t d) noexcept -> float {
        const float* cand = wsola_cand_mono_.data() + (d - min_delta);
        float dot = 0.0f;
        float cand_energy = 0.0f;
        for (int32_t j = 0; j < kWsolaDecimWindow; ++j) {
            const float rm = wsola_ref_mono_[static_cast<size_t>(j)];
            const float cm = cand[j * kWsolaDecimation];
            dot += rm * cm;
            cand_energy += cm * cm;
        }
        if (cand_energy <= 1e-12f) {
            return 0.0f;
        }
        const float sq = (dot * dot) / cand_energy;
        return (dot >= 0.0f) ? sq : -sq;
    };

    int32_t best_delta = 0;
    float best_score = -std::numeric_limits<float>::infinity();

    for (int32_t d = min_delta; d <= max_delta; d += 2) {
        const float score = eval_score(d);
        if (score > best_score) {
            best_score = score;
            best_delta = d;
        }
    }

    /* Fine +-1 refinement around best_delta */
    const int32_t fine_lo = std::max(min_delta, best_delta - 1);
    const int32_t fine_hi = std::min(max_delta, best_delta + 1);
    for (int32_t d = fine_lo; d <= fine_hi; ++d) {
        if (d == best_delta) continue;
        const float score = eval_score(d);
        if (score > best_score) {
            best_score = score;
            best_delta = d;
        }
    }

    return best_delta;
}

bool RateProcessor::synthesize_wsola_hop(double rate, bool source_eof) noexcept {
    if (out_count_ + kWsolaHopS > kOutCapacity) {
        return false;
    }

    if (!wsola_primed_) {
        /* Prime first half-window into ola_buf_ (first Hs frames of input). */
        if (real_in_count_ == 0) {
            return false;
        }
        if (in_count_ < kWsolaWindow) {
            if (!source_eof) {
                return false;
            }
            /* EOF with very short clip: pad zeros up to kWsolaWindow without inflating real_in_count_ */
            std::memset(
                in_buf_.data() + static_cast<size_t>(in_count_) * 2,
                0,
                static_cast<size_t>(kWsolaWindow - in_count_) * 2 * sizeof(float)
            );
            in_count_ = kWsolaWindow;
        }
        for (int32_t i = 0; i < kWsolaWindow; ++i) {
            const float w = hann_[static_cast<size_t>(i)];
            ola_buf_[static_cast<size_t>(i) * 2] = in_buf_[static_cast<size_t>(i) * 2] * w;
            ola_buf_[static_cast<size_t>(i) * 2 + 1] = in_buf_[static_cast<size_t>(i) * 2 + 1] * w;
        }
        wsola_prev_actual_pos_ = 0;
        wsola_nominal_pos_ = static_cast<double>(kWsolaHopS) * rate;
        wsola_primed_ = true;
    }

    const int32_t nominal_pos = static_cast<int32_t>(std::llround(wsola_nominal_pos_));
    if (source_eof && nominal_pos >= real_in_count_) {
        /* All real unpadded input has been synthesized; stop cleanly at EOF. */
        return false;
    }

    const int32_t ref_pos = wsola_prev_actual_pos_ + kWsolaHopS;
    const int32_t required_in = std::max(nominal_pos + kWsolaSearchRadius, ref_pos) + kWsolaWindow;

    if (in_count_ < required_in) {
        if (!source_eof) {
            return false;
        }
        /* Pad zeros for final analysis window without inflating real_in_count_. */
        const int32_t pad_to = std::min(required_in, kInCapacity);
        if (pad_to > in_count_) {
            std::memset(
                in_buf_.data() + static_cast<size_t>(in_count_) * 2,
                0,
                static_cast<size_t>(pad_to - in_count_) * 2 * sizeof(float)
            );
            in_count_ = pad_to;
        }
    }

    const int32_t best_delta = find_best_wsola_delta(nominal_pos, ref_pos);
    const int32_t actual_pos = std::clamp(nominal_pos + best_delta, 0, std::max(0, in_count_ - kWsolaWindow));

    /* Compact out_buf_ if needed before appending Hs frames. */
    if (out_read_ > 0 && out_read_ + out_count_ + kWsolaHopS > kOutCapacity) {
        if (out_count_ > 0) {
            std::memmove(
                out_buf_.data(),
                out_buf_.data() + static_cast<size_t>(out_read_) * 2,
                static_cast<size_t>(out_count_) * 2 * sizeof(float)
            );
        }
        out_read_ = 0;
    }

    const int32_t write_base = out_read_ + out_count_;

    /* Overlap-add first half of new window with second half of ola_buf_ -> emit Hs frames. */
    for (int32_t i = 0; i < kWsolaHopS; ++i) {
        const float w = hann_[static_cast<size_t>(i)];
        const size_t sidx = static_cast<size_t>(actual_pos + i) * 2;
        const size_t oidx = static_cast<size_t>(kWsolaHopS + i) * 2;
        const size_t dst = static_cast<size_t>(write_base + i) * 2;
        out_buf_[dst] = ola_buf_[oidx] + in_buf_[sidx] * w;
        out_buf_[dst + 1] = ola_buf_[oidx + 1] + in_buf_[sidx + 1] * w;
    }
    out_count_ += kWsolaHopS;

    /* Store second half of new window into second half of ola_buf_ for next hop. */
    for (int32_t i = 0; i < kWsolaHopS; ++i) {
        const float w = hann_[static_cast<size_t>(kWsolaHopS + i)];
        const size_t sidx = static_cast<size_t>(actual_pos + kWsolaHopS + i) * 2;
        const size_t oidx = static_cast<size_t>(kWsolaHopS + i) * 2;
        ola_buf_[oidx] = in_buf_[sidx] * w;
        ola_buf_[oidx + 1] = in_buf_[sidx + 1] * w;
    }

    wsola_prev_actual_pos_ = actual_pos;
    wsola_nominal_pos_ += static_cast<double>(kWsolaHopS) * rate;

    /* Discard input safely behind both next nominal_pos - search_radius and next ref_pos. */
    const int32_t next_nominal = static_cast<int32_t>(std::llround(wsola_nominal_pos_));
    const int32_t next_ref = wsola_prev_actual_pos_ + kWsolaHopS;
    const int32_t safe_discard = std::min(next_nominal - kWsolaSearchRadius, next_ref);
    if (safe_discard > 0) {
        const int32_t shift = std::min(safe_discard, in_count_);
        discard_input(shift);
        wsola_nominal_pos_ -= static_cast<double>(shift);
        wsola_prev_actual_pos_ -= shift;
    }

    return true;
}

RateRenderResult RateProcessor::render_wsola(
    PcmRingBuffer& ring,
    float* out_interleaved,
    int32_t max_frames,
    double rate,
    bool source_eof
) noexcept {
    while (out_count_ < max_frames) {
        /* Pull enough input frames for at least one WSOLA hop (including initial priming hop) */
        const int32_t desired = static_cast<int32_t>(std::ceil(wsola_nominal_pos_)) +
                                static_cast<int32_t>(std::ceil(static_cast<double>(kWsolaHopS) * rate)) +
                                kWsolaSearchRadius + kWsolaWindow + kWsolaHopS;
        pull_from_ring(ring, std::min(desired, kInCapacity));
        if (!synthesize_wsola_hop(rate, source_eof)) {
            break;
        }
    }

    const int32_t to_emit = std::min(max_frames, out_count_);
    if (to_emit > 0) {
        std::memcpy(
            out_interleaved,
            out_buf_.data() + static_cast<size_t>(out_read_) * 2,
            static_cast<size_t>(to_emit) * 2 * sizeof(float)
        );
        out_read_ += to_emit;
        out_count_ -= to_emit;
        if (out_count_ == 0) {
            out_read_ = 0;
        }
    }

    return {to_emit, static_cast<double>(to_emit) * rate};
}

}  // namespace yw
