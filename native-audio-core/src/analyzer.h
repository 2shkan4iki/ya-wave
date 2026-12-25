#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

#include "yawave_audio.h"

namespace yw {

/**
 * Decodes url (local file or HTTP via http_callbacks) to mono S16LE at
 * target_sample_rate (clamped to 4000..48000, default 8000 if <= 0) and streams
 * chunks to on_pcm.
 *
 * Returns:
 *   0 on complete decode
 *   1 if cancelled early by on_pcm returning false
 *   negative on invalid argument or open/decode error
 */
int32_t analyze_audio_mono_s16le(
    const std::string& url,
    const std::string& user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    char* out_error,
    size_t out_error_size
);

}  // namespace yw
