#include "engine.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <thread>

namespace yw {

AudioEngine::AudioEngine(const yw_http_callbacks_t* http_callbacks)
    : master_params_tb_(MasterParams{}),
      scratch_active_(static_cast<size_t>(kMaxBlockFrames) * 2, 0.0f),
      scratch_outgoing_(static_cast<size_t>(kMaxBlockFrames) * 2, 0.0f),
      scratch_retiring_(static_cast<size_t>(kMaxBlockFrames) * 2, 0.0f),
      scratch_karaoke_(static_cast<size_t>(kMaxBlockFrames) * 2, 0.0f),
      mix_buf_(static_cast<size_t>(kMaxBlockFrames) * 2, 0.0f),
      transport_env_scratch_(static_cast<size_t>(kMaxBlockFrames), 0.0f),
      headroom_env_scratch_(static_cast<size_t>(kMaxBlockFrames), 1.0f) {
    if (http_callbacks) {
        http_cb_ = *http_callbacks;
    }
    yw_eq_settings_t default_eq{};
    default_eq.enabled = false;
    default_eq.preamp = 1.0f;
    eq_settings_tb_.write(default_eq);
    reaper_thread_ = std::thread(&AudioEngine::reaper_loop, this);
}

AudioEngine::~AudioEngine() {
    stop();
    {
        std::lock_guard<std::mutex> lock(reaper_mutex_);
        reaper_stop_ = true;
    }
    reaper_cv_.notify_all();
    if (reaper_thread_.joinable()) {
        reaper_thread_.join();
    }
    for (int i = 0; i < kDeckSlotCount; ++i) {
        decks_[i].close_and_join();
    }
}

float AudioEngine::volume_to_gain(float volume_0_to_1) noexcept {
    const float v = std::isfinite(volume_0_to_1) ? std::clamp(volume_0_to_1, 0.0f, 1.0f) : 0.0f;
    return v * v;
}

void AudioEngine::wait_rt_idle() noexcept {
    while (rt_in_render_.load(std::memory_order_seq_cst) != 0) {
        std::this_thread::yield();
    }
}

void AudioEngine::publish_master_params_locked() {
    master_params_tb_.write(master_params_);
    playing_requested_atomic_.store(master_params_.playing_requested, std::memory_order_release);
    output_latency_ms_atomic_.store(master_params_.output_latency_ms, std::memory_order_release);

    const bool playing = master_params_.playing_requested;
    const int a = active_slot_.load(std::memory_order_acquire);
    const int o = outgoing_slot_.load(std::memory_order_acquire);
    const int p = preload_slot_.load(std::memory_order_acquire);
    const int r = retiring_slot_.load(std::memory_order_acquire);
    const int k = karaoke_slot_.load(std::memory_order_acquire);
    if (a >= 0) decks_[a].set_consuming(playing);
    if (o >= 0) decks_[o].set_consuming(playing);
    if (p >= 0) decks_[p].set_consuming(false);
    if (r >= 0) decks_[r].set_consuming(true);
    if (k >= 0) decks_[k].set_consuming(playing);
}

void AudioEngine::enqueue_slot_close_locked(int slot) {
    if (slot < 0 || slot >= kDeckSlotCount) return;
    {
        std::lock_guard<std::mutex> lock(reaper_mutex_);
        if (slot_closing_[static_cast<size_t>(slot)]) {
            return;
        }
        slot_closing_[static_cast<size_t>(slot)] = true;
        reaper_queue_.push_back(slot);
    }
    reaper_cv_.notify_one();
}

void AudioEngine::wait_all_reaped_locked() {
    std::unique_lock<std::mutex> lock(reaper_mutex_);
    reaper_done_cv_.wait(lock, [this]() {
        if (!reaper_queue_.empty()) return false;
        for (int i = 0; i < kDeckSlotCount; ++i) {
            if (slot_closing_[static_cast<size_t>(i)]) return false;
        }
        return true;
    });
}

void AudioEngine::reaper_loop() {
    while (true) {
        int slot = -1;
        {
            std::unique_lock<std::mutex> lock(reaper_mutex_);
            reaper_cv_.wait(lock, [this]() {
                return reaper_stop_ || !reaper_queue_.empty();
            });
            if (reaper_stop_ && reaper_queue_.empty()) {
                return;
            }
            slot = reaper_queue_.front();
            reaper_queue_.pop_front();
        }
        if (slot >= 0 && slot < kDeckSlotCount) {
            wait_rt_idle();
            decks_[slot].close_and_join();
            {
                std::lock_guard<std::mutex> lock(reaper_mutex_);
                slot_closing_[static_cast<size_t>(slot)] = false;
            }
            reaper_done_cv_.notify_all();
        }
    }
}

void AudioEngine::reap_finished_retiring_slot_locked() {
    const int r = retiring_slot_.load(std::memory_order_seq_cst);
    if (r >= 0 && !decks_[r].retire_fade().active()) {
        retiring_slot_.store(-1, std::memory_order_seq_cst);
        enqueue_slot_close_locked(r);
    }
}

int AudioEngine::allocate_free_slot_locked() {
    reap_finished_retiring_slot_locked();

    const int a = active_slot_.load(std::memory_order_acquire);
    const int o = outgoing_slot_.load(std::memory_order_acquire);
    const int p = preload_slot_.load(std::memory_order_acquire);
    const int r = retiring_slot_.load(std::memory_order_acquire);
    const int k = karaoke_slot_.load(std::memory_order_acquire);

    auto find_free_locked = [&]() -> int {
        for (int i = 0; i < kDeckSlotCount; ++i) {
            if (i != a && i != o && i != p && i != r && i != k && !slot_closing_[static_cast<size_t>(i)]) {
                return i;
            }
        }
        return -1;
    };

    {
        std::unique_lock<std::mutex> rlock(reaper_mutex_);
        int free_slot = find_free_locked();
        if (free_slot >= 0) {
            return free_slot;
        }

        bool any_closing = false;
        for (int i = 0; i < kDeckSlotCount; ++i) {
            if (slot_closing_[static_cast<size_t>(i)]) {
                any_closing = true;
                break;
            }
        }
        if (any_closing) {
            reaper_done_cv_.wait(rlock, [&]() {
                free_slot = find_free_locked();
                if (free_slot >= 0) return true;
                for (int i = 0; i < kDeckSlotCount; ++i) {
                    if (slot_closing_[static_cast<size_t>(i)]) return false;
                }
                return true;
            });
            if (free_slot >= 0) {
                return free_slot;
            }
        }
    }

    /* All slots busy: reclaim retiring slot first */
    if (r >= 0) {
        retiring_slot_.store(-1, std::memory_order_seq_cst);
        wait_rt_idle();
        decks_[r].close_and_join();
        return r;
    }

    /* Fallback: reclaim preload slot */
    if (p >= 0) {
        preload_slot_.store(-1, std::memory_order_seq_cst);
        preload_purpose_ = PreloadPurpose::None;
        wait_rt_idle();
        decks_[p].close_and_join();
        return p;
    }
    return 0;
}

void AudioEngine::retire_or_close_slot_locked(int slot, float fade_ms) {
    if (slot < 0 || slot >= kDeckSlotCount) return;

    const bool can_fade = (fade_ms > 0.5f) &&
                          (decks_[slot].state() == DeckState::Ready) &&
                          has_audible_output_.load(std::memory_order_acquire);

    if (can_fade) {
        const int old_ret = retiring_slot_.exchange(-1, std::memory_order_seq_cst);
        if (old_ret >= 0 && old_ret != slot) {
            enqueue_slot_close_locked(old_ret);
        }
        const int32_t fade_samples = std::max(
            1,
            static_cast<int32_t>(std::llround(
                static_cast<double>(master_params_.sample_rate) * static_cast<double>(fade_ms) * 0.001
            ))
        );
        decks_[slot].retire_fade().start(1.0f, fade_samples);
        decks_[slot].set_consuming(true);
        retiring_slot_.store(slot, std::memory_order_seq_cst);
    } else {
        enqueue_slot_close_locked(slot);
    }
}

void AudioEngine::set_output_format(int32_t sample_rate, int32_t channels) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int32_t sr = std::clamp(sample_rate, 8000, 192000);
    output_channels_ = std::clamp(channels, 1, 2);
    if (sr > 48000) {
        const int32_t needed = std::clamp(
            static_cast<int32_t>(std::ceil(DjDspProcessor::kMaxEchoSeconds * static_cast<double>(sr))) + 16,
            64,
            DjDspProcessor::kMaxEchoCapacity
        );
        if (dj_dsp_pool_[0].echo_capacity() < needed || dj_dsp_pool_[1].echo_capacity() < needed) {
            dj_dsp_reconfig_pending_.store(1, std::memory_order_seq_cst);
            wait_rt_idle();
            dj_dsp_pool_[0].ensure_capacity_for_sample_rate(static_cast<double>(sr));
            dj_dsp_pool_[1].ensure_capacity_for_sample_rate(static_cast<double>(sr));
            dj_dsp_bindings_[0] = {};
            dj_dsp_bindings_[1] = {};
            dj_dsp_reconfig_pending_.store(0, std::memory_order_seq_cst);
        }
    }
    master_params_.sample_rate = sr;
    publish_master_params_locked();
    for (int i = 0; i < kDeckSlotCount; ++i) {
        decks_[i].set_target_sample_rate(sr);
    }
}

