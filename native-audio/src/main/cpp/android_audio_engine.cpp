#include "android_audio_engine.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <cstring>

namespace yw::android {

namespace {
constexpr const char* kLogTag = "YaWaveAudio";
constexpr int32_t kDefaultSampleRate = 48000;
constexpr int32_t kOutputChannels = 2;
}  // namespace

oboe::DataCallbackResult AndroidAudioEngine::CallbackProxy::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames
) {
    AndroidAudioEngine* owner = rt_owner.load(std::memory_order_acquire);
    if (!owner) {
        if (audioData && numFrames > 0) {
            std::memset(
                audioData,
                0,
                static_cast<size_t>(numFrames) * static_cast<size_t>(kOutputChannels) * sizeof(float)
            );
        }
        return oboe::DataCallbackResult::Stop;
    }
    return owner->onAudioReady(audioStream, audioData, numFrames);
}

void AndroidAudioEngine::CallbackProxy::onErrorAfterClose(
    oboe::AudioStream* oldStream,
    oboe::Result error
) {
    std::lock_guard<std::mutex> lock(error_mutex);
    if (!error_owner) {
        return;
    }
    error_owner->onErrorAfterClose(oldStream, error);
}

AndroidAudioEngine::AndroidAudioEngine(const yw_http_callbacks_t* http_callbacks)
    : engine_(yw_engine_create(http_callbacks)),
      proxy_(std::make_shared<CallbackProxy>(this)) {
    if (engine_) {
        yw_engine_set_output_format(engine_, kDefaultSampleRate, kOutputChannels);
    }
    reopen_thread_ = std::thread(&AndroidAudioEngine::reopenWorkerLoop, this);
}

AndroidAudioEngine::~AndroidAudioEngine() {
    shutting_down_.store(true, std::memory_order_release);
    desired_running_.store(false, std::memory_order_release);

    {
        std::lock_guard<std::mutex> lock(reopen_mutex_);
        reopen_thread_stop_ = true;
    }
    reopen_cv_.notify_all();
    if (reopen_thread_.joinable()) {
        reopen_thread_.join();
    }

    // Detach error callback before closing Oboe stream so any concurrent or late
    // onErrorAfterClose on Oboe's error thread is a safe no-op.
    if (proxy_) {
        std::lock_guard<std::mutex> lock(proxy_->error_mutex);
        proxy_->error_owner = nullptr;
    }

    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        closeStreamLocked();
    }

    if (proxy_) {
        proxy_->rt_owner.store(nullptr, std::memory_order_release);
    }

    if (engine_) {
        yw_engine_destroy(engine_);
        engine_ = nullptr;
    }
}

bool AndroidAudioEngine::openStreamLocked() {
    closeStreamLocked();

    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::None)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(proxy_)
        ->setErrorCallback(proxy_);

    std::shared_ptr<oboe::AudioStream> new_stream;
    const oboe::Result res = builder.openStream(new_stream);
    if (res != oboe::Result::OK || !new_stream) {
        __android_log_print(
            ANDROID_LOG_ERROR,
            kLogTag,
            "Failed to open Oboe output stream: %s",
            oboe::convertToText(res)
        );
        return false;
    }

    stream_ = std::move(new_stream);
    const int32_t sample_rate =
        stream_->getSampleRate() > 0 ? stream_->getSampleRate() : kDefaultSampleRate;
    const int32_t frames_per_burst = stream_->getFramesPerBurst();
    const int32_t capacity = stream_->getBufferCapacityInFrames();
    if (frames_per_burst > 0 && capacity > 0) {
        const int32_t min_frames = std::min(2 * frames_per_burst, capacity);
        const int32_t desired_frames = std::max(4 * frames_per_burst, sample_rate * 50 / 1000);
        const int32_t target_frames = std::clamp(desired_frames, min_frames, capacity);
        stream_->setBufferSizeInFrames(target_frames);
    }
    __android_log_print(
        ANDROID_LOG_INFO,
        kLogTag,
        "Opened Oboe stream: perf=%s burst=%d bufSize=%d bufCap=%d sr=%d",
        oboe::convertToText(stream_->getPerformanceMode()),
        frames_per_burst,
        stream_->getBufferSizeInFrames(),
        capacity,
        sample_rate
    );
    if (engine_) {
        yw_engine_set_output_format(engine_, sample_rate, kOutputChannels);
    }
    refreshLatencyLocked();
    return true;
}

void AndroidAudioEngine::closeStreamLocked() {
    if (!stream_) {
        return;
    }
    stream_->requestStop();
    stream_->close();
    stream_.reset();
}

void AndroidAudioEngine::refreshLatencyLocked() {
    if (!stream_) {
        return;
    }

    double latency_ms = 0.0;
    const auto calculated = stream_->calculateLatencyMillis();
    if (calculated && calculated.value() > 0.0) {
        latency_ms = calculated.value();
    } else {
        const int32_t sr = stream_->getSampleRate();
        const int32_t buf_frames = stream_->getBufferSizeInFrames();
        if (sr > 0 && buf_frames > 0) {
            latency_ms = (static_cast<double>(buf_frames) * 1000.0) / static_cast<double>(sr);
        }
    }

    if (latency_ms > 0.0) {
        cached_latency_ms_.store(
            static_cast<int64_t>(std::llround(latency_ms)),
            std::memory_order_relaxed
        );
        if (engine_) {
            yw_engine_set_output_latency_ms(engine_, static_cast<float>(latency_ms));
        }
    }
}

