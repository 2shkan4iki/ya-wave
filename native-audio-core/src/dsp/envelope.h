#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>

namespace yw {

/**
 * Sample-accurate linear gain ramp for anti-click transitions (8-12ms).
 */
class LinearRamp {
public:
    LinearRamp(float initial = 1.0f) noexcept
        : current_(initial), target_(initial), step_(0.0f), remaining_(0) {}

    void reset(float value) noexcept {
        current_ = value;
        target_ = value;
        step_ = 0.0f;
        remaining_ = 0;
    }

    void set_target(float target, int32_t ramp_samples) noexcept {
        if (ramp_samples <= 0) {
            reset(target);
            return;
        }
        if (std::abs(target - target_) < 1e-6f && remaining_ > 0) {
            return;
        }
        target_ = target;
        remaining_ = ramp_samples;
        step_ = (target_ - current_) / static_cast<float>(ramp_samples);
    }

    float next() noexcept {
        if (remaining_ > 0) {
            current_ += step_;
            --remaining_;
            if (remaining_ == 0) {
                current_ = target_;
                step_ = 0.0f;
            }
        }
        return current_;
    }

    float value() const noexcept { return current_; }
    float target() const noexcept { return target_; }
    bool is_ramping() const noexcept { return remaining_ > 0; }

private:
    float current_;
    float target_;
    float step_;
    int32_t remaining_;
};

/**
 * Smooth half-cosine fade-out envelope for retiring decks (e.g. 150ms manual track switch).
 * Gain follows 0.5 * (1 + cos(pi * progress)) from start_gain down to 0.
 */
class CosineFadeOut {
public:
    void start(float start_gain, int32_t total_samples) noexcept {
        start_gain_ = std::max(0.0f, start_gain);
        total_samples_ = std::max(1, total_samples);
        elapsed_ = 0;
        active_.store(true, std::memory_order_release);
    }

    void reset() noexcept {
        start_gain_ = 0.0f;
        total_samples_ = 1;
        elapsed_ = 0;
        active_.store(false, std::memory_order_release);
    }

    bool active() const noexcept { return active_.load(std::memory_order_acquire); }
    bool finished() const noexcept { return !active_.load(std::memory_order_acquire); }

    float next() noexcept {
        if (!active_.load(std::memory_order_relaxed)) return 0.0f;
        if (elapsed_ >= total_samples_) {
            active_.store(false, std::memory_order_release);
            return 0.0f;
        }
        const double progress = static_cast<double>(elapsed_) / static_cast<double>(total_samples_);
        ++elapsed_;
        if (elapsed_ >= total_samples_) {
            active_.store(false, std::memory_order_release);
        }
        constexpr double kPi = 3.14159265358979323846;
        return static_cast<float>(start_gain_ * 0.5 * (1.0 + std::cos(kPi * progress)));
    }

private:
    float start_gain_{0.0f};
    int32_t total_samples_{1};
    int32_t elapsed_{0};
    std::atomic<bool> active_{false};
};

}  // namespace yw