void AudioEngine::set_output_latency_ms(float latency_ms) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.output_latency_ms = std::isfinite(latency_ms)
                                           ? std::clamp(latency_ms, 0.0f, 2000.0f)
                                           : 0.0f;
    publish_master_params_locked();
}

void AudioEngine::load(
    const std::string& url,
    const std::string& user_agent,
    bool auto_play,
    bool expect_flac,
    float normalization_db,
    float start_position_sec,
    int64_t gen_id,
    float retire_fade_out_ms
) {
    std::lock_guard<std::mutex> lock(control_mutex_);

    /* Detach any active karaoke stem deck */
    const int old_k = karaoke_slot_.exchange(-1, std::memory_order_seq_cst);
    if (old_k >= 0) {
        enqueue_slot_close_locked(old_k);
    }

    /* Cancel any active outgoing crossfade/sync deck (non-blocking close) */
    const int old_out = outgoing_slot_.exchange(-1, std::memory_order_seq_cst);
    if (old_out >= 0) {
        enqueue_slot_close_locked(old_out);
    }

    /* Smoothly retire or schedule non-blocking close of current active deck */
    const int old_active = active_slot_.exchange(-1, std::memory_order_seq_cst);
    if (old_active >= 0) {
        retire_or_close_slot_locked(old_active, retire_fade_out_ms);
    }

    const int32_t fade_in_samples = std::max(1, master_params_.sample_rate * 8 / 1000);

    /* Check for preload hit! */
    const int pre = preload_slot_.load(std::memory_order_acquire);
    if (pre >= 0 && decks_[pre].matches_preload(url, user_agent, start_position_sec)) {
        preload_slot_.store(-1, std::memory_order_release);
        preload_purpose_ = PreloadPurpose::None;
        decks_[pre].set_normalization_db(normalization_db);
        decks_[pre].set_dsp_frame(DjDspProcessor::neutral_frame());
        decks_[pre].trigger_fade_in(fade_in_samples);

        active_ended_.store(false, std::memory_order_release);
        rt_buffering_.store(false, std::memory_order_release);
        active_gen_id_.store(gen_id, std::memory_order_release);
        active_slot_.store(pre, std::memory_order_seq_cst);
    } else if (pre >= 0 &&
               decks_[pre].can_reuse_preload_with_seek(url, user_agent) &&
               decks_[pre].reposition_preload(start_position_sec)) {
        preload_slot_.store(-1, std::memory_order_release);
        preload_purpose_ = PreloadPurpose::None;
        decks_[pre].set_normalization_db(normalization_db);
        decks_[pre].set_dsp_frame(DjDspProcessor::neutral_frame());
        decks_[pre].trigger_fade_in(fade_in_samples);

        active_ended_.store(false, std::memory_order_release);
        rt_buffering_.store(false, std::memory_order_release);
        active_gen_id_.store(gen_id, std::memory_order_release);
        active_slot_.store(pre, std::memory_order_seq_cst);
    } else {
        if (pre >= 0 && preload_purpose_ != PreloadPurpose::NextTrack) {
            preload_slot_.store(-1, std::memory_order_release);
            preload_purpose_ = PreloadPurpose::None;
            enqueue_slot_close_locked(pre);
        }
        const int slot = allocate_free_slot_locked();
        DeckLoadSpec spec;
        spec.url = url;
        spec.user_agent = user_agent;
        spec.expect_flac = expect_flac;
        spec.normalization_db = normalization_db;
        spec.start_position_sec = start_position_sec;

        decks_[slot].open_async(spec, http_cb_, master_params_.sample_rate);
        decks_[slot].trigger_fade_in(fade_in_samples);

        active_ended_.store(false, std::memory_order_release);
        rt_buffering_.store(false, std::memory_order_release);
        active_gen_id_.store(gen_id, std::memory_order_release);
        active_slot_.store(slot, std::memory_order_seq_cst);
    }

    master_params_.playing_requested = auto_play;
    publish_master_params_locked();
}

