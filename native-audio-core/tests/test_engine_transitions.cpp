#include <unistd.h>

#include <atomic>
#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <string>
#include <thread>
#include <vector>

#include "yawave_audio.h"

namespace fs = std::filesystem;

namespace {

bool run_ffmpeg(const std::string& args) {
    const std::string cmd = "/usr/bin/ffmpeg -y -hide_banner -loglevel error " + args;
    return std::system(cmd.c_str()) == 0;
}

float block_rms(const std::vector<float>& interleaved) {
    double sum = 0.0;
    for (float s : interleaved) sum += static_cast<double>(s) * static_cast<double>(s);
    return static_cast<float>(std::sqrt(sum / static_cast<double>(interleaved.size())));
}

bool wait_status(yw_engine_t* e, yw_status_t target, int timeout_ms = 4000) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout_ms);
    yw_engine_snapshot_t snap{};
    while (std::chrono::steady_clock::now() < deadline) {
        yw_engine_get_snapshot(e, &snap);
        if (snap.status == target) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    std::fprintf(stderr, "wait_status timeout: got=%d want=%d err='%s' codec='%s' buf=%lld\n",
                 static_cast<int>(snap.status), static_cast<int>(target),
                 snap.error_message, snap.audio_codec,
                 static_cast<long long>(snap.buffered_ms));
    return false;
}

bool wait_preload_ready(yw_engine_t* e, int timeout_ms = 4000) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeout_ms);
    yw_engine_snapshot_t snap{};
    while (std::chrono::steady_clock::now() < deadline) {
        yw_engine_get_snapshot(e, &snap);
        if (snap.preload_ready) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return false;
}

yw_deck_dsp_frame_t make_neutral_dsp() {
    yw_deck_dsp_frame_t f{};
    f.enabled = true;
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
    f.limiter_mode = YW_LIMITER_SOFT_TANH;
    f.limiter_ceiling_linear = 0.98f;
    return f;
}

void test_preload_promotion_and_retire_fade(const std::string& track_a, const std::string& track_b) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_load(eng, track_a.c_str(), "", true, false, 0.0f, 0.0f, 1, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Render 4096 frames so Track A is audible */
    std::vector<float> buf(4096 * 2, 0.0f);
    assert(yw_engine_render_interleaved_f32(eng, buf.data(), 4096) == 4096);
    assert(block_rms(buf) > 0.05f);

    /* Preload Track B */
    yw_engine_preload_next(eng, track_b.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));

    /* Promote Track B via yw_engine_load with 150ms retire fade-out -> instant ready! */
    const auto t0 = std::chrono::steady_clock::now();
    yw_engine_load(eng, track_b.c_str(), "", true, false, 0.0f, 0.0f, 2, 150.0f);
    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(eng, &snap);
    const auto promote_us = std::chrono::duration_cast<std::chrono::microseconds>(
        std::chrono::steady_clock::now() - t0
    ).count();
    assert(snap.status == YW_STATUS_PLAYING);
    assert(snap.active_gen_id == 2);
    assert(promote_us < 5000); /* < 5ms */

    /* Render across retiring fade-out and verify no NaN / huge discontinuity */
    std::vector<float> out(9600 * 2, 0.0f);
    yw_engine_render_interleaved_f32(eng, out.data(), 9600);
    assert(block_rms(out) > 0.05f);
    for (float s : out) {
        assert(std::isfinite(s));
        assert(std::abs(s) <= 1.05f);
    }

    yw_engine_destroy(eng);
    std::printf("[PASS] test_preload_promotion_and_retire_fade (promote=%lld us)\n",
                static_cast<long long>(promote_us));
}

