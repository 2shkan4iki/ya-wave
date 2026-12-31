#include "yawave_audio.h"

#include <string>

#include "analyzer.h"
#include "engine.h"

struct yw_engine {
    yw::AudioEngine impl;

    explicit yw_engine(const yw_http_callbacks_t* cb) : impl(cb) {}
};

struct yw_cancel_token {
    yw::CancelToken impl;
};

namespace {
std::string safe_str(const char* s) {
    return s ? std::string(s) : std::string();
}
}  // namespace

extern "C" {

yw_engine_t* yw_engine_create(const yw_http_callbacks_t* http_callbacks) {
    return new yw_engine(http_callbacks);
}

void yw_engine_destroy(yw_engine_t* engine) {
    delete engine;
}

void yw_engine_set_output_format(yw_engine_t* engine, int32_t sample_rate, int32_t channels) {
    if (!engine) return;
    engine->impl.set_output_format(sample_rate, channels);
}

void yw_engine_set_output_latency_ms(yw_engine_t* engine, float latency_ms) {
    if (!engine) return;
    engine->impl.set_output_latency_ms(latency_ms);
}

int32_t yw_engine_render_interleaved_f32(
    yw_engine_t* engine,
    float* out_interleaved,
    int32_t frame_count
) {
    if (!engine) return 0;
    return engine->impl.render_interleaved_f32(out_interleaved, frame_count);
}

int32_t yw_engine_render_planar_f32(
    yw_engine_t* engine,
    float* out_left,
    float* out_right,
    int32_t frame_count
) {
    if (!engine) return 0;
    return engine->impl.render_planar_f32(out_left, out_right, frame_count);
}

void yw_engine_load(
    yw_engine_t* engine,
    const char* url,
    const char* user_agent,
    bool auto_play,
    bool expect_flac,
    float normalization_db,
    float start_position_sec,
    int64_t gen_id,
    float retire_fade_out_ms
) {
    if (!engine) return;
    engine->impl.load(
        safe_str(url),
        safe_str(user_agent),
        auto_play,
        expect_flac,
        normalization_db,
        start_position_sec,
        gen_id,
        retire_fade_out_ms
    );
}

void yw_engine_preload_next(
    yw_engine_t* engine,
    const char* url,
    const char* user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
) {
    if (!engine) return;
    engine->impl.preload_next(
        safe_str(url),
        safe_str(user_agent),
        expect_flac,
        normalization_db,
        start_position_sec
    );
}

void yw_engine_clear_preload(yw_engine_t* engine) {
    if (!engine) return;
    engine->impl.clear_preload();
}

void yw_engine_prepare_crossfade(
    yw_engine_t* engine,
    const char* url,
    const char* user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
) {
    if (!engine) return;
    engine->impl.prepare_crossfade(
        safe_str(url),
        safe_str(user_agent),
        expect_flac,
        normalization_db,
        start_position_sec
    );
}

bool yw_engine_commit_crossfade_if_ready(yw_engine_t* engine, int64_t new_gen_id) {
    if (!engine) return false;
    return engine->impl.commit_crossfade_if_ready(new_gen_id);
}

void yw_engine_finish_crossfade(yw_engine_t* engine) {
    if (!engine) return;
    engine->impl.finish_crossfade();
}

void yw_engine_play(yw_engine_t* engine) {
    if (!engine) return;
    engine->impl.play();
}

void yw_engine_pause(yw_engine_t* engine) {
    if (!engine) return;
    engine->impl.pause();
}

void yw_engine_stop(yw_engine_t* engine) {
    if (!engine) return;
    engine->impl.stop();
}

void yw_engine_seek_to(yw_engine_t* engine, float position_sec) {
    if (!engine) return;
    engine->impl.seek_to(position_sec);
}

void yw_engine_set_volume(yw_engine_t* engine, float volume_0_to_1) {
    if (!engine) return;
    engine->impl.set_volume(volume_0_to_1);
}

void yw_engine_set_muted(yw_engine_t* engine, bool muted) {
    if (!engine) return;
    engine->impl.set_muted(muted);
}

void yw_engine_set_duck_gain(yw_engine_t* engine, float duck_gain) {
    if (!engine) return;
    engine->impl.set_duck_gain(duck_gain);
}

void yw_engine_set_normalize_enabled(yw_engine_t* engine, bool enabled) {
    if (!engine) return;
    engine->impl.set_normalize_enabled(enabled);
}

void yw_engine_set_track_normalization_db(yw_engine_t* engine, float gain_db) {
    if (!engine) return;
    engine->impl.set_track_normalization_db(gain_db);
}

void yw_engine_set_playback_rate(yw_engine_t* engine, float rate, bool preserve_pitch) {
    if (!engine) return;
    engine->impl.set_playback_rate(rate, preserve_pitch);
}

void yw_engine_set_equalizer(yw_engine_t* engine, const yw_eq_settings_t* settings) {
    if (!engine) return;
    engine->impl.set_equalizer(settings);
}

void yw_engine_set_deck_dsp_frame(
    yw_engine_t* engine,
    yw_deck_role_t role,
    const yw_deck_dsp_frame_t* frame
) {
    if (!engine) return;
    engine->impl.set_deck_dsp_frame(role, frame);
}

void yw_engine_set_pair_headroom(yw_engine_t* engine, float headroom_linear) {
    if (!engine) return;
    engine->impl.set_pair_headroom(headroom_linear);
}

void yw_engine_set_bass_tap_enabled(yw_engine_t* engine, bool enabled) {
    if (!engine) return;
    engine->impl.set_bass_tap_enabled(enabled);
}

void yw_engine_set_karaoke_stem(
    yw_engine_t* engine,
    const char* inst_wav_path,
    float vocal_level
) {
    if (!engine) return;
    engine->impl.set_karaoke_stem(safe_str(inst_wav_path), vocal_level);
}

void yw_engine_set_karaoke_vocal_level(yw_engine_t* engine, float vocal_level_0_to_1) {
    if (!engine) return;
    engine->impl.set_karaoke_vocal_level(vocal_level_0_to_1);
}

void yw_engine_get_snapshot(yw_engine_t* engine, yw_engine_snapshot_t* out_snapshot) {
    if (!engine || !out_snapshot) return;
    engine->impl.get_snapshot(out_snapshot);
}

int64_t yw_engine_exact_position_ms(yw_engine_t* engine) {
    if (!engine) return 0;
    return engine->impl.exact_position_ms();
}

int32_t yw_engine_drain_bass_samples(
    yw_engine_t* engine,
    yw_bass_sample_t* out_samples,
    int32_t max_count
) {
    if (!engine) return 0;
    return engine->impl.drain_bass_samples(out_samples, max_count);
}

yw_cancel_token_t* yw_cancel_token_create(void) {
    return new yw_cancel_token();
}

void yw_cancel_token_cancel(yw_cancel_token_t* token) {
    if (!token) return;
    token->impl.cancel();
}

void yw_cancel_token_destroy(yw_cancel_token_t* token) {
    delete token;
}

int32_t yw_analyze_audio_mono_s16le(
    const char* url,
    const char* user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    yw_cancel_token_t* cancel_token,
    char* out_error,
    size_t out_error_size
) {
    return yw::analyze_audio_mono_s16le(
        safe_str(url),
        safe_str(user_agent),
        target_sample_rate,
        http_callbacks,
        on_pcm,
        on_pcm_user_data,
        cancel_token ? &cancel_token->impl : nullptr,
        out_error,
        out_error_size
    );
}

int32_t yw_analyze_audio_stereo_s16le(
    const char* url,
    const char* user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    yw_cancel_token_t* cancel_token,
    char* out_error,
    size_t out_error_size
) {
    return yw::analyze_audio_stereo_s16le(
        safe_str(url),
        safe_str(user_agent),
        target_sample_rate,
        http_callbacks,
        on_pcm,
        on_pcm_user_data,
        cancel_token ? &cancel_token->impl : nullptr,
        out_error,
        out_error_size
    );
}

}  // extern "C"
