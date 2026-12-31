#ifndef YAWAVE_AUDIO_H
#define YAWAVE_AUDIO_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct yw_engine yw_engine_t;
typedef struct yw_cancel_token yw_cancel_token_t;

typedef enum yw_status {
    YW_STATUS_IDLE = 0,
    YW_STATUS_LOADING = 1,
    YW_STATUS_PLAYING = 2,
    YW_STATUS_PAUSED = 3,
    YW_STATUS_ENDED = 4,
    YW_STATUS_ERROR = 5
} yw_status_t;

typedef enum yw_deck_role {
    YW_DECK_ACTIVE = 0,
    YW_DECK_OUTGOING = 1,
    YW_DECK_PRELOAD = 2
} yw_deck_role_t;

typedef enum yw_filter_mode {
    YW_FILTER_BYPASS = 0,
    YW_FILTER_HIGH_PASS = 1,
    YW_FILTER_LOW_PASS = 2,
    YW_FILTER_BAND_PASS = 3
} yw_filter_mode_t;

typedef enum yw_limiter_mode {
    YW_LIMITER_OFF = 0,
    YW_LIMITER_SOFT_TANH = 1,
    YW_LIMITER_CLUB_HARD = 2
} yw_limiter_mode_t;

typedef enum yw_http_error_code {
    YW_HTTP_OK = 0,
    YW_HTTP_CANCELLED = 1,
    YW_HTTP_TRANSIENT_IO = 2,
    YW_HTTP_FATAL_HTTP = 3
} yw_http_error_code_t;

typedef struct yw_http_response {
    int32_t http_status;
    int64_t total_length;   /* -1 if unknown */
    int64_t bytes_read;
    bool accept_ranges;
    int32_t error_code;     /* 0=ok, 1=cancelled, 2=transient_io, 3=fatal_http */
} yw_http_response_t;

typedef struct yw_http_callbacks {
    void* user_data;
    yw_http_response_t (*read_range)(
        void* user_data,
        uint64_t cancel_token_id,
        const char* url,
        const char* user_agent,
        int64_t offset,
        int64_t length,
        uint8_t* dst_buf
    );
    void (*cancel_request)(
        void* user_data,
        uint64_t cancel_token_id
    );
} yw_http_callbacks_t;

typedef struct yw_eq_settings {
    bool enabled;
    float preamp;
    float gains_db[10];
} yw_eq_settings_t;

typedef struct yw_deck_dsp_frame {
    bool enabled;
    float volume;
    float low_gain;
    float mid_gain;
    float high_gain;
    float low_cross_hz;
    float high_cross_hz;
    bool filter_order_24db;
    yw_filter_mode_t filter_mode;
    float filter_cutoff_hz;
    float filter_q;
    float playback_rate;
    bool preserve_pitch;
    float echo_wet;
    float echo_feedback;
    float echo_delay_ms;
    yw_limiter_mode_t limiter_mode;
    float limiter_ceiling_linear;
} yw_deck_dsp_frame_t;

typedef struct yw_engine_snapshot {
    yw_status_t status;
    bool buffering;
    bool has_audible_output;
    bool outgoing_active;
    bool preload_ready;
    bool preload_failed;
    int64_t active_gen_id;
    int64_t position_ms;
    int64_t duration_ms;
    int64_t buffered_ms;
    float playback_rate;
    char audio_codec[16];
    char error_message[256];
    char preload_codec[16];
    int64_t preload_duration_ms;
    char preload_error[256];
} yw_engine_snapshot_t;

typedef struct yw_bass_sample {
    float rms_low;
    float rms_mid;
    float dt_sec;
} yw_bass_sample_t;

/* Lifecycle */
yw_engine_t* yw_engine_create(const yw_http_callbacks_t* http_callbacks);
void yw_engine_destroy(yw_engine_t* engine);
void yw_engine_set_output_format(yw_engine_t* engine, int32_t sample_rate, int32_t channels);
void yw_engine_set_output_latency_ms(yw_engine_t* engine, float latency_ms);