void test_crossfade_dj_swap_and_pause_freeze(const std::string& track_a, const std::string& track_b) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_load(eng, track_a.c_str(), "", true, false, 0.0f, 0.0f, 10, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    std::vector<float> buf(4096 * 2, 0.0f);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);

    yw_engine_prepare_crossfade(eng, track_b.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));
    assert(yw_engine_commit_crossfade_if_ready(eng, 11));

    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(eng, &snap);
    assert(snap.active_gen_id == 11);
    assert(snap.outgoing_active);

    /* Apply DJ 3-band swap frames */
    yw_deck_dsp_frame_t in_f = make_neutral_dsp();
    in_f.low_gain = 1.0f; in_f.mid_gain = 0.5f; in_f.high_gain = 0.5f;
    yw_deck_dsp_frame_t out_f = make_neutral_dsp();
    out_f.low_gain = 0.0f; out_f.mid_gain = 0.5f; out_f.high_gain = 0.5f;
    yw_engine_set_deck_dsp_frame(eng, YW_DECK_ACTIVE, &in_f);
    yw_engine_set_deck_dsp_frame(eng, YW_DECK_OUTGOING, &out_f);
    yw_engine_set_pair_headroom(eng, 0.707f);

    yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
    assert(block_rms(buf) > 0.02f);

    /* Pause freezes position & crossfade */
    yw_engine_pause(eng);
    /* Drain 10ms pause ramp */
    yw_engine_render_interleaved_f32(eng, buf.data(), 1024);
    const int64_t paused_pos = yw_engine_exact_position_ms(eng);
    yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
    assert(yw_engine_exact_position_ms(eng) == paused_pos);
    assert(block_rms(buf) < 1e-5f);

    /* Resume and finish crossfade */
    yw_engine_play(eng);
    yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
    assert(yw_engine_exact_position_ms(eng) > paused_pos);

    yw_engine_finish_crossfade(eng);
    yw_engine_get_snapshot(eng, &snap);
    assert(!snap.outgoing_active);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_crossfade_dj_swap_and_pause_freeze\n");
}

void test_volume_eq_norm_bass_and_planar(const std::string& track_a) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_set_bass_tap_enabled(eng, true);
    yw_engine_set_normalize_enabled(eng, true);
    yw_engine_load(eng, track_a.c_str(), "", true, false, -6.0f, 0.0f, 1, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Planar render */
    std::vector<float> left(4096, 0.0f), right(4096, 0.0f);
    assert(yw_engine_render_planar_f32(eng, left.data(), right.data(), 4096) == 4096);
    const float rms_norm = block_rms(left);
    assert(rms_norm > 0.02f);

    /* Bass tap samples emitted (4096 / 1024 == 4 blocks) */
    yw_bass_sample_t bass[16]{};
    const int32_t bass_n = yw_engine_drain_bass_samples(eng, bass, 16);
    assert(bass_n == 4);
    assert(bass[3].rms_low > 0.0f || bass[3].rms_mid > 0.0f);

    /* Volume 0.5 -> gain 0.25 (square curve) */
    yw_engine_set_volume(eng, 0.5f);
    yw_engine_render_planar_f32(eng, left.data(), right.data(), 4096); /* settle 10ms ramp */
    yw_engine_render_planar_f32(eng, left.data(), right.data(), 4096);
    const float rms_half_vol = block_rms(left);
    assert(std::abs((rms_half_vol / rms_norm) - 0.25f) < 0.05f);

    /* Muted -> silence */
    yw_engine_set_muted(eng, true);
    yw_engine_render_planar_f32(eng, left.data(), right.data(), 4096);
    yw_engine_render_planar_f32(eng, left.data(), right.data(), 4096);
    assert(block_rms(left) < 1e-5f);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_volume_eq_norm_bass_and_planar (rms_ratio=%.3f bass_blocks=%d)\n",
                rms_half_vol / rms_norm, bass_n);
}

struct ThrottledHttpSource {
    std::vector<uint8_t> data;
    std::atomic<bool> stall_after_initial{true};
    std::atomic<bool> cancelled{false};

