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

class AndroidAudioEngine final {
public:
    explicit AndroidAudioEngine(const yw_http_callbacks_t* http_callbacks);
    ~AndroidAudioEngine();

    AndroidAudioEngine(const AndroidAudioEngine&) = delete;
    AndroidAudioEngine& operator=(const AndroidAudioEngine&) = delete;

    yw_engine_t* core() const noexcept { return engine_; }

    void ensureStarted();
    void allowIdleSleep();
    int64_t estimatedLatencyMs() const noexcept;

private:
    struct CallbackProxy final
        : public oboe::AudioStreamDataCallback,
          public oboe::AudioStreamErrorCallback {
        explicit CallbackProxy(AndroidAudioEngine* owner) noexcept
            : rt_owner(owner), error_owner(owner) {}

        std::atomic<AndroidAudioEngine*> rt_owner{nullptr};
        std::mutex error_mutex;
        AndroidAudioEngine* error_owner{nullptr};

        oboe::DataCallbackResult onAudioReady(
            oboe::AudioStream* audioStream,
            void* audioData,
            int32_t numFrames
        ) override;

        void onErrorAfterClose(
            oboe::AudioStream* oldStream,
            oboe::Result error
        ) override;
    };

    // Real-time audio callback (strictly lock-free, alloc-free, JNI-free)
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
    );

    void onErrorAfterClose(oboe::AudioStream* oldStream, oboe::Result error);

    bool openStreamLocked();
    void closeStreamLocked();
    void refreshLatencyLocked();
    void reopenWorkerLoop();

    yw_engine_t* engine_{nullptr};
    std::shared_ptr<CallbackProxy> proxy_;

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