void AudioEngine::open_preload_locked(
    const std::string& url,
    const std::string& user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec,
    PreloadPurpose purpose
) {
    const int pre = preload_slot_.load(std::memory_order_acquire);

    /* Never allow a background NextTrack preload to clobber a pending Crossfade! */
    if (purpose == PreloadPurpose::NextTrack &&
        pre >= 0 &&
        preload_purpose_ == PreloadPurpose::Crossfade) {
        return;
    }

    if (pre >= 0 && decks_[pre].matches_preload(url, user_agent, start_position_sec)) {
        decks_[pre].set_normalization_db(normalization_db);
        preload_purpose_ = purpose;
        return;
    }

    if (pre >= 0 &&
        decks_[pre].can_reuse_preload_with_seek(url, user_agent) &&
        decks_[pre].reposition_preload(start_position_sec)) {
        decks_[pre].set_normalization_db(normalization_db);
        preload_purpose_ = purpose;
        return;
    }

    if (pre >= 0) {
        preload_slot_.store(-1, std::memory_order_release);
        preload_purpose_ = PreloadPurpose::None;
        enqueue_slot_close_locked(pre);
    }

    const int slot = allocate_free_slot_locked();
    DeckLoadSpec spec;
    spec.url = url;
    spec.user_agent = user_agent;
    spec.expect_flac = expect_flac;
    spec.normalization_db = normalization_db;
    spec.start_position_sec = start_position_sec;

    decks_[slot].open_async(spec, http_cb_, master_params_.sample_rate);
    decks_[slot].set_consuming(false);
    preload_purpose_ = purpose;
    preload_slot_.store(slot, std::memory_order_release);
}

void AudioEngine::preload_next(
    const std::string& url,
    const std::string& user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    open_preload_locked(
        url,
        user_agent,
        expect_flac,
        normalization_db,
        start_position_sec,
        PreloadPurpose::NextTrack
    );
}

void AudioEngine::clear_preload() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int pre = preload_slot_.exchange(-1, std::memory_order_acq_rel);
    preload_purpose_ = PreloadPurpose::None;
    if (pre >= 0) {
        enqueue_slot_close_locked(pre);
    }
}

void AudioEngine::prepare_crossfade(
    const std::string& url,
    const std::string& user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    open_preload_locked(
        url,
        user_agent,
        expect_flac,
        normalization_db,
        start_position_sec,
        PreloadPurpose::Crossfade
    );
}

bool AudioEngine::commit_crossfade_if_ready(int64_t new_gen_id) {
    std::lock_guard<std::mutex> lock(control_mutex_);

    const int pre = preload_slot_.load(std::memory_order_acquire);
    if (pre < 0 || preload_purpose_ != PreloadPurpose::Crossfade || decks_[pre].state() != DeckState::Ready) {
        return false;
    }

    /* Detach any active karaoke stem deck */
    const int old_k = karaoke_slot_.exchange(-1, std::memory_order_seq_cst);
    if (old_k >= 0) {
        enqueue_slot_close_locked(old_k);
    }

    /* Close any stale outgoing deck */
    const int stale_out = outgoing_slot_.exchange(-1, std::memory_order_seq_cst);
    if (stale_out >= 0) {
        enqueue_slot_close_locked(stale_out);
    }

    const int prev_active = active_slot_.load(std::memory_order_acquire);
    preload_slot_.store(-1, std::memory_order_release);
    preload_purpose_ = PreloadPurpose::None;

    const int32_t fade_in_samples = std::max(1, master_params_.sample_rate * 8 / 1000);
    decks_[pre].trigger_fade_in(fade_in_samples);

    /* Atomically swap roles: prev_active -> outgoing, pre -> active.
     * Preserve staged DSP frame on pre and preserve current playing_requested (do not unpause!). */
    outgoing_slot_.store(prev_active, std::memory_order_seq_cst);
    active_ended_.store(false, std::memory_order_release);
    rt_buffering_.store(false, std::memory_order_release);
    active_gen_id_.store(new_gen_id, std::memory_order_release);
    active_slot_.store(pre, std::memory_order_seq_cst);

    publish_master_params_locked();
    return true;
}

void AudioEngine::finish_crossfade() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    reap_finished_retiring_slot_locked();
    const int out = outgoing_slot_.exchange(-1, std::memory_order_seq_cst);
    if (out >= 0) {
        enqueue_slot_close_locked(out);
    }
}

void AudioEngine::play() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    if (active_ended_.load(std::memory_order_acquire)) {
        const int a = active_slot_.load(std::memory_order_acquire);
        if (a >= 0) {
            decks_[a].request_seek(0.0f);
            const int k = karaoke_slot_.load(std::memory_order_acquire);
            if (k >= 0) {
                decks_[k].request_seek(0.0f);
            }
            active_ended_.store(false, std::memory_order_release);
        }
    }
    master_params_.playing_requested = true;
    publish_master_params_locked();
}