    static yw_http_response_t read_cb(
        void* ud, uint64_t, const char*, const char*, int64_t offset, int64_t length, uint8_t* dst
    ) {
        auto* self = static_cast<ThrottledHttpSource*>(ud);
        yw_http_response_t resp{};
        resp.http_status = 206;
        resp.accept_ranges = true;
        resp.total_length = static_cast<int64_t>(self->data.size());

        /* Allow header (0..512KB) and trailing tag probe (>768KB), stall middle PCM [512KB..768KB) */
        if (offset >= 524288 && offset < 786432) {
            while (self->stall_after_initial.load(std::memory_order_acquire) &&
                   !self->cancelled.load(std::memory_order_acquire)) {
                std::this_thread::sleep_for(std::chrono::milliseconds(5));
            }
            if (self->cancelled.load(std::memory_order_acquire)) {
                resp.error_code = YW_HTTP_CANCELLED;
                return resp;
            }
        }

        if (offset >= resp.total_length) {
            resp.bytes_read = 0;
            resp.error_code = YW_HTTP_OK;
            return resp;
        }
        const int64_t avail = resp.total_length - offset;
        const int64_t n = std::min(avail, length);
        std::memcpy(dst, self->data.data() + offset, static_cast<size_t>(n));
        resp.bytes_read = n;
        resp.error_code = YW_HTTP_OK;
        return resp;
    }

    static void cancel_cb(void* ud, uint64_t) {
        auto* self = static_cast<ThrottledHttpSource*>(ud);
        self->cancelled.store(true, std::memory_order_release);
    }
};

void test_buffering_clock_freeze(const std::string& wav_path) {
    /* Load a 3-second WAV (~576 KB) over our throttled HTTP callback */
    std::ifstream ifs(wav_path, std::ios::binary);
    ThrottledHttpSource src;
    src.data.assign(std::istreambuf_iterator<char>(ifs), std::istreambuf_iterator<char>());
    assert(src.data.size() > 200000);

    yw_http_callbacks_t cb{&src, &ThrottledHttpSource::read_cb, &ThrottledHttpSource::cancel_cb};
    yw_engine_t* eng = yw_engine_create(&cb);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_load(eng, "http://mock/stall.wav", "YaWaveTest", true, false, 0.0f, 0.0f, 7, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Drain the initial 512 KB (~2.66s of 16-bit stereo 48 kHz WAV) until ring underruns -> buffering! */
    std::vector<float> buf(4096 * 2, 0.0f);
    yw_engine_snapshot_t snap{};
    bool entered_buffering = false;
    for (int i = 0; i < 60; ++i) {
        yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
        yw_engine_get_snapshot(eng, &snap);
        if (snap.buffering) {
            entered_buffering = true;
            break;
        }
    }
    assert(entered_buffering);

    /* Clock MUST stay frozen while buffering! */
    const int64_t frozen_pos = yw_engine_exact_position_ms(eng);
    for (int i = 0; i < 5; ++i) {
        yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
    }
    assert(yw_engine_exact_position_ms(eng) == frozen_pos);

    /* Release HTTP stall -> engine recovers and resumes advancing clock! */
    src.stall_after_initial.store(false, std::memory_order_release);
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
    yw_engine_render_interleaved_f32(eng, buf.data(), 4096);
    yw_engine_get_snapshot(eng, &snap);
    assert(!snap.buffering);
    assert(yw_engine_exact_position_ms(eng) > frozen_pos);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_buffering_clock_freeze (frozen_at=%lld ms)\n",
                static_cast<long long>(frozen_pos));
}

