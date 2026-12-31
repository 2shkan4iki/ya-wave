#pragma once

#include <array>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "deck.h"
#include "dsp/bass_tap.h"
#include "dsp/dj_dsp.h"
#include "dsp/envelope.h"
#include "dsp/eq_processor.h"
#include "dsp/spsc_ring.h"
#include "dsp/triple_buffer.h"
#include "yawave_audio.h"

namespace yw {

struct MasterParams {
    float volume_gain = 1.0f; /* volume^2 */
    bool muted = false;
    float duck_gain = 1.0f;
    bool normalize_enabled = false;
    float pair_headroom = 1.0f;
    float playback_rate = 1.0f;
    bool preserve_pitch = true;
    bool bass_tap_enabled = false;
    bool playing_requested = false;
    int32_t sample_rate = 48000;
    float output_latency_ms = 0.0f;
    float karaoke_vocal_level = 1.0f;
};

/**
 * Unified real-time audio engine with pre-allocated Deck slots.
 * All render_* methods are strictly lock-free, allocation-free, and syscall-free.
 */
class AudioEngine {
public:
    static constexpr int kDeckSlotCount = 6;
    static constexpr int32_t kMaxBlockFrames = 4096;

    explicit AudioEngine(const yw_http_callbacks_t* http_callbacks);
    ~AudioEngine();

    AudioEngine(const AudioEngine&) = delete;
    AudioEngine& operator=(const AudioEngine&) = delete;

    /* Lifecycle */
    void set_output_format(int32_t sample_rate, int32_t channels);
    void set_output_latency_ms(float latency_ms);

    /* Real-time render (lock-free, alloc-free, syscall-free) */
    int32_t render_interleaved_f32(float* out_interleaved, int32_t frame_count) noexcept;
    int32_t render_planar_f32(float* out_left, float* out_right, int32_t frame_count) noexcept;

    /* Track / Preload / Crossfade */
    void load(
        const std::string& url,
        const std::string& user_agent,
        bool auto_play,
        bool expect_flac,
        float normalization_db,
        float start_position_sec,
        int64_t gen_id,
        float retire_fade_out_ms
    );
    void preload_next(
        const std::string& url,
        const std::string& user_agent,
        bool expect_flac,
        float normalization_db,
        float start_position_sec
    );
    void clear_preload();
    void prepare_crossfade(
        const std::string& url,
        const std::string& user_agent,
        bool expect_flac,
        float normalization_db,
        float start_position_sec
    );
    bool commit_crossfade_if_ready(int64_t new_gen_id);
    void finish_crossfade();

    /* Transport & DSP params */
    void play();
    void pause();
    void stop();
    void seek_to(float position_sec);
    void set_volume(float volume_0_to_1);
    void set_muted(bool muted);
    void set_duck_gain(float duck_gain);
    void set_normalize_enabled(bool enabled);
    void set_track_normalization_db(float gain_db);
    void set_playback_rate(float rate, bool preserve_pitch);
    void set_equalizer(const yw_eq_settings_t* settings);
    void set_deck_dsp_frame(yw_deck_role_t role, const yw_deck_dsp_frame_t* frame);
    void set_pair_headroom(float headroom_linear);
    void set_bass_tap_enabled(bool enabled);
    void set_karaoke_stem(const std::string& inst_wav_path, float vocal_level);
    void set_karaoke_vocal_level(float vocal_level_0_to_1);

    /* Polling */
    void get_snapshot(yw_engine_snapshot_t* out_snapshot);
    int64_t exact_position_ms() const noexcept;
    int32_t drain_bass_samples(yw_bass_sample_t* out_samples, int32_t max_count) noexcept;

private:
    enum class PreloadPurpose {
        None = 0,
        NextTrack = 1,
        Crossfade = 2,
    };

    void open_preload_locked(
        const std::string& url,
        const std::string& user_agent,
        bool expect_flac,
        float normalization_db,
        float start_position_sec,
        PreloadPurpose purpose
    );