void AudioEngine::pause() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.playing_requested = false;
    publish_master_params_locked();
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.playing_requested = false;
    publish_master_params_locked();

    const int a = active_slot_.exchange(-1, std::memory_order_seq_cst);
    const int o = outgoing_slot_.exchange(-1, std::memory_order_seq_cst);
    const int p = preload_slot_.exchange(-1, std::memory_order_seq_cst);
    const int r = retiring_slot_.exchange(-1, std::memory_order_seq_cst);
    const int k = karaoke_slot_.exchange(-1, std::memory_order_seq_cst);
    preload_purpose_ = PreloadPurpose::None;

    wait_rt_idle();

    if (a >= 0) decks_[a].close_and_join();
    if (o >= 0) decks_[o].close_and_join();
    if (p >= 0) decks_[p].close_and_join();
    if (r >= 0) decks_[r].close_and_join();
    if (k >= 0) decks_[k].close_and_join();
    wait_all_reaped_locked();

    active_ended_.store(false, std::memory_order_release);
    rt_buffering_.store(false, std::memory_order_release);
    has_audible_output_.store(false, std::memory_order_release);
    /* Defer RT-owned DSP resets to RT thread and bass_ring_ drain to consumer thread */
    reset_master_dsp_pending_.store(true, std::memory_order_release);
    bass_ring_clear_pending_.store(true, std::memory_order_release);
}

void AudioEngine::seek_to(float position_sec) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int a = active_slot_.load(std::memory_order_acquire);
    if (a >= 0) {
        active_ended_.store(false, std::memory_order_release);
        rt_buffering_.store(false, std::memory_order_release);
        /* fade_ramp_ reset happens safely inside Deck::flush_ring_and_reset_rt() under Dekker fence */
        decks_[a].request_seek(position_sec);
        const int k = karaoke_slot_.load(std::memory_order_acquire);
        if (k >= 0) {
            decks_[k].request_seek(position_sec);
        }
    }
}

void AudioEngine::set_volume(float volume_0_to_1) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.volume_gain = volume_to_gain(volume_0_to_1);
    publish_master_params_locked();
}

void AudioEngine::set_muted(bool muted) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.muted = muted;
    publish_master_params_locked();
}

void AudioEngine::set_duck_gain(float duck_gain) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.duck_gain = std::isfinite(duck_gain) ? std::clamp(duck_gain, 0.0f, 1.0f) : 1.0f;
    publish_master_params_locked();
}

void AudioEngine::set_normalize_enabled(bool enabled) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.normalize_enabled = enabled;
    publish_master_params_locked();
}

void AudioEngine::set_track_normalization_db(float gain_db) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const int a = active_slot_.load(std::memory_order_acquire);
    if (a >= 0) {
        decks_[a].set_normalization_db(gain_db);
    }
}

void AudioEngine::set_playback_rate(float rate, bool preserve_pitch) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.playback_rate = std::isfinite(rate) ? std::clamp(rate, 0.5f, 2.0f) : 1.0f;
    master_params_.preserve_pitch = preserve_pitch;
    publish_master_params_locked();
}

void AudioEngine::set_equalizer(const yw_eq_settings_t* settings) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    yw_eq_settings_t s{};
    if (settings) {
        s = EqProcessor::normalize_settings(*settings);
    } else {
        s.enabled = false;
        s.preamp = 1.0f;
    }
    eq_settings_tb_.write(s);
}

void AudioEngine::set_deck_dsp_frame(yw_deck_role_t role, const yw_deck_dsp_frame_t* frame) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    const yw_deck_dsp_frame_t f = frame ? *frame : DjDspProcessor::neutral_frame();

    int slot = -1;
    switch (role) {
        case YW_DECK_ACTIVE:
            slot = active_slot_.load(std::memory_order_acquire);
            break;
        case YW_DECK_OUTGOING:
            slot = outgoing_slot_.load(std::memory_order_acquire);
            break;
        case YW_DECK_PRELOAD:
            slot = preload_slot_.load(std::memory_order_acquire);
            break;
    }
    if (slot >= 0 && slot < kDeckSlotCount) {
        decks_[slot].set_dsp_frame(f);
    }
}

void AudioEngine::set_pair_headroom(float headroom_linear) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.pair_headroom = std::isfinite(headroom_linear)
                                       ? std::clamp(headroom_linear, 0.1f, 1.0f)
                                       : 1.0f;
    publish_master_params_locked();
}

void AudioEngine::set_bass_tap_enabled(bool enabled) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.bass_tap_enabled = enabled;
    publish_master_params_locked();
}

void AudioEngine::set_karaoke_stem(const std::string& inst_wav_path, float vocal_level) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.karaoke_vocal_level = std::isfinite(vocal_level)
                                             ? std::clamp(vocal_level, 0.0f, 1.0f)
                                             : 1.0f;

    const int old_k = karaoke_slot_.exchange(-1, std::memory_order_seq_cst);
    if (old_k >= 0) {
        enqueue_slot_close_locked(old_k);
    }

    if (!inst_wav_path.empty()) {
        const int a = active_slot_.load(std::memory_order_acquire);
        if (a >= 0) {
            const int slot = allocate_free_slot_locked();
            DeckLoadSpec spec;
            spec.url = inst_wav_path;
            spec.user_agent = "";
            spec.expect_flac = false;
            spec.normalization_db = 0.0f;
            spec.start_position_sec = static_cast<float>(decks_[a].position_ms()) * 0.001f;

            decks_[slot].open_async(spec, http_cb_, master_params_.sample_rate);
            decks_[slot].set_consuming(master_params_.playing_requested);
            karaoke_slot_.store(slot, std::memory_order_seq_cst);
        }
    }

    publish_master_params_locked();
}

void AudioEngine::set_karaoke_vocal_level(float vocal_level_0_to_1) {
    std::lock_guard<std::mutex> lock(control_mutex_);
    master_params_.karaoke_vocal_level = std::isfinite(vocal_level_0_to_1)
                                             ? std::clamp(vocal_level_0_to_1, 0.0f, 1.0f)
                                             : 1.0f;
    publish_master_params_locked();
}

