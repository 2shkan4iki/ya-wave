#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "dsp/dj_dsp.h"
#include "dsp/envelope.h"
#include "dsp/rate_processor.h"
#include "dsp/spsc_ring.h"
#include "dsp/triple_buffer.h"
#include "io/avio_bridge.h"
#include "io/stream_source.h"
#include "yawave_audio.h"

namespace yw {

enum class DeckState : uint8_t {
    Idle = 0,
    Opening = 1,
    Ready = 2,
    Failed = 3
};

struct DeckLoadSpec {
    std::string url;
    std::string user_agent;
    bool expect_flac = false;
    float normalization_db = 0.0f;
    float start_position_sec = 0.0f;
};

/**
 * Single audio deck owning:
 * - Pre-allocated SPSC PCM ring buffer (262,144 stereo frames = ~5.46s @ 48 kHz)
 * - Pre-allocated RateProcessor
 * - Triple-buffered yw_deck_dsp_frame_t
 * - Deadlock-free Dekker flush synchronization between decode worker and RT thread
 * - Dedicated FFmpeg decode worker thread
 */
class Deck {
public:
    static constexpr int32_t kLocalPrebufferFrames = 2048;
    static constexpr int32_t kHttpPrebufferFrames = 16384;
    static constexpr int32_t kPrebufferFrames = kLocalPrebufferFrames;

    Deck();
    ~Deck();

    Deck(const Deck&) = delete;
    Deck& operator=(const Deck&) = delete;

    /* Control-thread operations (NEVER called from RT thread) */
    void open_async(
        const DeckLoadSpec& spec,
        const yw_http_callbacks_t& http_cb,
        int32_t output_sample_rate
    );
    void close_and_join();
    void request_seek(float target_sec);
    void set_target_sample_rate(int32_t sample_rate);
    void set_consuming(bool consuming);
    void set_normalization_db(float gain_db) noexcept;
    void set_dsp_frame(const yw_deck_dsp_frame_t& frame) noexcept;

    bool matches_preload(
        const std::string& url,
        const std::string& user_agent,
        float start_position_sec
    ) const;
    bool can_reuse_preload_with_seek(
        const std::string& url,
        const std::string& user_agent
    ) const;
    bool reposition_preload(float target_sec);

    /* State & metadata queries (lock-free or short metadata mutex on control thread) */
    DeckState state() const noexcept { return state_.load(std::memory_order_acquire); }
    bool eof_reached() const noexcept { return eof_reached_.load(std::memory_order_acquire); }
    bool seek_in_flight() const noexcept { return seek_pending_.load(std::memory_order_acquire); }
    int64_t duration_ms() const noexcept { return duration_ms_.load(std::memory_order_acquire); }
    float normalization_db() const noexcept { return normalization_db_.load(std::memory_order_acquire); }
    float normalization_linear() const noexcept { return normalization_linear_.load(std::memory_order_acquire); }
    void copy_codec(char out[16]) const noexcept;
    void copy_error(char out[256]) const noexcept;

    /* Exact played position in source frames (updated by RT thread & seek flush) */
    double played_source_frames() const noexcept;
    void set_played_source_frames(double frames) noexcept;
    void advance_played_source_frames(double delta_frames) noexcept;
    int64_t position_ms() const noexcept;
    int64_t buffered_ms() const noexcept;

    /* RT-thread Dekker protocol guards (100% wait-free/lock-free) */
    bool try_begin_rt_read() noexcept {
        rt_busy_.store(1, std::memory_order_seq_cst);
        if (flush_pending_.load(std::memory_order_seq_cst) != 0) {
            rt_busy_.store(0, std::memory_order_seq_cst);
            return false;
        }
        return true;
    }

    void end_rt_read() noexcept {
        rt_busy_.store(0, std::memory_order_seq_cst);
    }