void test_preload_next_does_not_clobber_pending_crossfade(
    const std::string& track_a,
    const std::string& track_b,
    const std::string& track_c
) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);

    /* Track A (220 Hz) playing */
    yw_engine_load(eng, track_a.c_str(), "", true, false, 0.0f, 0.0f, 1, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Prepare crossfade into Track B (660 Hz, 3s) */
    yw_engine_prepare_crossfade(eng, track_b.c_str(), "", false, 0.0f, 0.0f);

    /* Background preloadNext(Track C, 330 Hz, 6s) arrives before commit — MUST NOT overwrite Track B! */
    yw_engine_preload_next(eng, track_c.c_str(), "", false, 0.0f, 0.0f);

    assert(wait_preload_ready(eng));
    assert(yw_engine_commit_crossfade_if_ready(eng, 2));

    /* Verify committed Active deck is Track B (~3000 ms), NOT Track C (~6000 ms)! */
    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(eng, &snap);
    assert(snap.active_gen_id == 2);
    assert(snap.duration_ms >= 2800 && snap.duration_ms <= 3200);

    /* Plain preload_next alone must NEVER be committable as a crossfade! */
    yw_engine_finish_crossfade(eng);
    yw_engine_preload_next(eng, track_c.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));
    assert(!yw_engine_commit_crossfade_if_ready(eng, 3));

    yw_engine_destroy(eng);
    std::printf("[PASS] test_preload_next_does_not_clobber_pending_crossfade (dur=%lld ms)\n",
                static_cast<long long>(snap.duration_ms));
}

void test_mid_block_underrun_click_free(const std::string& wav_path) {
    std::ifstream ifs(wav_path, std::ios::binary);
    ThrottledHttpSource src;
    src.data.assign(std::istreambuf_iterator<char>(ifs), std::istreambuf_iterator<char>());
    assert(src.data.size() > 786432);

    yw_http_callbacks_t cb{&src, &ThrottledHttpSource::read_cb, &ThrottledHttpSource::cancel_cb};
    yw_engine_t* eng = yw_engine_create(&cb);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_load(eng, "http://mock/click_free.wav", "YaWaveTest", true, false, 0.0f, 0.0f, 21, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Render in 512-frame blocks until underrun -> buffering, tracking max single-sample jump */
    constexpr int32_t kBlock = 512;
    std::vector<float> buf(static_cast<size_t>(kBlock) * 2, 0.0f);
    float prev_l = 0.0f;
    float prev_r = 0.0f;
    float max_delta_underrun = 0.0f;
    bool entered_buffering = false;
    yw_engine_snapshot_t snap{};

    for (int i = 0; i < 400; ++i) {
        yw_engine_render_interleaved_f32(eng, buf.data(), kBlock);
        for (int32_t f = 0; f < kBlock; ++f) {
            const float l = buf[static_cast<size_t>(f) * 2];
            const float r = buf[static_cast<size_t>(f) * 2 + 1];
            assert(std::isfinite(l) && std::isfinite(r));
            max_delta_underrun = std::max(max_delta_underrun, std::abs(l - prev_l));
            max_delta_underrun = std::max(max_delta_underrun, std::abs(r - prev_r));
            prev_l = l;
            prev_r = r;
        }
        yw_engine_get_snapshot(eng, &snap);
        if (snap.buffering) {
            entered_buffering = true;
            break;
        }
    }
    assert(entered_buffering);
    /* A hard amplitude cliff from a 330Hz 1.0 sine to 0.0 would jump up to ~1.0;
     * smooth micro-fade + proactive ramp keeps single-sample delta tiny! */
    assert(max_delta_underrun < 0.15f);

    /* Release stall and verify click-free resume */
    src.stall_after_initial.store(false, std::memory_order_release);
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
    float max_delta_resume = 0.0f;
    for (int i = 0; i < 10; ++i) {
        yw_engine_render_interleaved_f32(eng, buf.data(), kBlock);
        for (int32_t f = 0; f < kBlock; ++f) {
            const float l = buf[static_cast<size_t>(f) * 2];
            const float r = buf[static_cast<size_t>(f) * 2 + 1];
            max_delta_resume = std::max(max_delta_resume, std::abs(l - prev_l));
            max_delta_resume = std::max(max_delta_resume, std::abs(r - prev_r));
            prev_l = l;
            prev_r = r;
        }
    }
    assert(max_delta_resume < 0.15f);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_mid_block_underrun_click_free (max_underrun_delta=%.4f max_resume_delta=%.4f)\n",
                max_delta_underrun, max_delta_resume);
}