    void render_block_rt(
        float* out_interleaved,
        float* out_left,
        float* out_right,
        int32_t frames
    ) noexcept;

    void wait_rt_idle() noexcept;
    void enqueue_slot_close_locked(int slot);
    void wait_all_reaped_locked();
    void reaper_loop();
    void reap_finished_retiring_slot_locked();
    int allocate_free_slot_locked();
    void retire_or_close_slot_locked(int slot, float fade_ms);
    void publish_master_params_locked();
    DjDspProcessor& acquire_dj_dsp_rt(int deck_slot, uint64_t deck_gen, int other_deck_slot) noexcept;

    static float volume_to_gain(float volume_0_to_1) noexcept;

    yw_http_callbacks_t http_cb_{};

    /* 4 pre-allocated deck slots */
    std::array<Deck, kDeckSlotCount> decks_;

    /* Atomic role slot indices (-1 = none, 0..kDeckSlotCount-1 = slot index) */
    std::atomic<int> active_slot_{-1};
    std::atomic<int> outgoing_slot_{-1};
    std::atomic<int> preload_slot_{-1};
    std::atomic<int> retiring_slot_{-1};
    std::atomic<int> karaoke_slot_{-1};

    /* RT activity guard so control thread never closes a slot while RT reads it */
    alignas(64) std::atomic<uint32_t> rt_in_render_{0};
    alignas(64) std::atomic<uint32_t> dj_dsp_reconfig_pending_{0};

    /* Control-side state (protected by control_mutex_) */
    mutable std::mutex control_mutex_;
    MasterParams master_params_{};
    PreloadPurpose preload_purpose_{PreloadPurpose::None};
    int32_t output_channels_{2};
    std::atomic<int64_t> active_gen_id_{0};
    std::atomic<bool> active_ended_{false};
    std::atomic<bool> rt_buffering_{false};
    std::atomic<bool> has_audible_output_{false};
    std::atomic<float> active_effective_rate_{1.0f};
    std::atomic<float> output_latency_ms_atomic_{0.0f};
    std::atomic<bool> playing_requested_atomic_{false};
    std::atomic<bool> reset_master_dsp_pending_{false};
    std::atomic<bool> bass_ring_clear_pending_{false};

    /* Lock-free parameter delivery to RT thread */
    TripleBuffer<MasterParams> master_params_tb_;
    TripleBuffer<yw_eq_settings_t> eq_settings_tb_;

    /* Background slot reaper (avoids blocking load() on close_and_join) */
    std::mutex reaper_mutex_;
    std::condition_variable reaper_cv_;
    std::condition_variable reaper_done_cv_;
    std::array<bool, kDeckSlotCount> slot_closing_{};
    std::deque<int> reaper_queue_;
    bool reaper_stop_{false};
    std::thread reaper_thread_;

    /* RT-owned master bus & per-active/outgoing DJ DSP processors & envelopes */
    struct DspSlotBinding {
        int deck_slot = -1;
        uint64_t deck_gen = 0;
    };
    int32_t rt_sample_rate_{48000};
    std::array<DjDspProcessor, 2> dj_dsp_pool_{};
    std::array<DspSlotBinding, 2> dj_dsp_bindings_{};
    EqProcessor eq_processor_;
    BassTap bass_tap_;
    BassTapRing bass_ring_;
    LinearRamp master_gain_ramp_{1.0f};
    LinearRamp transport_ramp_{0.0f};
    LinearRamp buffer_ramp_{1.0f};
    LinearRamp headroom_ramp_{1.0f};
    LinearRamp karaoke_vocal_ramp_{1.0f};

    /* Pre-allocated RT scratch buffers (zero heap allocations during render) */
    std::vector<float> scratch_active_;
    std::vector<float> scratch_outgoing_;
    std::vector<float> scratch_retiring_;
    std::vector<float> scratch_karaoke_;
    std::vector<float> mix_buf_;
    std::vector<float> transport_env_scratch_;
    std::vector<float> headroom_env_scratch_;
};

}  // namespace yw