    /* RT-thread accessors (call only while try_begin_rt_read() succeeded, or for RT-owned DSP) */
    PcmRingBuffer& ring() noexcept { return ring_; }
    const PcmRingBuffer& ring() const noexcept { return ring_; }
    RateProcessor* rate_processor_ptr() noexcept { return rate_processor_.get(); }
    const yw_deck_dsp_frame_t& read_dsp_frame_rt() noexcept { return dsp_frame_tb_.read(); }
    uint64_t open_generation() const noexcept { return open_generation_.load(std::memory_order_acquire); }

    /* RT-owned envelopes (touched only by RT thread, reset via atomic pending request or after join) */
    LinearRamp& fade_ramp() noexcept { return fade_ramp_; }
    CosineFadeOut& retire_fade() noexcept { return retire_fade_; }

    /* Thread-safe fade-in request consumed on RT thread before reading fade_ramp() */
    void trigger_fade_in(int32_t fade_in_samples) noexcept {
        pending_fade_in_samples_.store(std::max(1, fade_in_samples), std::memory_order_release);
    }
    void apply_pending_fade_in_rt() noexcept {
        const int32_t s = pending_fade_in_samples_.exchange(0, std::memory_order_acq_rel);
        if (s > 0) {
            fade_ramp_.reset(0.0f);
            fade_ramp_.set_target(1.0f, s);
        }
    }

    static std::string normalize_codec_name(int codec_id);

private:
    static uint64_t double_to_u64(double v) noexcept {
        uint64_t u = 0;
        std::memcpy(&u, &v, sizeof(u));
        return u;
    }

    static double u64_to_double(uint64_t u) noexcept {
        double v = 0.0;
        std::memcpy(&v, &u, sizeof(v));
        return v;
    }

    void decode_thread_main(DeckLoadSpec spec, yw_http_callbacks_t http_cb, int32_t initial_sr);
    void flush_ring_and_reset_rt(double new_pos_frames, bool release_buffers = false);
    void set_error(const std::string& msg);
    void set_codec(const std::string& codec);

    /* Lazily allocated RT buffers & envelopes (allocated on open_async, released on close_and_join) */
    PcmRingBuffer ring_;
    std::unique_ptr<RateProcessor> rate_processor_;
    TripleBuffer<yw_deck_dsp_frame_t> dsp_frame_tb_;
    LinearRamp fade_ramp_{1.0f};
    CosineFadeOut retire_fade_{};

    /* Dekker lock-free flush flags */
    alignas(64) std::atomic<uint32_t> rt_busy_{0};
    alignas(64) std::atomic<uint32_t> flush_pending_{0};

    /* Atomic playback & decode state */
    std::atomic<DeckState> state_{DeckState::Idle};
    std::atomic<bool> eof_reached_{false};
    std::atomic<bool> stop_requested_{false};
    std::atomic<bool> consuming_{true};
    std::atomic<int64_t> duration_ms_{0};
    std::atomic<int32_t> target_sample_rate_{48000};
    std::atomic<int32_t> active_sample_rate_{48000};
    std::atomic<float> normalization_db_{0.0f};
    std::atomic<float> normalization_linear_{1.0f};
    std::atomic<uint64_t> played_source_frames_bits_{0};
    std::atomic<uint64_t> open_generation_{0};
    std::atomic<int32_t> pending_fade_in_samples_{0};

    /* Pending seek */
    std::atomic<bool> seek_pending_{false};
    std::atomic<float> seek_target_sec_{0.0f};
    std::atomic<bool> rebuffer_on_seek_{false};

    /* Stream cancellation handle */
    mutable std::mutex stream_mutex_;
    std::shared_ptr<StreamSource> active_stream_;

    /* Metadata protected by short control mutex */
    mutable std::mutex meta_mutex_;
    DeckLoadSpec spec_{};
    char codec_[16]{};
    char error_[256]{};

    /* Decode worker thread */
    std::thread decode_thread_;
    std::mutex wake_mutex_;
    std::condition_variable wake_cv_;
};

}  // namespace yw