DjDspProcessor& AudioEngine::acquire_dj_dsp_rt(
    int deck_slot,
    uint64_t deck_gen,
    int other_deck_slot
) noexcept {
    /* Fast path: already bound to this exact (deck_slot, deck_gen) -> preserves echo tail */
    for (int i = 0; i < 2; ++i) {
        if (dj_dsp_bindings_[static_cast<size_t>(i)].deck_slot == deck_slot &&
            dj_dsp_bindings_[static_cast<size_t>(i)].deck_gen == deck_gen) {
            return dj_dsp_pool_[static_cast<size_t>(i)];
        }
    }
    /* Not bound yet: pick whichever pool instance is NOT bound to the other live deck */
    int pick = 0;
    if (other_deck_slot >= 0 && dj_dsp_bindings_[0].deck_slot == other_deck_slot) {
        pick = 1;
    }
    dj_dsp_pool_[static_cast<size_t>(pick)].reset();
    dj_dsp_bindings_[static_cast<size_t>(pick)] = {deck_slot, deck_gen};
    return dj_dsp_pool_[static_cast<size_t>(pick)];
}

/* ============================================================================
 * REAL-TIME AUDIO RENDER (strictly lock-free, allocation-free, syscall-free)
 * ============================================================================ */

int32_t AudioEngine::render_interleaved_f32(float* out_interleaved, int32_t frame_count) noexcept {
    if (!out_interleaved || frame_count <= 0) return 0;

    rt_in_render_.store(1, std::memory_order_seq_cst);

    int32_t rendered = 0;
    while (rendered < frame_count) {
        const int32_t chunk = std::min(frame_count - rendered, kMaxBlockFrames);
        render_block_rt(
            out_interleaved + static_cast<size_t>(rendered) * 2,
            nullptr,
            nullptr,
            chunk
        );
        rendered += chunk;
    }

    rt_in_render_.store(0, std::memory_order_seq_cst);
    return rendered;
}

int32_t AudioEngine::render_planar_f32(float* out_left, float* out_right, int32_t frame_count) noexcept {
    if (!out_left || !out_right || frame_count <= 0) return 0;

    rt_in_render_.store(1, std::memory_order_seq_cst);

    int32_t rendered = 0;
    while (rendered < frame_count) {
        const int32_t chunk = std::min(frame_count - rendered, kMaxBlockFrames);
        render_block_rt(
            nullptr,
            out_left + rendered,
            out_right + rendered,
            chunk
        );
        rendered += chunk;
    }

    rt_in_render_.store(0, std::memory_order_seq_cst);
    return rendered;
}