void AndroidAudioEngine::ensureStarted() {
    if (shutting_down_.load(std::memory_order_acquire)) {
        return;
    }
    desired_running_.store(true, std::memory_order_release);

    std::lock_guard<std::mutex> lock(stream_mutex_);
    if (!stream_) {
        if (!openStreamLocked()) {
            return;
        }
    } else {
        const oboe::StreamState state = stream_->getState();
        if (state == oboe::StreamState::Closed ||
            state == oboe::StreamState::Closing ||
            state == oboe::StreamState::Disconnected) {
            if (!openStreamLocked()) {
                return;
            }
        }
    }

    if (!stream_) {
        return;
    }

    const oboe::StreamState state = stream_->getState();
    if (state != oboe::StreamState::Started && state != oboe::StreamState::Starting) {
        oboe::Result res = stream_->requestStart();
        if (res != oboe::Result::OK) {
            __android_log_print(
                ANDROID_LOG_WARN,
                kLogTag,
                "Oboe requestStart failed (%s); reopening stream",
                oboe::convertToText(res)
            );
            if (openStreamLocked() && stream_) {
                stream_->requestStart();
            }
        }
    }
    refreshLatencyLocked();
}

void AndroidAudioEngine::allowIdleSleep() {
    desired_running_.store(false, std::memory_order_release);

    std::lock_guard<std::mutex> lock(stream_mutex_);
    if (!stream_) {
        return;
    }
    const oboe::StreamState state = stream_->getState();
    if (state == oboe::StreamState::Started || state == oboe::StreamState::Starting) {
        const oboe::Result res = stream_->requestPause();
        if (res != oboe::Result::OK) {
            __android_log_print(
                ANDROID_LOG_WARN,
                kLogTag,
                "Oboe requestPause failed: %s",
                oboe::convertToText(res)
            );
        }
    }
}

int64_t AndroidAudioEngine::estimatedLatencyMs() const noexcept {
    return cached_latency_ms_.load(std::memory_order_relaxed);
}

oboe::DataCallbackResult AndroidAudioEngine::onAudioReady(
    oboe::AudioStream* /*audioStream*/,
    void* audioData,
    int32_t numFrames
) {
    if (!audioData || numFrames <= 0) {
        return oboe::DataCallbackResult::Continue;
    }
    auto* out = static_cast<float*>(audioData);
    const size_t total_bytes =
        static_cast<size_t>(numFrames) * static_cast<size_t>(kOutputChannels) * sizeof(float);
    if (!engine_) {
        std::memset(out, 0, total_bytes);
        return oboe::DataCallbackResult::Continue;
    }
    const int32_t rendered = yw_engine_render_interleaved_f32(engine_, out, numFrames);
    if (rendered <= 0) {
        std::memset(out, 0, total_bytes);
    } else if (rendered < numFrames) {
        const size_t offset_floats =
            static_cast<size_t>(rendered) * static_cast<size_t>(kOutputChannels);
        const size_t remaining_bytes =
            static_cast<size_t>(numFrames - rendered) * static_cast<size_t>(kOutputChannels) * sizeof(float);
        std::memset(out + offset_floats, 0, remaining_bytes);
    }
    return oboe::DataCallbackResult::Continue;
}

void AndroidAudioEngine::onErrorAfterClose(
    oboe::AudioStream* /*oldStream*/,
    oboe::Result error
) {
    if (shutting_down_.load(std::memory_order_acquire)) {
        return;
    }
    __android_log_print(
        ANDROID_LOG_WARN,
        kLogTag,
        "Oboe stream error after close (%s); scheduling reopen",
        oboe::convertToText(error)
    );
    {
        std::lock_guard<std::mutex> lock(reopen_mutex_);
        reopen_requested_ = true;
    }
    reopen_cv_.notify_one();
}

void AndroidAudioEngine::reopenWorkerLoop() {
    while (true) {
        {
            std::unique_lock<std::mutex> lock(reopen_mutex_);
            reopen_cv_.wait(lock, [this]() {
                return reopen_thread_stop_ || reopen_requested_;
            });
            if (reopen_thread_stop_) {
                return;
            }
            reopen_requested_ = false;
        }

        if (shutting_down_.load(std::memory_order_acquire)) {
            return;
        }

        std::lock_guard<std::mutex> lock(stream_mutex_);
        if (shutting_down_.load(std::memory_order_acquire)) {
            return;
        }
        if (!desired_running_.load(std::memory_order_acquire)) {
            closeStreamLocked();
            continue;
        }
        if (openStreamLocked() && stream_) {
            const oboe::Result res = stream_->requestStart();
            if (res != oboe::Result::OK) {
                __android_log_print(
                    ANDROID_LOG_ERROR,
                    kLogTag,
                    "Failed to restart reopened Oboe stream: %s",
                    oboe::convertToText(res)
                );
            } else {
                refreshLatencyLocked();
            }
        }
    }
}

}  // namespace yw::android
