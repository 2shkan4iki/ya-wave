#include "desktop_audio_engine.h"

#include <chrono>
#include <cmath>
#include <cstring>

namespace yw::desktop {

namespace {
constexpr int32_t kDefaultSampleRate = 48000;
constexpr int32_t kOutputChannels = 2;
constexpr ma_uint32 kPeriodSizeMs = 10;
constexpr int kMaxReopenRetries = 3;
constexpr auto kReopenRetryBackoff = std::chrono::milliseconds(200);

struct ScopedIgnoreNotifications final {
    std::atomic<bool>& flag;
    bool prev;

    explicit ScopedIgnoreNotifications(std::atomic<bool>& f)
        : flag(f), prev(f.exchange(true, std::memory_order_acq_rel)) {}

    ~ScopedIgnoreNotifications() {
        flag.store(prev, std::memory_order_release);
    }

    ScopedIgnoreNotifications(const ScopedIgnoreNotifications&) = delete;
    ScopedIgnoreNotifications& operator=(const ScopedIgnoreNotifications&) = delete;
};
}  // namespace

DesktopAudioEngine::DesktopAudioEngine(const yw_http_callbacks_t* http_callbacks)
    : engine_(yw_engine_create(http_callbacks)) {
    if (engine_) {
        yw_engine_set_output_format(engine_, kDefaultSampleRate, kOutputChannels);
    }
    {
        std::lock_guard<std::mutex> lock(device_mutex_);
        initContextLocked(false);
    }
    reopen_thread_ = std::thread(&DesktopAudioEngine::reopenWorkerLoop, this);
}

DesktopAudioEngine::~DesktopAudioEngine() {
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

    {
        std::lock_guard<std::mutex> lock(device_mutex_);
        closeDeviceLocked();
        uninitContextLocked();
    }

    if (engine_) {
        yw_engine_destroy(engine_);
        engine_ = nullptr;
    }
}

bool DesktopAudioEngine::initContextLocked(bool force_null_backend) {
    uninitContextLocked();

    ma_context_config ctx_cfg = ma_context_config_init();
    ctx_cfg.pulse.pApplicationName = "YaWave";
    ctx_cfg.jack.pClientName = "YaWave";

    if (!force_null_backend) {
        if (ma_context_init(nullptr, 0, &ctx_cfg, &context_) == MA_SUCCESS) {
            context_initialized_ = true;
            using_null_backend_ = (context_.backend == ma_backend_null);
            return true;
        }
    }

    const ma_backend null_backends[] = {ma_backend_null};
    if (ma_context_init(null_backends, 1, &ctx_cfg, &context_) == MA_SUCCESS) {
        context_initialized_ = true;
        using_null_backend_ = true;
        return true;
    }

    return false;
}

void DesktopAudioEngine::uninitContextLocked() {
    if (!context_initialized_) {
        return;
    }
    ma_context_uninit(&context_);
    context_initialized_ = false;
    using_null_backend_ = false;
}

bool DesktopAudioEngine::openDeviceLocked() {
    ScopedIgnoreNotifications ignore(ignoring_notifications_);
    closeDeviceLocked();

    if (!context_initialized_) {
        if (!initContextLocked(false)) {
            return false;
        }
    }

    ma_device_config dev_cfg = ma_device_config_init(ma_device_type_playback);
    dev_cfg.playback.format = ma_format_f32;
    dev_cfg.playback.channels = static_cast<ma_uint32>(kOutputChannels);
    dev_cfg.sampleRate = using_null_backend_ ? static_cast<ma_uint32>(kDefaultSampleRate) : 0u;
    dev_cfg.periodSizeInMilliseconds = kPeriodSizeMs;
    dev_cfg.dataCallback = &DesktopAudioEngine::onDataCallback;
    dev_cfg.notificationCallback = &DesktopAudioEngine::onNotificationCallback;
    dev_cfg.pUserData = this;

    ma_result res = ma_device_init(&context_, &dev_cfg, &device_);
    if (res != MA_SUCCESS && !using_null_backend_) {
        // Headless environment (e.g. CI container with no audio server/devices):
        // gracefully fall back to miniaudio's null backend.
        if (initContextLocked(true)) {
            dev_cfg.sampleRate = static_cast<ma_uint32>(kDefaultSampleRate);
            res = ma_device_init(&context_, &dev_cfg, &device_);
        }
    }

    if (res != MA_SUCCESS) {
        return false;
    }

    device_initialized_ = true;

    const int32_t sample_rate =
        device_.sampleRate > 0 ? static_cast<int32_t>(device_.sampleRate) : kDefaultSampleRate;
    if (engine_) {
        yw_engine_set_output_format(engine_, sample_rate, kOutputChannels);
    }
    refreshLatencyLocked();
    return true;
}

void DesktopAudioEngine::closeDeviceLocked() {
    if (!device_initialized_) {
        return;
    }
    ScopedIgnoreNotifications ignore(ignoring_notifications_);
    ma_device_uninit(&device_);
    device_initialized_ = false;
}

void DesktopAudioEngine::refreshLatencyLocked() {
    if (!device_initialized_) {
        return;
    }

    const uint32_t sample_rate =
        device_.sampleRate > 0 ? device_.sampleRate : static_cast<uint32_t>(kDefaultSampleRate);
    const uint32_t period_frames = device_.playback.internalPeriodSizeInFrames;
    const uint32_t periods =
        device_.playback.internalPeriods > 0 ? device_.playback.internalPeriods : 1u;

    if (sample_rate > 0 && period_frames > 0) {
        const double latency_ms =
            (static_cast<double>(period_frames) * static_cast<double>(periods) * 1000.0) /
            static_cast<double>(sample_rate);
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
}

void DesktopAudioEngine::ensureStarted() {
    if (shutting_down_.load(std::memory_order_acquire)) {
        return;
    }
    desired_running_.store(true, std::memory_order_release);

    std::lock_guard<std::mutex> lock(device_mutex_);
    if (!device_initialized_) {
        if (!openDeviceLocked()) {
            return;
        }
    }

    if (!ma_device_is_started(&device_)) {
        ScopedIgnoreNotifications ignore(ignoring_notifications_);
        if (ma_device_start(&device_) != MA_SUCCESS) {
            if (openDeviceLocked()) {
                ma_device_start(&device_);
            }
        }
    }
    refreshLatencyLocked();
}

void DesktopAudioEngine::allowIdleSleep() {
    desired_running_.store(false, std::memory_order_release);

    std::lock_guard<std::mutex> lock(device_mutex_);
    if (!device_initialized_) {
        return;
    }
    if (ma_device_is_started(&device_)) {
        ScopedIgnoreNotifications ignore(ignoring_notifications_);
        ma_device_stop(&device_);
    }
}

int64_t DesktopAudioEngine::estimatedLatencyMs() const noexcept {
    return cached_latency_ms_.load(std::memory_order_relaxed);
}

void DesktopAudioEngine::onDataCallback(
    ma_device* pDevice,
    void* pOutput,
    const void* /*pInput*/,
    ma_uint32 frameCount
) {
    if (!pOutput || frameCount == 0) {
        return;
    }
    auto* self = static_cast<DesktopAudioEngine*>(pDevice ? pDevice->pUserData : nullptr);
    if (!self) {
        std::memset(
            pOutput,
            0,
            static_cast<size_t>(frameCount) * static_cast<size_t>(kOutputChannels) * sizeof(float)
        );
        return;
    }
    self->renderAudio(pOutput, frameCount);
}

void DesktopAudioEngine::renderAudio(void* pOutput, ma_uint32 frameCount) noexcept {
    auto* out = static_cast<float*>(pOutput);
    const size_t total_bytes =
        static_cast<size_t>(frameCount) * static_cast<size_t>(kOutputChannels) * sizeof(float);
    if (!engine_) {
        std::memset(out, 0, total_bytes);
        return;
    }

    const int32_t rendered =
        yw_engine_render_interleaved_f32(engine_, out, static_cast<int32_t>(frameCount));
    if (rendered <= 0) {
        std::memset(out, 0, total_bytes);
    } else if (static_cast<ma_uint32>(rendered) < frameCount) {
        const size_t offset_floats =
            static_cast<size_t>(rendered) * static_cast<size_t>(kOutputChannels);
        const size_t remaining_bytes =
            static_cast<size_t>(frameCount - static_cast<ma_uint32>(rendered)) *
            static_cast<size_t>(kOutputChannels) * sizeof(float);
        std::memset(out + offset_floats, 0, remaining_bytes);
    }
}

void DesktopAudioEngine::onNotificationCallback(const ma_device_notification* pNotification) {
    if (!pNotification || !pNotification->pDevice || !pNotification->pDevice->pUserData) {
        return;
    }
    auto* self = static_cast<DesktopAudioEngine*>(pNotification->pDevice->pUserData);
    self->handleNotification(pNotification->type);
}

void DesktopAudioEngine::handleNotification(ma_device_notification_type type) {
    if (shutting_down_.load(std::memory_order_acquire) ||
        ignoring_notifications_.load(std::memory_order_acquire)) {
        return;
    }

    if (type == ma_device_notification_type_rerouted) {
        // miniaudio's WASAPI and CoreAudio backends handle default-device rerouting internally.
        // Only refresh sample rate and output latency without tearing down the device.
        {
            std::lock_guard<std::mutex> lock(reopen_mutex_);
            refresh_requested_ = true;
        }
        reopen_cv_.notify_one();
        return;
    }

    if (type == ma_device_notification_type_stopped) {
        if (!desired_running_.load(std::memory_order_acquire)) {
            return;
        }
        {
            std::lock_guard<std::mutex> lock(reopen_mutex_);
            reopen_requested_ = true;
        }
        reopen_cv_.notify_one();
    }
}

void DesktopAudioEngine::reopenWorkerLoop() {
    int consecutive_failures = 0;

    while (true) {
        bool do_reopen = false;
        bool do_refresh = false;
        {
            std::unique_lock<std::mutex> lock(reopen_mutex_);
            reopen_cv_.wait(lock, [this]() {
                return reopen_thread_stop_ || reopen_requested_ || refresh_requested_;
            });
            if (reopen_thread_stop_) {
                return;
            }
            do_reopen = reopen_requested_;
            do_refresh = refresh_requested_;
            reopen_requested_ = false;
            refresh_requested_ = false;
        }

        if (shutting_down_.load(std::memory_order_acquire)) {
            return;
        }

        if (!do_reopen && do_refresh) {
            std::lock_guard<std::mutex> lock(device_mutex_);
            if (shutting_down_.load(std::memory_order_acquire)) {
                return;
            }
            if (device_initialized_) {
                const int32_t sample_rate =
                    device_.sampleRate > 0 ? static_cast<int32_t>(device_.sampleRate)
                                           : kDefaultSampleRate;
                if (engine_) {
                    yw_engine_set_output_format(engine_, sample_rate, kOutputChannels);
                }
                refreshLatencyLocked();
            }
            continue;
        }

        bool reopen_ok = false;
        bool should_retry = false;
        {
            std::lock_guard<std::mutex> lock(device_mutex_);
            if (shutting_down_.load(std::memory_order_acquire)) {
                return;
            }
            if (!desired_running_.load(std::memory_order_acquire)) {
                closeDeviceLocked();
                consecutive_failures = 0;
                continue;
            }

            ScopedIgnoreNotifications ignore(ignoring_notifications_);
            if (openDeviceLocked() && device_initialized_) {
                if (ma_device_start(&device_) == MA_SUCCESS) {
                    refreshLatencyLocked();
                    reopen_ok = true;
                }
            }
            should_retry = !reopen_ok;
        }

        if (reopen_ok) {
            consecutive_failures = 0;
            std::lock_guard<std::mutex> lock(reopen_mutex_);
            reopen_requested_ = false;
            continue;
        }

        if (should_retry) {
            ++consecutive_failures;
            if (consecutive_failures < kMaxReopenRetries) {
                std::unique_lock<std::mutex> lock(reopen_mutex_);
                reopen_cv_.wait_for(lock, kReopenRetryBackoff, [this]() {
                    return reopen_thread_stop_;
                });
                if (reopen_thread_stop_) {
                    return;
                }
                if (desired_running_.load(std::memory_order_acquire) &&
                    !shutting_down_.load(std::memory_order_acquire)) {
                    reopen_requested_ = true;
                } else {
                    consecutive_failures = 0;
                }
            } else {
                // Give up until next explicit ensureStarted() or future device event.
                consecutive_failures = 0;
                std::lock_guard<std::mutex> lock(reopen_mutex_);
                reopen_requested_ = false;
            }
        }
    }
}

}  // namespace yw::desktop