void test_retiring_overlap_headroom(const std::string& loud_a, const std::string& loud_b) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);
    yw_engine_load(eng, loud_a.c_str(), "", true, false, 0.0f, 0.0f, 30, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Settle Track A playback */
    std::vector<float> buf(2048 * 2, 0.0f);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);

    /* Preload loud Track B and promote with 150ms retiring fade */
    yw_engine_preload_next(eng, loud_b.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));
    yw_engine_load(eng, loud_b.c_str(), "", true, false, 0.0f, 0.0f, 31, 150.0f);

    /* Render 200ms (9600 frames) covering the entire 150ms overlap + headroom recovery */
    constexpr int32_t kTotal = 9600;
    std::vector<float> out(static_cast<size_t>(kTotal) * 2, 0.0f);
    yw_engine_render_interleaved_f32(eng, out.data(), kTotal);

    float peak = 0.0f;
    float max_step = 0.0f;
    for (int32_t i = 0; i < kTotal; ++i) {
        const float l = out[static_cast<size_t>(i) * 2];
        const float r = out[static_cast<size_t>(i) * 2 + 1];
        assert(std::isfinite(l) && std::isfinite(r));
        peak = std::max(peak, std::max(std::abs(l), std::abs(r)));
        if (i > 0) {
            max_step = std::max(max_step, std::abs(l - out[static_cast<size_t>(i - 1) * 2]));
            max_step = std::max(max_step, std::abs(r - out[static_cast<size_t>(i - 1) * 2 + 1]));
        }
    }
    /* Both tracks are 0.65 amplitude; without -3dB headroom sum hits 1.30 (clipped >= 0.99).
     * With smooth -3dB headroom ramp, peak stays cleanly below 0.98 with no step click! */
    assert(peak > 0.4f);
    assert(peak < 0.98f);
    assert(max_step < 0.15f);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_retiring_overlap_headroom (peak=%.4f max_step=%.4f)\n", peak, max_step);
}

struct SlowCancelHttpSource {
    std::vector<uint8_t> data;
    std::atomic<bool> cancelled{false};

    static yw_http_response_t read_cb(
        void* ud, uint64_t, const char*, const char*, int64_t offset, int64_t length, uint8_t* dst
    ) {
        auto* self = static_cast<SlowCancelHttpSource*>(ud);
        yw_http_response_t resp{};
        resp.http_status = 206;
        resp.accept_ranges = true;
        resp.total_length = static_cast<int64_t>(self->data.size());

        /* Hold prefetch request at offset >= 512KB and simulate a 120ms teardown delay on cancel */
        if (offset >= 524288) {
            while (!self->cancelled.load(std::memory_order_acquire)) {
                std::this_thread::sleep_for(std::chrono::milliseconds(5));
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(120));
            resp.error_code = YW_HTTP_CANCELLED;
            return resp;
        }

        if (offset >= resp.total_length) {
            resp.bytes_read = 0;
            resp.error_code = YW_HTTP_OK;
            return resp;
        }
        const int64_t n = std::min(resp.total_length - offset, length);
        std::memcpy(dst, self->data.data() + offset, static_cast<size_t>(n));
        resp.bytes_read = n;
        resp.error_code = YW_HTTP_OK;
        return resp;
    }

    static void cancel_cb(void* ud, uint64_t) {
        auto* self = static_cast<SlowCancelHttpSource*>(ud);
        self->cancelled.store(true, std::memory_order_release);
    }
};

