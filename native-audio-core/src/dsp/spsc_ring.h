#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <memory>

#include "yawave_audio.h"

namespace yw {

template <typename T, size_t Capacity>
class SpscRing {
    static_assert((Capacity & (Capacity - 1)) == 0 && Capacity >= 2,
                  "Capacity must be a power of 2 >= 2");

public:
    static constexpr size_t kCapacity = Capacity;
    static constexpr size_t kMask = Capacity - 1;

    SpscRing() = default;

    bool push(const T& item) noexcept {
        const size_t w = write_idx_.load(std::memory_order_relaxed);
        const size_t next = (w + 1) & kMask;
        if (next == read_idx_.load(std::memory_order_acquire)) {
            return false;
        }
        buf_[w] = item;
        write_idx_.store(next, std::memory_order_release);
        return true;
    }

    bool pop(T& out) noexcept {
        const size_t r = read_idx_.load(std::memory_order_relaxed);
        if (r == write_idx_.load(std::memory_order_acquire)) {
            return false;
        }
        out = buf_[r];
        read_idx_.store((r + 1) & kMask, std::memory_order_release);
        return true;
    }

    size_t drain(T* out, size_t max_count) noexcept {
        if (!out || max_count == 0) return 0;
        size_t count = 0;
        while (count < max_count && pop(out[count])) {
            ++count;
        }
        return count;
    }

    size_t size() const noexcept {
        const size_t w = write_idx_.load(std::memory_order_acquire);
        const size_t r = read_idx_.load(std::memory_order_acquire);
        return (w - r) & kMask;
    }

    void reset_unsafe() noexcept {
        read_idx_.store(0, std::memory_order_relaxed);
        write_idx_.store(0, std::memory_order_relaxed);
    }

private:
    alignas(64) std::atomic<size_t> write_idx_{0};
    alignas(64) std::atomic<size_t> read_idx_{0};
    T buf_[Capacity]{};
};

using BassTapRing = SpscRing<yw_bass_sample_t, 64>;

/**
 * Lock-free SPSC stereo Float32 PCM ring buffer.
 * Capacity is fixed at construction (default 262,144 stereo frames = ~5.46s @ 48 kHz).
 * Uses monotonic 64-bit frame counters masked by (capacity - 1).
 */
class PcmRingBuffer {
public:
    static constexpr size_t kDefaultCapacityFrames = 262144;

    explicit PcmRingBuffer(size_t capacity_frames = kDefaultCapacityFrames, bool allocate_now = true)
        : capacity_(next_power_of_two(capacity_frames)),
          mask_(capacity_ - 1) {
        if (allocate_now) {
            allocate();
        }
    }

    /* Non-RT: allocate backing PCM buffer if not already allocated. */
    void allocate() {
        if (!data_) {
            data_ = std::make_unique<float[]>(capacity_ * 2);
            reset_unsafe();
            allocated_.store(true, std::memory_order_release);
        }
    }

    /* Non-RT: release backing PCM buffer ONLY when RT thread is fenced out. */
    void release() noexcept {
        allocated_.store(false, std::memory_order_release);
        reset_unsafe();
        data_.reset();
    }

    bool is_allocated() const noexcept { return allocated_.load(std::memory_order_acquire); }

    size_t capacity_frames() const noexcept { return capacity_; }

    size_t available_read() const noexcept {
        const uint64_t w = write_idx_.load(std::memory_order_acquire);
        const uint64_t r = read_idx_.load(std::memory_order_acquire);
        return (w >= r) ? static_cast<size_t>(w - r) : 0;
    }

    size_t available_write() const noexcept {
        if (!allocated_.load(std::memory_order_acquire)) return 0;
        const uint64_t w = write_idx_.load(std::memory_order_acquire);
        const uint64_t r = read_idx_.load(std::memory_order_acquire);
        const uint64_t used = w - r;
        return used >= capacity_ ? 0 : static_cast<size_t>(capacity_ - used);
    }

    size_t write_frames(const float* interleaved_stereo, size_t frames) noexcept {
        if (!allocated_.load(std::memory_order_acquire) || !interleaved_stereo || frames == 0) return 0;
        const uint64_t w = write_idx_.load(std::memory_order_relaxed);
        const uint64_t r = read_idx_.load(std::memory_order_acquire);
        const size_t free_frames = static_cast<size_t>(capacity_ - (w - r));
        const size_t to_write = std::min(frames, free_frames);
        if (to_write == 0) return 0;

        const size_t start = static_cast<size_t>(w & mask_);
        const size_t first = std::min(to_write, capacity_ - start);
        std::memcpy(data_.get() + start * 2, interleaved_stereo, first * 2 * sizeof(float));
        const size_t second = to_write - first;
        if (second > 0) {
            std::memcpy(data_.get(), interleaved_stereo + first * 2, second * 2 * sizeof(float));
        }

        write_idx_.store(w + to_write, std::memory_order_release);
        return to_write;
    }

    size_t read_frames(float* out_interleaved_stereo, size_t frames) noexcept {
        if (!allocated_.load(std::memory_order_acquire) || !out_interleaved_stereo || frames == 0) return 0;
        const uint64_t r = read_idx_.load(std::memory_order_relaxed);
        const uint64_t w = write_idx_.load(std::memory_order_acquire);
        const size_t avail = static_cast<size_t>(w - r);
        const size_t to_read = std::min(frames, avail);
        if (to_read == 0) return 0;

        const size_t start = static_cast<size_t>(r & mask_);
        const size_t first = std::min(to_read, capacity_ - start);
        std::memcpy(out_interleaved_stereo, data_.get() + start * 2, first * 2 * sizeof(float));
        const size_t second = to_read - first;
        if (second > 0) {
            std::memcpy(out_interleaved_stereo + first * 2, data_.get(), second * 2 * sizeof(float));
        }

        read_idx_.store(r + to_read, std::memory_order_release);
        return to_read;
    }

    /* Reset ONLY when RT thread is fenced out via Dekker protocol. */
    void reset_unsafe() noexcept {
        read_idx_.store(0, std::memory_order_relaxed);
        write_idx_.store(0, std::memory_order_relaxed);
    }

private:
    static size_t next_power_of_two(size_t n) noexcept {
        if (n < 2) return 2;
        size_t p = 1;
        while (p < n) p <<= 1;
        return p;
    }

    size_t capacity_;
    size_t mask_;
    std::unique_ptr<float[]> data_;
    std::atomic<bool> allocated_{false};
    alignas(64) std::atomic<uint64_t> write_idx_{0};
    alignas(64) std::atomic<uint64_t> read_idx_{0};
};

}  // namespace yw