/* Real-time audio render (strictly lock-free, allocation-free, syscall-free) */
int32_t yw_engine_render_interleaved_f32(
    yw_engine_t* engine,
    float* out_interleaved,
    int32_t frame_count
);
int32_t yw_engine_render_planar_f32(
    yw_engine_t* engine,
    float* out_left,
    float* out_right,
    int32_t frame_count
);

/* Track loading, preloading, and crossfade transitions */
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
);
void yw_engine_preload_next(
    yw_engine_t* engine,
    const char* url,
    const char* user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
);
void yw_engine_clear_preload(yw_engine_t* engine);
void yw_engine_prepare_crossfade(
    yw_engine_t* engine,
    const char* url,
    const char* user_agent,
    bool expect_flac,
    float normalization_db,
    float start_position_sec
);
bool yw_engine_commit_crossfade_if_ready(yw_engine_t* engine, int64_t new_gen_id);
void yw_engine_finish_crossfade(yw_engine_t* engine);

/* Transport & DSP parameters */
void yw_engine_play(yw_engine_t* engine);
void yw_engine_pause(yw_engine_t* engine);
void yw_engine_stop(yw_engine_t* engine);
void yw_engine_seek_to(yw_engine_t* engine, float position_sec);
void yw_engine_set_volume(yw_engine_t* engine, float volume_0_to_1);
void yw_engine_set_muted(yw_engine_t* engine, bool muted);
void yw_engine_set_duck_gain(yw_engine_t* engine, float duck_gain);
void yw_engine_set_normalize_enabled(yw_engine_t* engine, bool enabled);
void yw_engine_set_track_normalization_db(yw_engine_t* engine, float gain_db);
void yw_engine_set_playback_rate(yw_engine_t* engine, float rate, bool preserve_pitch);
void yw_engine_set_equalizer(yw_engine_t* engine, const yw_eq_settings_t* settings);
void yw_engine_set_deck_dsp_frame(
    yw_engine_t* engine,
    yw_deck_role_t role,
    const yw_deck_dsp_frame_t* frame
);
void yw_engine_set_pair_headroom(yw_engine_t* engine, float headroom_linear);
void yw_engine_set_bass_tap_enabled(yw_engine_t* engine, bool enabled);
void yw_engine_set_karaoke_stem(
    yw_engine_t* engine,
    const char* inst_wav_path,
    float vocal_level
);
void yw_engine_set_karaoke_vocal_level(yw_engine_t* engine, float vocal_level_0_to_1);

/* Polling & telemetry */
void yw_engine_get_snapshot(yw_engine_t* engine, yw_engine_snapshot_t* out_snapshot);
int64_t yw_engine_exact_position_ms(yw_engine_t* engine);
int32_t yw_engine_drain_bass_samples(
    yw_engine_t* engine,
    yw_bass_sample_t* out_samples,
    int32_t max_count
);

/* Callback receiving decoded mono S16LE PCM chunks for track analysis.
   Return true to continue decoding, false to cancel early. */
typedef bool (*yw_analyze_pcm_cb_t)(
    void* user_data,
    const int16_t* samples,
    int32_t sample_count
);

/* Cancellation token for interrupting long-running operations (e.g. track analysis). */
yw_cancel_token_t* yw_cancel_token_create(void);
void yw_cancel_token_cancel(yw_cancel_token_t* token);
void yw_cancel_token_destroy(yw_cancel_token_t* token);

/* Decodes url (local file or HTTP via http_callbacks) to mono S16LE at target_sample_rate
   (e.g. 8000 Hz) and streams chunks to on_pcm.
   cancel_token is optional (may be NULL) and allows immediate cancellation from another thread.
   Returns 0 on complete decode, 1 if cancelled, negative on open/decode error. */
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
);

/* Decodes url (local file or HTTP via http_callbacks) to interleaved stereo S16LE at
   target_sample_rate (e.g. 44100 Hz) and streams chunks (sample_count = frames * 2) to on_pcm.
   Returns 0 on complete decode, 1 if cancelled, negative on open/decode error. */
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
);

#ifdef __cplusplus
}
#endif

#endif /* YAWAVE_AUDIO_H */
