#pragma once

#include <atomic>
#include <cstdint>

namespace yw {

/**
 * Lock-free, wait-free triple buffer for publishing immutable parameter snapshots
 * from control/UI threads to the real-time audio thread.
 *
 * Note: Single-writer (serialized by engine control mutex), single-reader (RT thread).
 */
template <typename T>
class TripleBuffer {
public:
    TripleBuffer() = default;

    explicit TripleBuffer(const T& initial) {
        buffers_[0] = initial;
        buffers_[1] = initial;
        buffers_[2] = initial;
    }

    /* Writer side (control thread, externally serialized if multiple control threads exist). */
    void write(const T& value) noexcept {
        buffers_[write_idx_] = value;
        const uint8_t next_shared = static_cast<uint8_t>(write_idx_ | kDirtyBit);
        const uint8_t prev = shared_.exchange(next_shared, std::memory_order_acq_rel);
        write_idx_ = static_cast<uint8_t>(prev & kIndexMask);
    }

    /* Reader side (RT audio thread): returns latest committed value, wait-free. */
    const T& read() noexcept {
        const uint8_t s = shared_.load(std::memory_order_acquire);
        if ((s & kDirtyBit) != 0) {
            const uint8_t prev = shared_.exchange(read_idx_, std::memory_order_acq_rel);
            read_idx_ = static_cast<uint8_t>(prev & kIndexMask);
        }
        return buffers_[read_idx_];
    }

    /* Peek current reader buffer without consuming. */
    const T& current() const noexcept {
        return buffers_[read_idx_];
    }

private:
    static constexpr uint8_t kIndexMask = 0x03;
    static constexpr uint8_t kDirtyBit = 0x80;

    T buffers_[3]{};
    uint8_t write_idx_{1};
    uint8_t read_idx_{0};
    alignas(64) std::atomic<uint8_t> shared_{2};
};

}  // namespace yw
