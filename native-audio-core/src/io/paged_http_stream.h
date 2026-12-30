#pragma once

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <list>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include "io/stream_source.h"
#include "yawave_audio.h"

namespace yw {

/**
 * HTTP Range-paged StreamSource with bounded LRU cache, pinned playback window,
 * coalesced 256 KB fetches, 512 KB background prefetch, 3x transient retry,
 * graceful 200 OK non-seekable fallback, and instant cancellation.
 */
class PagedHttpStream final : public StreamSource {
public:
    static constexpr int64_t kPageSize = 65536;             /* 64 KB */
    static constexpr int64_t kInitialFetchSize = 262144;    /* 256 KB */
    static constexpr int64_t kCoalescedFetchPages = 4;      /* 256 KB */
    static constexpr int64_t kPrefetchAheadPages = 8;       /* 512 KB */
    static constexpr size_t kNormalMaxPages = 32;           /* 2 MB */
    static constexpr size_t kLargeMaxPages = 64;            /* 4 MB */
    static constexpr int64_t kLargeFileThreshold = 20 * 1024 * 1024;
    static constexpr int kMaxTransientRetries = 3;

    explicit PagedHttpStream(yw_http_callbacks_t http_cb);
    ~PagedHttpStream() override;

    PagedHttpStream(const PagedHttpStream&) = delete;
    PagedHttpStream& operator=(const PagedHttpStream&) = delete;

    bool open(const std::string& url, const std::string& user_agent, bool expect_flac);
    void close();

    int read(uint8_t* dst, int size) override;
    int64_t seek(int64_t offset, int whence) override;
    int64_t size() const override { return total_length_.load(std::memory_order_acquire); }
    bool is_seekable() const override { return seekable_; }
    bool is_cancelled() const override { return cancelled_.load(std::memory_order_acquire); }
    void cancel() override;
    std::string error_message() const override;

    /* Diagnostics for tests */
    uint64_t cache_hits() const noexcept { return cache_hits_.load(std::memory_order_relaxed); }
    uint64_t cache_misses() const noexcept { return cache_misses_.load(std::memory_order_relaxed); }
    uint64_t http_requests() const noexcept { return http_requests_.load(std::memory_order_relaxed); }
    size_t max_cached_pages() const noexcept { return max_pages_; }

private:
    struct CachedPage {
        int64_t page_index = 0;
        std::vector<uint8_t> data;
    };

    using LruList = std::list<CachedPage>;
    using PageMap = std::unordered_map<int64_t, LruList::iterator>;

    yw_http_response_t fetch_range_with_retry(
        int64_t offset,
        int64_t length,
        uint8_t* dst,
        std::atomic<uint64_t>& active_token_slot
    );

    bool fetch_and_store_pages(
        int64_t start_page,
        int64_t page_count,
        std::atomic<uint64_t>& active_token_slot
    );

    void store_pages_locked(int64_t start_offset, const uint8_t* data, int64_t bytes);
    void evict_if_needed_locked();
    bool is_page_pinned_locked(int64_t page_index) const noexcept;

    void prefetch_loop();
    void notify_prefetch();
    int read_non_seekable(uint8_t* dst, int size);

    yw_http_callbacks_t http_cb_{};
    std::string url_;
    std::string user_agent_;
    bool expect_flac_{false};

    std::atomic<int64_t> total_length_{-1};
    bool seekable_{false};
    bool accept_ranges_{false};
    size_t max_pages_{kNormalMaxPages};

    /* Cursor in bytes (read/seek are called from FFmpeg's single decode thread) */
    std::atomic<int64_t> cursor_{0};

    /* Non-seekable 200 OK fallback buffer */
    std::vector<uint8_t> seq_buf_;
    size_t seq_offset_{0};
    bool seq_eof_{false};

    struct InFlightRange {
        int64_t start = -1;
        int64_t count = 0;
    };

    static bool is_page_in_flight_locked(const InFlightRange& r, int64_t page_index) noexcept {
        return r.count > 0 && page_index >= r.start && page_index < r.start + r.count;
    }

    static bool overlaps_in_flight_locked(
        const InFlightRange& r,
        int64_t start_page,
        int64_t page_count
    ) noexcept {
        if (r.count <= 0 || page_count <= 0) return false;
        return start_page < r.start + r.count && r.start < start_page + page_count;
    }

    /* Page cache */
    mutable std::mutex cache_mutex_;
    LruList lru_;
    PageMap page_map_;
    std::string error_msg_;
    InFlightRange main_in_flight_{};
    InFlightRange prefetch_in_flight_{};
    std::condition_variable in_flight_cv_;

    /* Prefetch worker */
    std::thread prefetch_thread_;
    std::mutex prefetch_mutex_;
    std::condition_variable prefetch_cv_;
    bool prefetch_stop_{false};
    std::atomic<uint64_t> prefetch_reset_seq_{0};

    /* Cancellation & retry sleep */
    std::atomic<bool> cancelled_{false};
    std::mutex cancel_mutex_;
    std::condition_variable cancel_cv_;
    inline static std::atomic<uint64_t> next_token_id_{1};
    std::atomic<uint64_t> main_token_id_{0};
    std::atomic<uint64_t> prefetch_token_id_{0};

    /* Stats */
    std::atomic<uint64_t> cache_hits_{0};
    std::atomic<uint64_t> cache_misses_{0};
    std::atomic<uint64_t> http_requests_{0};
};

}  // namespace yw
