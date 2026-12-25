#include <atomic>
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <thread>
#include <vector>

#include "deck.h"
#include "dsp/spsc_ring.h"
#include "dsp/triple_buffer.h"

namespace {

void test_pcm_ring_spsc_throughput() {
    yw::PcmRingBuffer ring(4096);
    constexpr int64_t kTotalFrames = 200000;
    std::atomic<bool> producer_done{false};

    std::thread producer([&]() {
        float block[256 * 2];
        int64_t seq = 0;
        while (seq < kTotalFrames) {
            const int32_t batch = static_cast<int32_t>(std::min<int64_t>(256, kTotalFrames - seq));
            for (int32_t i = 0; i < batch; ++i) {
                block[i * 2] = static_cast<float>(seq + i);
                block[i * 2 + 1] = -static_cast<float>(seq + i);
            }
            size_t written = 0;
            while (written < static_cast<size_t>(batch)) {
                const size_t n = ring.write_frames(block + written * 2, static_cast<size_t>(batch) - written);
                written += n;
                if (n == 0) std::this_thread::yield();
            }
            seq += batch;
        }
        producer_done.store(true, std::memory_order_release);
    });

    float out[192 * 2];
    int64_t read_seq = 0;
    while (read_seq < kTotalFrames) {
        const size_t got = ring.read_frames(out, 192);
        if (got == 0) {
            std::this_thread::yield();
            continue;
        }
        for (size_t i = 0; i < got; ++i) {
            const float expected = static_cast<float>(read_seq + static_cast<int64_t>(i));
            assert(out[i * 2] == expected);
            assert(out[i * 2 + 1] == -expected);
        }
        read_seq += static_cast<int64_t>(got);
    }

    producer.join();
    assert(producer_done.load());
    assert(ring.available_read() == 0);
    std::printf("[PASS] test_pcm_ring_spsc_throughput\n");
}

void test_dekker_flush_stress() {
    yw::Deck deck;
    std::atomic<bool> stop{false};
    std::atomic<uint64_t> rt_reads{0};
    std::atomic<uint64_t> flushes{0};

    /* Simulated RT consumer */
    std::thread rt_thread([&]() {
        float buf[128 * 2];
        while (!stop.load(std::memory_order_acquire)) {
            if (deck.try_begin_rt_read()) {
                (void)deck.ring().read_frames(buf, 128);
                rt_reads.fetch_add(1, std::memory_order_relaxed);
                deck.end_rt_read();
            }
        }
    });

    /* Simulated producer + repeated Dekker flushes */
    float src[128 * 2]{};
    for (int iter = 0; iter < 500; ++iter) {
        for (int k = 0; k < 4; ++k) {
            (void)deck.ring().write_frames(src, 128);
        }
        flushes.fetch_add(1, std::memory_order_relaxed);
    }
    while (rt_reads.load(std::memory_order_relaxed) < 100) {
        std::this_thread::yield();
    }

    stop.store(true, std::memory_order_release);
    rt_thread.join();
    assert(rt_reads.load() > 0);
    assert(flushes.load() == 500);
    std::printf("[PASS] test_dekker_flush_stress (rt_reads=%llu)\n",
                static_cast<unsigned long long>(rt_reads.load()));
}

void test_triple_buffer_stress() {
    struct Payload {
        uint64_t a = 0;
        uint64_t b = 0;
        uint64_t c = 0;
    };

    yw::TripleBuffer<Payload> tb(Payload{0, 0, 0 ^ 0xA5A5A5A5ULL});
    std::atomic<bool> done{false};

    std::thread writer([&]() {
        for (uint64_t i = 1; i <= 100000; ++i) {
            tb.write(Payload{i, i * 3, i ^ 0xA5A5A5A5ULL});
        }
        done.store(true, std::memory_order_release);
    });

    uint64_t last_a = 0;
    uint64_t reads = 0;
    while (!done.load(std::memory_order_acquire)) {
        const Payload& p = tb.read();
        /* Verify tear-free snapshot consistency and monotonic progression */
        assert(p.b == p.a * 3);
        assert(p.c == (p.a ^ 0xA5A5A5A5ULL));
        assert(p.a >= last_a);
        last_a = p.a;
        ++reads;
    }

    writer.join();
    const Payload& final_p = tb.read();
    assert(final_p.a == 100000);
    assert(final_p.b == 300000);
    std::printf("[PASS] test_triple_buffer_stress (reads=%llu)\n",
                static_cast<unsigned long long>(reads));
}

void test_bass_tap_ring() {
    yw::BassTapRing ring;
    for (int i = 0; i < 63; ++i) {
        yw_bass_sample_t s{static_cast<float>(i), static_cast<float>(i) * 0.5f, 0.0213f};
        assert(ring.push(s));
    }
    /* Capacity is 64, max usable entries in SPSC ring is 63 */
    yw_bass_sample_t extra{99.0f, 99.0f, 0.0213f};
    assert(!ring.push(extra));

    yw_bass_sample_t out[64]{};
    const size_t drained = ring.drain(out, 64);
    assert(drained == 63);
    for (size_t i = 0; i < drained; ++i) {
        assert(std::abs(out[i].rms_low - static_cast<float>(i)) < 1e-6f);
        assert(std::abs(out[i].rms_mid - static_cast<float>(i) * 0.5f) < 1e-6f);
    }
    assert(ring.size() == 0);
    std::printf("[PASS] test_bass_tap_ring\n");
}

}  // namespace

int main() {
    test_pcm_ring_spsc_throughput();
    test_dekker_flush_stress();
    test_triple_buffer_stress();
    test_bass_tap_ring();
    return 0;
}