void AudioEngine::render_block_rt(
    float* out_interleaved,
    float* out_left,
    float* out_right,
    int32_t frames
) noexcept {
    const MasterParams& mp = master_params_tb_.read();
    const yw_eq_settings_t& eq = eq_settings_tb_.read();

    const bool dj_dsp_available = (dj_dsp_reconfig_pending_.load(std::memory_order_seq_cst) == 0);
    if (reset_master_dsp_pending_.exchange(false, std::memory_order_acq_rel)) {
        eq_processor_.reset();
        bass_tap_.reset();
        karaoke_vocal_ramp_.reset(1.0f);
        if (dj_dsp_available) {
            dj_dsp_pool_[0].reset();
            dj_dsp_pool_[1].reset();
            dj_dsp_bindings_[0] = {};
            dj_dsp_bindings_[1] = {};
        }
    }

    if (mp.sample_rate != rt_sample_rate_ && mp.sample_rate >= 8000 && mp.sample_rate <= 192000) {
        rt_sample_rate_ = mp.sample_rate;
        eq_processor_.prepare(static_cast<float>(rt_sample_rate_));
        bass_tap_.prepare(static_cast<double>(rt_sample_rate_));
    }
    eq_processor_.update(eq);

    const int32_t ramp_10ms = std::max(1, rt_sample_rate_ * 10 / 1000);
    const int32_t ramp_8ms = std::max(1, rt_sample_rate_ * 8 / 1000);

    const float target_master = mp.muted ? 0.0f : (mp.volume_gain * mp.duck_gain);
    master_gain_ramp_.set_target(target_master, ramp_10ms);

    /* seq_cst loads matching seq_cst slot stores + rt_in_render_ Dekker fence */
    const int active_idx = active_slot_.load(std::memory_order_seq_cst);
    const int outgoing_idx = outgoing_slot_.load(std::memory_order_seq_cst);
    const int retiring_idx = retiring_slot_.load(std::memory_order_seq_cst);

    const bool active_ready = (active_idx >= 0) &&
                              (decks_[active_idx].state() == DeckState::Ready) &&
                              !active_ended_.load(std::memory_order_acquire);

    const bool want_audio = mp.playing_requested && active_ready;
    transport_ramp_.set_target(want_audio ? 1.0f : 0.0f, ramp_10ms);

    /* Advance transport envelope ONCE per frame so Active and Outgoing share identical ramp */
    bool any_transport = want_audio;
    for (int32_t i = 0; i < frames; ++i) {
        const float tg = transport_ramp_.next();
        transport_env_scratch_[static_cast<size_t>(i)] = tg;
        if (tg > 1e-6f) {
            any_transport = true;
        }
    }

    /* Clear mix buffer */
    std::memset(mix_buf_.data(), 0, static_cast<size_t>(frames) * 2 * sizeof(float));

    const bool dual_audible = (active_idx >= 0) &&
                              (outgoing_idx >= 0) &&
                              (outgoing_idx != active_idx) &&
                              (decks_[outgoing_idx].state() == DeckState::Ready);
    const bool retiring_audible = (retiring_idx >= 0) &&
                                  (retiring_idx != active_idx) &&
                                  (retiring_idx != outgoing_idx) &&
                                  decks_[retiring_idx].retire_fade().active() &&
                                  (decks_[retiring_idx].state() == DeckState::Ready);

    yw_limiter_mode_t master_limiter_mode = YW_LIMITER_OFF;
    float master_limiter_ceiling = 1.0f;
    bool block_audible = false;

    const bool should_render_transport = any_transport;
    const bool active_and_retiring = active_ready && should_render_transport && retiring_audible;

    constexpr float kRetiringOverlapHeadroom = 0.70710678f; /* -3 dB */
    float target_headroom = dual_audible ? mp.pair_headroom : 1.0f;
    if (active_and_retiring) {
        target_headroom = std::min(target_headroom, kRetiringOverlapHeadroom);
    }
    headroom_ramp_.set_target(target_headroom, ramp_8ms);
    for (int32_t i = 0; i < frames; ++i) {
        headroom_env_scratch_[static_cast<size_t>(i)] = headroom_ramp_.next();
    }

    /* 1. Render Active Deck */
    bool is_buffering = rt_buffering_.load(std::memory_order_acquire);
    if (active_idx >= 0 && active_ready && should_render_transport) {
        Deck& deck = decks_[active_idx];
        const yw_deck_dsp_frame_t& dsp = deck.read_dsp_frame_rt();
        if (dsp.enabled && dsp.limiter_mode != YW_LIMITER_OFF) {
            master_limiter_mode = dsp.limiter_mode;
            master_limiter_ceiling = dsp.limiter_ceiling_linear;
        }

        if (deck.try_begin_rt_read()) {
            RateProcessor* rp = deck.rate_processor_ptr();
            const size_t avail = deck.ring().available_read() +
                                 static_cast<size_t>(rp ? rp->buffered_input_frames() : 0);
            const bool eof = deck.eof_reached();
            const size_t resume_frames = static_cast<size_t>(rt_sample_rate_) / 5; /* 200ms */

            const size_t low_water_frames = static_cast<size_t>(frames) + static_cast<size_t>(ramp_8ms);

            if (is_buffering) {
                if (avail >= resume_frames || eof) {
                    is_buffering = false;
                    rt_buffering_.store(false, std::memory_order_release);
                    buffer_ramp_.set_target(1.0f, ramp_8ms);
                } else {
                    buffer_ramp_.set_target(0.0f, ramp_8ms);
                }
            } else if (avail == 0) {
                if (eof) {
                    active_ended_.store(true, std::memory_order_release);
                } else {
                    is_buffering = true;
                    rt_buffering_.store(true, std::memory_order_release);
                    buffer_ramp_.reset(0.0f);
                }
            } else if (!eof && avail < low_water_frames) {
                buffer_ramp_.set_target(0.0f, ramp_8ms);
            } else {
                buffer_ramp_.set_target(1.0f, ramp_8ms);
            }

            if (!is_buffering && !active_ended_.load(std::memory_order_acquire)) {
                const float eff_rate = dsp.enabled ? dsp.playback_rate : mp.playback_rate;
                const bool eff_preserve = dsp.enabled ? dsp.preserve_pitch : mp.preserve_pitch;
                active_effective_rate_.store(
                    std::isfinite(eff_rate) ? std::clamp(eff_rate, 0.5f, 2.0f) : 1.0f,
                    std::memory_order_release
                );

                const RateRenderResult r = rp ? rp->render(
                    deck.ring(),
                    scratch_active_.data(),
                    frames,
                    eff_rate,
                    eff_preserve,
                    eof
                ) : RateRenderResult{};

                if (r.frames_produced > 0) {
                    deck.advance_played_source_frames(r.source_frames_consumed);
                    block_audible = true;

                    /* Blend Karaoke instrumental stem (post-Rate, pre-BassTap, pre-DjDsp) */
                    const int karaoke_idx = karaoke_slot_.load(std::memory_order_seq_cst);
                    bool karaoke_blended = false;
                    if (karaoke_idx >= 0 && karaoke_idx != active_idx &&
                        decks_[karaoke_idx].state() == DeckState::Ready &&
                        decks_[karaoke_idx].try_begin_rt_read()) {
                        Deck& kdeck = decks_[karaoke_idx];
                        RateProcessor* krp = kdeck.rate_processor_ptr();
                        const bool keof = kdeck.eof_reached();
                        const RateRenderResult kr = krp ? krp->render(
                            kdeck.ring(),
                            scratch_karaoke_.data(),
                            r.frames_produced,
                            eff_rate,
                            eff_preserve,
                            keof
                        ) : RateRenderResult{};
                        if (kr.frames_produced > 0) {
                            kdeck.advance_played_source_frames(kr.source_frames_consumed);
                        }
                        if (kr.frames_produced < r.frames_produced) {
                            std::memset(
                                scratch_karaoke_.data() + static_cast<size_t>(kr.frames_produced) * 2,
                                0,
                                static_cast<size_t>(r.frames_produced - kr.frames_produced) * 2 * sizeof(float)
                            );
                        }
                        kdeck.end_rt_read();

                        karaoke_vocal_ramp_.set_target(mp.karaoke_vocal_level, ramp_10ms);
                        for (int32_t i = 0; i < r.frames_produced; ++i) {
                            const float v = karaoke_vocal_ramp_.next();
                            const float iv = 1.0f - v;
                            const size_t idx = static_cast<size_t>(i) * 2;
                            scratch_active_[idx] = scratch_active_[idx] * v + scratch_karaoke_[idx] * iv;
                            scratch_active_[idx + 1] = scratch_active_[idx + 1] * v + scratch_karaoke_[idx + 1] * iv;
                        }
                        karaoke_blended = true;
                    }
                    if (!karaoke_blended) {
                        karaoke_vocal_ramp_.set_target(1.0f, ramp_10ms);
                        for (int32_t i = 0; i < r.frames_produced; ++i) {
                            (void)karaoke_vocal_ramp_.next();
                        }
                    }

                    /* Feed BassTap from Active deck DRY signal (post-Rate, pre-DjDsp, pre-Master) */
                    if (mp.bass_tap_enabled) {
                        for (int32_t i = 0; i < r.frames_produced; ++i) {
                            bass_tap_.process_stereo_sample(
                                scratch_active_[static_cast<size_t>(i) * 2],
                                scratch_active_[static_cast<size_t>(i) * 2 + 1],
                                bass_ring_
                            );
                        }
                    }

                    /* Apply per-deck DJ DSP (without per-deck limiter; limiter runs once on Master Bus) */
                    if (dsp.enabled && dj_dsp_available) {
                        DjDspProcessor& dj_dsp = acquire_dj_dsp_rt(
                            active_idx,
                            deck.open_generation(),
                            outgoing_idx
                        );
                        dj_dsp.ensure_sample_rate(static_cast<double>(rt_sample_rate_));
                        dj_dsp.process_interleaved(
                            scratch_active_.data(),
                            r.frames_produced,
                            dsp,
                            false
                        );
                    }

                    deck.apply_pending_fade_in_rt();
                    const float norm_gain = mp.normalize_enabled ? deck.normalization_linear() : 1.0f;
                    for (int32_t i = 0; i < r.frames_produced; ++i) {
                        const float env = norm_gain *
                                          headroom_env_scratch_[static_cast<size_t>(i)] *
                                          deck.fade_ramp().next() *
                                          buffer_ramp_.next() *
                                          transport_env_scratch_[static_cast<size_t>(i)];
                        mix_buf_[static_cast<size_t>(i) * 2] += scratch_active_[static_cast<size_t>(i) * 2] * env;
                        mix_buf_[static_cast<size_t>(i) * 2 + 1] += scratch_active_[static_cast<size_t>(i) * 2 + 1] * env;
                    }
                    /* Advance ramps for any trailing zero frames */
                    for (int32_t i = r.frames_produced; i < frames; ++i) {
                        (void)deck.fade_ramp().next();
                        (void)buffer_ramp_.next();
                    }

                    if (r.frames_produced < frames) {
                        if (eof && deck.ring().available_read() == 0) {
                            active_ended_.store(true, std::memory_order_release);
                        } else if (!eof) {
                            /* Smooth micro-fade-out over tail so mid-block underrun never clicks */
                            const int32_t fade_len = std::min<int32_t>(r.frames_produced, 64);
                            const int32_t fade_start = r.frames_produced - fade_len;
                            for (int32_t k = 0; k < fade_len; ++k) {
                                const float fade = static_cast<float>(fade_len - 1 - k) /
                                                   static_cast<float>(fade_len);
                                const size_t idx = static_cast<size_t>(fade_start + k) * 2;
                                mix_buf_[idx] *= fade;
                                mix_buf_[idx + 1] *= fade;
                            }
                            is_buffering = true;
                            rt_buffering_.store(true, std::memory_order_release);
                            buffer_ramp_.reset(0.0f);
                        }
                    } else if (!eof) {
                        /* Proactively ramp down if remaining buffered audio is critically low,
                         * and apply micro-fade if the ring hit exact zero at block boundary. */
                        const size_t post_avail = deck.ring().available_read() +
                                                  static_cast<size_t>(rp ? rp->buffered_input_frames() : 0);
                        if (post_avail == 0) {
                            if (buffer_ramp_.value() > 1e-4f) {
                                const int32_t fade_len = std::min<int32_t>(r.frames_produced, 64);
                                const int32_t fade_start = r.frames_produced - fade_len;
                                for (int32_t k = 0; k < fade_len; ++k) {
                                    const float fade = static_cast<float>(fade_len - 1 - k) /
                                                       static_cast<float>(fade_len);
                                    const size_t idx = static_cast<size_t>(fade_start + k) * 2;
                                    mix_buf_[idx] *= fade;
                                    mix_buf_[idx + 1] *= fade;
                                }
                            }
                            is_buffering = true;
                            rt_buffering_.store(true, std::memory_order_release);
                            buffer_ramp_.reset(0.0f);
                        } else if (post_avail < low_water_frames) {
                            buffer_ramp_.set_target(0.0f, ramp_8ms);
                        }
                    }
                } else {
                    for (int32_t i = 0; i < frames; ++i) {
                        (void)buffer_ramp_.next();
                    }
                    if (eof) {
                        active_ended_.store(true, std::memory_order_release);
                    } else {
                        is_buffering = true;
                        rt_buffering_.store(true, std::memory_order_release);
                        buffer_ramp_.reset(0.0f);
                    }
                }
            } else {
                for (int32_t i = 0; i < frames; ++i) {
                    (void)buffer_ramp_.next();
                }
            }

            deck.end_rt_read();
        }
    }

    /* 2. Render Outgoing Deck (Crossfade outgoing) */
    if (dual_audible && should_render_transport && !is_buffering) {
        Deck& deck = decks_[outgoing_idx];
        const yw_deck_dsp_frame_t& dsp = deck.read_dsp_frame_rt();
        if (master_limiter_mode == YW_LIMITER_OFF && dsp.enabled && dsp.limiter_mode != YW_LIMITER_OFF) {
            master_limiter_mode = dsp.limiter_mode;
            master_limiter_ceiling = dsp.limiter_ceiling_linear;
        }

        if (deck.try_begin_rt_read()) {
            RateProcessor* rp = deck.rate_processor_ptr();
            const bool eof = deck.eof_reached();
            const float eff_rate = dsp.enabled ? dsp.playback_rate : 1.0f;
            const bool eff_preserve = dsp.enabled ? dsp.preserve_pitch : true;

            const RateRenderResult r = rp ? rp->render(
                deck.ring(),
                scratch_outgoing_.data(),
                frames,
                eff_rate,
                eff_preserve,
                eof
            ) : RateRenderResult{};

            if (r.frames_produced > 0) {
                deck.advance_played_source_frames(r.source_frames_consumed);
                block_audible = true;

                if (dsp.enabled && dj_dsp_available) {
                    DjDspProcessor& dj_dsp = acquire_dj_dsp_rt(
                        outgoing_idx,
                        deck.open_generation(),
                        active_idx
                    );
                    dj_dsp.ensure_sample_rate(static_cast<double>(rt_sample_rate_));
                    dj_dsp.process_interleaved(
                        scratch_outgoing_.data(),
                        r.frames_produced,
                        dsp,
                        false
                    );
                }

                deck.apply_pending_fade_in_rt();
                const float norm_gain = mp.normalize_enabled ? deck.normalization_linear() : 1.0f;
                for (int32_t i = 0; i < r.frames_produced; ++i) {
                    const float env = norm_gain *
                                      headroom_env_scratch_[static_cast<size_t>(i)] *
                                      deck.fade_ramp().next() *
                                      transport_env_scratch_[static_cast<size_t>(i)];
                    mix_buf_[static_cast<size_t>(i) * 2] += scratch_outgoing_[static_cast<size_t>(i) * 2] * env;
                    mix_buf_[static_cast<size_t>(i) * 2 + 1] += scratch_outgoing_[static_cast<size_t>(i) * 2 + 1] * env;
                }
            }
            deck.end_rt_read();
        }
    }

    /* 3. Render Retiring Deck (smooth cosine fade-out on manual switch / sync finish) */
    if (retiring_audible) {
        Deck& deck = decks_[retiring_idx];
        if (deck.try_begin_rt_read()) {
            RateProcessor* rp = deck.rate_processor_ptr();
            const bool eof = deck.eof_reached();
            const RateRenderResult r = rp ? rp->render(
                deck.ring(),
                scratch_retiring_.data(),
                frames,
                1.0f,
                true,
                eof
            ) : RateRenderResult{};
            if (r.frames_produced > 0) {
                block_audible = true;
                const float norm_gain = mp.normalize_enabled ? deck.normalization_linear() : 1.0f;
                for (int32_t i = 0; i < r.frames_produced; ++i) {
                    const float env = norm_gain *
                                      headroom_env_scratch_[static_cast<size_t>(i)] *
                                      deck.retire_fade().next();
                    mix_buf_[static_cast<size_t>(i) * 2] += scratch_retiring_[static_cast<size_t>(i) * 2] * env;
                    mix_buf_[static_cast<size_t>(i) * 2 + 1] += scratch_retiring_[static_cast<size_t>(i) * 2 + 1] * env;
                }
            } else {
                deck.retire_fade().reset();
            }
            deck.end_rt_read();
        }
    }

    /* 4. Master Bus: Master gain ramp -> 10-band EQ -> Master Limiter (once!) */
    for (int32_t i = 0; i < frames; ++i) {
        const float mg = master_gain_ramp_.next();
        float l = mix_buf_[static_cast<size_t>(i) * 2] * mg;
        float r = mix_buf_[static_cast<size_t>(i) * 2 + 1] * mg;

        eq_processor_.process_stereo_pair(l, r);

        if (master_limiter_mode != YW_LIMITER_OFF) {
            l = DjDspProcessor::apply_limiter(l, master_limiter_mode, master_limiter_ceiling);
            r = DjDspProcessor::apply_limiter(r, master_limiter_mode, master_limiter_ceiling);
        } else {
            l = EqProcessor::soft_limit(l);
            r = EqProcessor::soft_limit(r);
        }

        if (out_interleaved) {
            out_interleaved[static_cast<size_t>(i) * 2] = l;
            out_interleaved[static_cast<size_t>(i) * 2 + 1] = r;
        } else {
            out_left[i] = l;
            out_right[i] = r;
        }
    }

    has_audible_output_.store(block_audible, std::memory_order_release);
}