void test_preload_hit_nonblocking_close(const std::string& wav_long, const std::string& track_b) {
    std::ifstream ifs(wav_long, std::ios::binary);
    SlowCancelHttpSource src;
    src.data.assign(std::istreambuf_iterator<char>(ifs), std::istreambuf_iterator<char>());
    assert(src.data.size() > 786432);

    yw_http_callbacks_t cb{&src, &SlowCancelHttpSource::read_cb, &SlowCancelHttpSource::cancel_cb};
    yw_engine_t* eng = yw_engine_create(&cb);
    yw_engine_set_output_format(eng, 48000, 2);

    /* Load slow-closing HTTP track A and let its prefetch enter the stalled offset >= 512KB */
    yw_engine_load(eng, "http://mock/slow_close.wav", "YaWaveTest", true, false, 0.0f, 0.0f, 40, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));
    std::this_thread::sleep_for(std::chrono::milliseconds(50));

    /* Preload local Track B */
    yw_engine_preload_next(eng, track_b.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));

    /* Switch to Track B with retire_fade_out_ms = 0 (forces immediate close path, NOT retiring fade!).
     * Because close_and_join() runs asynchronously on the reaper thread, load() MUST NOT block
     * for the 120ms HTTP teardown! */
    const auto t0 = std::chrono::steady_clock::now();
    yw_engine_load(eng, track_b.c_str(), "", true, false, 0.0f, 0.0f, 41, 0.0f);
    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(eng, &snap);
    const auto elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - t0
    ).count();

    assert(snap.status == YW_STATUS_PLAYING);
    assert(snap.active_gen_id == 41);
    assert(elapsed_ms < 40);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_preload_hit_nonblocking_close (load_ms=%lld ms)\n",
                static_cast<long long>(elapsed_ms));
}

void test_seekable_preload_reuse(const std::string& track_a, const std::string& track_b) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);

    yw_engine_load(eng, track_a.c_str(), "", true, false, 0.0f, 0.0f, 50, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    /* Preload Track B at start=0.0s */
    yw_engine_preload_next(eng, track_b.c_str(), "", false, 0.0f, 0.0f);
    assert(wait_preload_ready(eng));

    /* Upgrade preload to Crossfade at cueIn=1.5s -> reuses open deck via seek! */
    yw_engine_prepare_crossfade(eng, track_b.c_str(), "", false, 0.0f, 1.5f);
    assert(wait_preload_ready(eng));
    assert(yw_engine_commit_crossfade_if_ready(eng, 51));

    const int64_t pos_ms = yw_engine_exact_position_ms(eng);
    assert(pos_ms >= 1400 && pos_ms <= 1650);

    yw_engine_destroy(eng);
    std::printf("[PASS] test_seekable_preload_reuse (pos=%lld ms)\n", static_cast<long long>(pos_ms));
}

