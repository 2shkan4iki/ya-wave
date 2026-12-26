#ifndef YAWAVE_DESKTOP_AUDIO_ENGINE_H
#define YAWAVE_DESKTOP_AUDIO_ENGINE_H

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <thread>

#include <miniaudio.h>

#include "yawave_audio.h"

namespace yw::desktop {

class DesktopAudioEngine final {
public:
    explicit DesktopAudioEngine(const yw_http_callbacks_t* http_callbacks);
    ~DesktopAudioEngine();

    DesktopAudioEngine(const DesktopAudioEngine&) = delete;
    DesktopAudioEngine& operator=(const DesktopAudioEngine&) = delete;
    DesktopAudioEngine(DesktopAudioEngine&&) = delete;
    DesktopAudioEngine& operator=(DesktopAudioEngine&&) = delete;

    yw_engine_t* core() const noexcept { return engine_; }

    void ensureStarted();
    void allowIdleSleep();
    int64_t estimatedLatencyMs() const noexcept;

private:
    // Real-time audio callback (strictly lock-free, allocation-free, JNI-free).
    static void onDataCallback(
        ma_device* pDevice,
        void* pOutput,
        const void* pInput,
        ma_uint32 frameCount
    );

    static void onNotificationCallback(const ma_device_notification* pNotification);

    void renderAudio(void* pOutput, ma_uint32 frameCount) noexcept;
    void handleNotification(ma_device_notification_type type);

    bool initContextLocked(bool force_null_backend);
    void uninitContextLocked();
    bool openDeviceLocked();
    void closeDeviceLocked();
    void refreshLatencyLocked();
    void reopenWorkerLoop();

    yw_engine_t* engine_{nullptr};

    mutable std::mutex device_mutex_;
    ma_context context_{};
    bool context_initialized_{false};
    bool using_null_backend_{false};
    ma_device device_{};
    bool device_initialized_{false};

    std::atomic<bool> desired_running_{false};
    std::atomic<bool> shutting_down_{false};
    std::atomic<bool> ignoring_notifications_{false};
    std::atomic<int64_t> cached_latency_ms_{0};

    std::mutex reopen_mutex_;
    std::condition_variable reopen_cv_;
    bool reopen_requested_{false};
    bool refresh_requested_{false};
    bool reopen_thread_stop_{false};
    std::thread reopen_thread_;
};

}  // namespace yw::desktop

#endif  // YAWAVE_DESKTOP_AUDIO_ENGINE_H