/* ============================================================================
 * POLLING & TELEMETRY
 * ============================================================================ */

int64_t AudioEngine::exact_position_ms() const noexcept {
    const int a = active_slot_.load(std::memory_order_acquire);
    if (a < 0) return 0;

    int64_t pos = decks_[a].position_ms();
    if (playing_requested_atomic_.load(std::memory_order_acquire) &&
        has_audible_output_.load(std::memory_order_acquire)) {
        const float lat_ms = output_latency_ms_atomic_.load(std::memory_order_acquire);
        if (lat_ms > 0.0f) {
            pos = std::max<int64_t>(0, pos - static_cast<int64_t>(std::llround(lat_ms)));
        }
    }
    return pos;
}

void AudioEngine::get_snapshot(yw_engine_snapshot_t* out_snapshot) {
    if (!out_snapshot) return;
    std::memset(out_snapshot, 0, sizeof(*out_snapshot));

    std::lock_guard<std::mutex> lock(control_mutex_);
    reap_finished_retiring_slot_locked();

    const int a = active_slot_.load(std::memory_order_acquire);
    const int o = outgoing_slot_.load(std::memory_order_acquire);
    const int p = preload_slot_.load(std::memory_order_acquire);
    const bool playing_req = master_params_.playing_requested;

    out_snapshot->active_gen_id = active_gen_id_.load(std::memory_order_acquire);
    out_snapshot->buffering = rt_buffering_.load(std::memory_order_acquire);
    out_snapshot->has_audible_output = has_audible_output_.load(std::memory_order_acquire);
    out_snapshot->outgoing_active = (o >= 0 && decks_[o].state() == DeckState::Ready);
    out_snapshot->playback_rate = active_effective_rate_.load(std::memory_order_acquire);

    if (a < 0) {
        out_snapshot->status = YW_STATUS_IDLE;
    } else {
        const Deck& active = decks_[a];
        const DeckState st = active.state();
        active.copy_codec(out_snapshot->audio_codec);
        active.copy_error(out_snapshot->error_message);
        out_snapshot->duration_ms = active.duration_ms();
        out_snapshot->position_ms = exact_position_ms();
        out_snapshot->buffered_ms = active.buffered_ms();

        if (st == DeckState::Failed) {
            out_snapshot->status = YW_STATUS_ERROR;
        } else if (st == DeckState::Opening) {
            out_snapshot->status = YW_STATUS_LOADING;
        } else if (st == DeckState::Idle) {
            out_snapshot->status = YW_STATUS_IDLE;
        } else if (active_ended_.load(std::memory_order_acquire)) {
            out_snapshot->status = YW_STATUS_ENDED;
        } else {
            out_snapshot->status = playing_req ? YW_STATUS_PLAYING : YW_STATUS_PAUSED;
        }
    }

    if (p >= 0) {
        const Deck& pre = decks_[p];
        const DeckState pst = pre.state();
        out_snapshot->preload_ready = (pst == DeckState::Ready);
        out_snapshot->preload_failed = (pst == DeckState::Failed);
        out_snapshot->preload_duration_ms = pre.duration_ms();
        pre.copy_codec(out_snapshot->preload_codec);
        pre.copy_error(out_snapshot->preload_error);
    }
}

int32_t AudioEngine::drain_bass_samples(yw_bass_sample_t* out_samples, int32_t max_count) noexcept {
    if (bass_ring_clear_pending_.exchange(false, std::memory_order_acq_rel)) {
        yw_bass_sample_t discard{};
        while (bass_ring_.pop(discard)) {}
    }
    if (!out_samples || max_count <= 0) return 0;
    return static_cast<int32_t>(bass_ring_.drain(out_samples, static_cast<size_t>(max_count)));
}

}  // namespace yw