void test_karaoke_stem_blending(const std::string& active_track, const std::string& silent_stem) {
    yw_engine_t* eng = yw_engine_create(nullptr);
    yw_engine_set_output_format(eng, 48000, 2);

    yw_engine_load(eng, active_track.c_str(), "", true, false, 0.0f, 0.0f, 60, 0.0f);
    assert(wait_status(eng, YW_STATUS_PLAYING));

    std::vector<float> buf(2048 * 2, 0.0f);
    /* Settle fade-in and measure active track baseline RMS */
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    const float rms_full = block_rms(buf);
    assert(rms_full > 0.05f);

    /* Attach silent instrumental stem at vocal_level = 0.0 -> output should drop to near silence */
    yw_engine_set_karaoke_stem(eng, silent_stem.c_str(), 0.0f);

    /* Wait for karaoke stem deck to become ready (async open) */
    float rms_karaoke_zero = rms_full;
    for (int attempt = 0; attempt < 50; ++attempt) {
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
        yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
        rms_karaoke_zero = block_rms(buf);
        if (rms_karaoke_zero < 0.005f) break;
    }
    assert(rms_karaoke_zero < 0.005f);

    /* Set vocal_level = 0.5 -> output RMS should be ~50% of baseline */
    yw_engine_set_karaoke_vocal_level(eng, 0.5f);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048); /* settle 10ms ramp */
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    const float rms_half = block_rms(buf);
    assert(std::abs((rms_half / rms_full) - 0.5f) < 0.08f);

    /* Seek while karaoke stem is attached -> still blended at 0.5 */
    yw_engine_seek_to(eng, 0.5f);
    std::this_thread::sleep_for(std::chrono::milliseconds(40));
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    const float rms_after_seek = block_rms(buf);
    assert(std::abs((rms_after_seek / rms_full) - 0.5f) < 0.08f);

    /* Detach karaoke stem -> output smoothly returns to full active track */
    yw_engine_set_karaoke_stem(eng, nullptr, 1.0f);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    yw_engine_render_interleaved_f32(eng, buf.data(), 2048);
    const float rms_restored = block_rms(buf);
    assert(std::abs((rms_restored / rms_full) - 1.0f) < 0.08f);

    yw_engine_destroy(eng);
    std::printf(
        "[PASS] test_karaoke_stem_blending (full=%.3f zero=%.4f half=%.3f restored=%.3f)\n",
        rms_full, rms_karaoke_zero, rms_half, rms_restored
    );
}

}  // namespace

int main() {
    const fs::path tmp = fs::temp_directory_path() / ("yawave_engine_test_" + std::to_string(::getpid()));
    fs::create_directories(tmp);

    const std::string track_a = (tmp / "track_a.wav").string();
    const std::string track_b = (tmp / "track_b.wav").string();
    const std::string track_long = (tmp / "track_long.wav").string();
    const std::string loud_a = (tmp / "loud_a.wav").string();
    const std::string loud_b = (tmp / "loud_b.wav").string();
    const std::string loud_long = (tmp / "loud_long.wav").string();
    const std::string silent_stem = (tmp / "silent_stem.wav").string();
    assert(run_ffmpeg("-f lavfi -i sine=frequency=220:sample_rate=48000:duration=3 -ac 2 " + track_a));
    assert(run_ffmpeg("-f lavfi -i sine=frequency=660:sample_rate=48000:duration=3 -ac 2 " + track_b));
    assert(run_ffmpeg("-f lavfi -i sine=frequency=330:sample_rate=48000:duration=6 -ac 2 " + track_long));
    assert(run_ffmpeg("-f lavfi -i \"aevalsrc=0.65*sin(2*PI*220*t)|0.65*sin(2*PI*220*t):s=48000:d=3\" " + loud_a));
    assert(run_ffmpeg("-f lavfi -i \"aevalsrc=0.65*sin(2*PI*220*t)|0.65*sin(2*PI*220*t):s=48000:d=3\" " + loud_b));
    assert(run_ffmpeg("-f lavfi -i \"aevalsrc=0.80*sin(2*PI*330*t)|0.80*sin(2*PI*330*t):s=48000:d=6\" " + loud_long));
    assert(run_ffmpeg("-f lavfi -i anullsrc=r=48000:cl=stereo -t 6 " + silent_stem));

    test_preload_promotion_and_retire_fade(track_a, track_b);
    test_crossfade_dj_swap_and_pause_freeze(track_a, track_b);
    test_volume_eq_norm_bass_and_planar(track_a);
    test_buffering_clock_freeze(track_long);
    test_preload_next_does_not_clobber_pending_crossfade(track_a, track_b, track_long);
    test_mid_block_underrun_click_free(loud_long);
    test_retiring_overlap_headroom(loud_a, loud_b);
    test_preload_hit_nonblocking_close(track_long, track_b);
    test_seekable_preload_reuse(track_a, track_b);
    test_karaoke_stem_blending(track_long, silent_stem);

    fs::remove_all(tmp);
    return 0;
}
