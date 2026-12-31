#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

#include "io/stream_source.h"
#include "yawave_audio.h"

namespace yw {

class CancelToken final {
public:
    void cancel() {
        std::shared_ptr<StreamSource> active;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            cancelled_.store(true, std::memory_order_release);
            active = stream_.lock();
        }
        if (active) {
            active->cancel();
        }
    }

    bool is_cancelled() const noexcept {
        return cancelled_.load(std::memory_order_acquire);
    }

    void attach(const std::shared_ptr<StreamSource>& stream) {
        bool already_cancelled = false;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stream_ = stream;
            already_cancelled = cancelled_.load(std::memory_order_acquire);
        }
        if (already_cancelled && stream) {
            stream->cancel();
        }
    }

    void detach() {
        std::lock_guard<std::mutex> lock(mutex_);
        stream_.reset();
    }

private:
    std::atomic<bool> cancelled_{false};
    mutable std::mutex mutex_;
    std::weak_ptr<StreamSource> stream_;
};

/**
 * Decodes url (local file or HTTP via http_callbacks) to mono S16LE at
 * target_sample_rate (clamped to 4000..48000, default 8000 if <= 0) and streams
 * chunks to on_pcm.
 *
 * Returns:
 *   0 on complete decode
 *   1 if cancelled early by on_pcm returning false or by cancel_token
 *   negative on invalid argument or open/decode error
 */
int32_t analyze_audio_mono_s16le(
    const std::string& url,
    const std::string& user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    CancelToken* cancel_token,
    char* out_error,
    size_t out_error_size
);

int32_t analyze_audio_stereo_s16le(
    const std::string& url,
    const std::string& user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    CancelToken* cancel_token,
    char* out_error,
    size_t out_error_size
);

}  // namespace yw
