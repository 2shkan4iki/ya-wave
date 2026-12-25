#ifndef YAWAVE_ANDROID_AUDIO_ENGINE_H
#define YAWAVE_ANDROID_AUDIO_ENGINE_H

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <thread>

#include <oboe/Oboe.h>

#include "yawave_audio.h"

namespace yw::android {

class AndroidAudioEngine final
    : public oboe::AudioStreamDataCallback,
      public oboe::AudioStreamErrorCallback {
public:
    explicit AndroidAudioEngine(const yw_http_callbacks_t* http_callbacks);
    ~AndroidAudioEngine() override;

    AndroidAudioEngine(const AndroidAudioEngine&) = delete;
    AndroidAudioEngine& operator=(const AndroidAudioEngine&) = delete;

    yw_engine_t* core() const noexcept { return engine_; }

    void ensureStarted();
    void allowIdleSleep();
    int64_t estimatedLatencyMs() const noexcept;

    // oboe::AudioStreamDataCallback (real-time audio thread: strictly lock-free, alloc-free, JNI-free)
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
    ) override;

    // oboe::AudioStreamErrorCallback
    void onErrorAfterClose(oboe::AudioStream* oldStream, oboe::Result error) override;

private:
    bool openStreamLocked();
    void closeStreamLocked();
    void refreshLatencyLocked();
    void reopenWorkerLoop();

    yw_engine_t* engine_{nullptr};

    mutable std::mutex stream_mutex_;
    std::shared_ptr<oboe::AudioStream> stream_;

    std::atomic<bool> desired_running_{false};
    std::atomic<bool> shutting_down_{false};
    std::atomic<int64_t> cached_latency_ms_{0};

    std::mutex reopen_mutex_;
    std::condition_variable reopen_cv_;
    bool reopen_requested_{false};
    bool reopen_thread_stop_{false};
    std::thread reopen_thread_;
};

}  // namespace yw::android

#endif  // YAWAVE_ANDROID_AUDIO_ENGINE_H
