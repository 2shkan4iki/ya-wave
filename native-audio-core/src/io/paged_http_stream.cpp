#include "io/paged_http_stream.h"

#include <algorithm>
#include <chrono>
#include <cstring>

extern "C" {
#include <libavformat/avio.h>
#include <libavutil/error.h>
}

namespace yw {

PagedHttpStream::PagedHttpStream(yw_http_callbacks_t http_cb)
    : http_cb_(http_cb) {}

PagedHttpStream::~PagedHttpStream() {
    close();
}

void PagedHttpStream::close() {
    cancel();
    {
        std::lock_guard<std::mutex> lock(prefetch_mutex_);
        prefetch_stop_ = true;
    }
    prefetch_cv_.notify_all();
    if (prefetch_thread_.joinable()) {
        prefetch_thread_.join();
    }

    {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        lru_.clear();
        page_map_.clear();
        main_in_flight_ = {};
        prefetch_in_flight_ = {};
        seq_buf_.clear();
        seq_offset_ = 0;
        seq_eof_ = false;
        total_length_.store(-1, std::memory_order_release);
        seekable_ = false;
        accept_ranges_ = false;
        cursor_.store(0, std::memory_order_relaxed);
    }
    in_flight_cv_.notify_all();
}

void PagedHttpStream::notify_prefetch() {
    {
        std::lock_guard<std::mutex> lock(prefetch_mutex_);
    }
    prefetch_cv_.notify_one();
}

void PagedHttpStream::cancel() {
    cancelled_.store(true, std::memory_order_seq_cst);
    {
        std::lock_guard<std::mutex> lock(cancel_mutex_);
    }
    cancel_cv_.notify_all();
    {
        std::lock_guard<std::mutex> lock(prefetch_mutex_);
    }
    prefetch_cv_.notify_all();
    {
        std::lock_guard<std::mutex> lock(cache_mutex_);
    }
    in_flight_cv_.notify_all();

    if (http_cb_.cancel_request) {
        const uint64_t main_tok = main_token_id_.load(std::memory_order_seq_cst);
        if (main_tok != 0) {
            http_cb_.cancel_request(http_cb_.user_data, main_tok);
        }
        const uint64_t pref_tok = prefetch_token_id_.load(std::memory_order_seq_cst);
        if (pref_tok != 0) {
            http_cb_.cancel_request(http_cb_.user_data, pref_tok);
        }
    }
}

std::string PagedHttpStream::error_message() const {
    std::lock_guard<std::mutex> lock(cache_mutex_);
    return error_msg_;
}

bool PagedHttpStream::open(const std::string& url, const std::string& user_agent, bool expect_flac) {
    if (cancelled_.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP open cancelled";
        return false;
    }

    /* Stop any prior prefetch worker and clear prior state without poisoning cancelled_. */
    {
        std::lock_guard<std::mutex> lock(prefetch_mutex_);
        prefetch_stop_ = true;
    }
    prefetch_cv_.notify_all();
    {
        std::lock_guard<std::mutex> lock(cache_mutex_);
    }
    in_flight_cv_.notify_all();
    if (prefetch_thread_.joinable()) {
        prefetch_thread_.join();
    }
    {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        lru_.clear();
        page_map_.clear();
        main_in_flight_ = {};
        prefetch_in_flight_ = {};
        seq_buf_.clear();
        seq_offset_ = 0;
        seq_eof_ = false;
        total_length_.store(-1, std::memory_order_release);
        seekable_ = false;
        accept_ranges_ = false;
        cursor_.store(0, std::memory_order_relaxed);
    }

    if (!http_cb_.read_range) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP callbacks not configured";
        return false;
    }

    if (cancelled_.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP open cancelled";
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(prefetch_mutex_);
        prefetch_stop_ = false;
    }
    url_ = url;
    user_agent_ = user_agent;
    expect_flac_ = expect_flac;
    max_pages_ = expect_flac ? kLargeMaxPages : kNormalMaxPages;
    cursor_.store(0, std::memory_order_relaxed);
    cache_hits_.store(0, std::memory_order_relaxed);
    cache_misses_.store(0, std::memory_order_relaxed);
    http_requests_.store(0, std::memory_order_relaxed);

    std::vector<uint8_t> init_buf(static_cast<size_t>(kInitialFetchSize));
    const yw_http_response_t resp = fetch_range_with_retry(
        0,
        kInitialFetchSize,
        init_buf.data(),
        main_token_id_
    );

    if (cancelled_.load(std::memory_order_acquire) || resp.error_code == YW_HTTP_CANCELLED) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP open cancelled";
        return false;
    }
    if (resp.error_code != YW_HTTP_OK || (resp.http_status != 200 && resp.http_status != 206)) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP open failed (status=" + std::to_string(resp.http_status) +
                     ", err=" + std::to_string(resp.error_code) + ")";
        return false;
    }

    int64_t total_len = resp.total_length;
    total_length_.store(total_len, std::memory_order_release);
    accept_ranges_ = resp.accept_ranges;
    if (total_len > kLargeFileThreshold) {
        max_pages_ = kLargeMaxPages;
    }

    const int64_t got = std::clamp(resp.bytes_read, int64_t{0}, kInitialFetchSize);

    if (resp.http_status == 206 || (resp.accept_ranges && total_len > 0)) {
        seekable_ = true;
        if (total_len < 0 && got < kInitialFetchSize) {
            total_len = got;
            total_length_.store(total_len, std::memory_order_release);
        }
        {
            std::lock_guard<std::mutex> lock(cache_mutex_);
            store_pages_locked(0, init_buf.data(), got);
        }
        prefetch_thread_ = std::thread(&PagedHttpStream::prefetch_loop, this);
        return true;
    }

    /* Graceful 200 OK non-seekable sequential fallback */
    seekable_ = false;
    seq_buf_.assign(init_buf.data(), init_buf.data() + got);
    seq_offset_ = 0;
    seq_eof_ = (total_len >= 0 && got >= total_len) || (got < kInitialFetchSize);
    return true;
}

yw_http_response_t PagedHttpStream::fetch_range_with_retry(
    int64_t offset,
    int64_t length,
    uint8_t* dst,
    std::atomic<uint64_t>& active_token_slot
) {
    yw_http_response_t resp{};
    static constexpr int kBackoffMs[kMaxTransientRetries] = {50, 150, 450};

    for (int attempt = 0; attempt <= kMaxTransientRetries; ++attempt) {
        const uint64_t token = next_token_id_.fetch_add(1, std::memory_order_relaxed);
        /* Publish token BEFORE checking cancelled_ (seq_cst Dekker pair with cancel()) */
        active_token_slot.store(token, std::memory_order_seq_cst);
        if (cancelled_.load(std::memory_order_seq_cst)) {
            active_token_slot.store(0, std::memory_order_seq_cst);
            resp.error_code = YW_HTTP_CANCELLED;
            return resp;
        }

        http_requests_.fetch_add(1, std::memory_order_relaxed);

        resp = http_cb_.read_range(
            http_cb_.user_data,
            token,
            url_.c_str(),
            user_agent_.c_str(),
            offset,
            length,
            dst
        );

        active_token_slot.store(0, std::memory_order_seq_cst);

        if (cancelled_.load(std::memory_order_acquire) || resp.error_code == YW_HTTP_CANCELLED) {
            resp.error_code = YW_HTTP_CANCELLED;
            return resp;
        }
        if (resp.error_code == YW_HTTP_OK || resp.error_code == YW_HTTP_FATAL_HTTP) {
            return resp;
        }
        if (resp.error_code == YW_HTTP_TRANSIENT_IO && attempt < kMaxTransientRetries) {
            std::unique_lock<std::mutex> lock(cancel_mutex_);
            cancel_cv_.wait_for(
                lock,
                std::chrono::milliseconds(kBackoffMs[attempt]),
                [this]() { return cancelled_.load(std::memory_order_acquire); }
            );
            continue;
        }
        break;
    }
    return resp;
}

bool PagedHttpStream::fetch_and_store_pages(
    int64_t start_page,
    int64_t page_count,
    std::atomic<uint64_t>& active_token_slot
) {
    InFlightRange& slot = (&active_token_slot == &prefetch_token_id_)
                              ? prefetch_in_flight_
                              : main_in_flight_;
    struct InFlightGuard {
        PagedHttpStream* self;
        InFlightRange* slot;
        ~InFlightGuard() {
            {
                std::lock_guard<std::mutex> lock(self->cache_mutex_);
                *slot = {};
            }
            self->in_flight_cv_.notify_all();
        }
    } guard{this, &slot};

    if (start_page < 0 || page_count <= 0) return false;

    const int64_t offset = start_page * kPageSize;
    const int64_t total_len = total_length_.load(std::memory_order_acquire);
    if (total_len >= 0 && offset >= total_len) {
        return true;
    }

    int64_t length = page_count * kPageSize;
    if (total_len >= 0) {
        length = std::min(length, total_len - offset);
    }
    if (length <= 0) return true;

    {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        if (slot.count <= 0) {
            slot.start = start_page;
            slot.count = (length + kPageSize - 1) / kPageSize;
        }
    }

    std::vector<uint8_t> buf(static_cast<size_t>(length));
    const yw_http_response_t resp = fetch_range_with_retry(offset, length, buf.data(), active_token_slot);
    if (cancelled_.load(std::memory_order_acquire) || resp.error_code == YW_HTTP_CANCELLED) {
        return false;
    }
    /* At offset > 0, REQUIRE 206 Partial Content; never write a 200 OK (byte-0) response at offset! */
    const bool status_ok = (offset == 0)
                               ? (resp.http_status == 200 || resp.http_status == 206)
                               : (resp.http_status == 206);
    if (resp.error_code != YW_HTTP_OK || !status_ok) {
        std::lock_guard<std::mutex> lock(cache_mutex_);
        error_msg_ = "HTTP range fetch failed (offset=" + std::to_string(offset) +
                     ", status=" + std::to_string(resp.http_status) +
                     ", err=" + std::to_string(resp.error_code) + ")";
        return false;
    }

    const int64_t got = std::clamp(resp.bytes_read, int64_t{0}, length);
    if (resp.total_length > 0 && total_length_.load(std::memory_order_acquire) < 0) {
        total_length_.store(resp.total_length, std::memory_order_release);
    }

    std::lock_guard<std::mutex> lock(cache_mutex_);
    store_pages_locked(offset, buf.data(), got);
    return got > 0;
}

void PagedHttpStream::store_pages_locked(int64_t start_offset, const uint8_t* data, int64_t bytes) {
    if (!data || bytes <= 0) return;

    int64_t pos = 0;
    while (pos < bytes) {
        const int64_t abs_off = start_offset + pos;
        const int64_t page_idx = abs_off / kPageSize;
        const int64_t page_off = abs_off % kPageSize;
        const int64_t chunk = std::min(kPageSize - page_off, bytes - pos);

        auto it = page_map_.find(page_idx);
        if (it != page_map_.end()) {
            /* Update existing page if new chunk extends it */
            auto& page_vec = it->second->data;
            if (static_cast<size_t>(page_off + chunk) > page_vec.size()) {
                page_vec.resize(static_cast<size_t>(page_off + chunk));
            }
            std::memcpy(page_vec.data() + page_off, data + pos, static_cast<size_t>(chunk));
            lru_.splice(lru_.begin(), lru_, it->second);
        } else {
            CachedPage cp;
            cp.page_index = page_idx;
            cp.data.resize(static_cast<size_t>(page_off + chunk));
            if (page_off > 0) {
                std::memset(cp.data.data(), 0, static_cast<size_t>(page_off));
            }
            std::memcpy(cp.data.data() + page_off, data + pos, static_cast<size_t>(chunk));
            lru_.push_front(std::move(cp));
            page_map_[page_idx] = lru_.begin();
        }
        pos += chunk;
    }

    evict_if_needed_locked();
}

bool PagedHttpStream::is_page_pinned_locked(int64_t page_index) const noexcept {
    if (page_index == 0) return true;
    const int64_t cur_page = cursor_.load(std::memory_order_acquire) / kPageSize;
    return (page_index >= cur_page - 1 && page_index <= cur_page + kPrefetchAheadPages);
}

void PagedHttpStream::evict_if_needed_locked() {
    while (lru_.size() > max_pages_) {
        bool evicted = false;
        for (auto it = lru_.rbegin(); it != lru_.rend(); ++it) {
            if (!is_page_pinned_locked(it->page_index)) {
                auto fwd = std::next(it).base();
                page_map_.erase(fwd->page_index);
                lru_.erase(fwd);
                evicted = true;
                break;
            }
        }
        if (!evicted) {
            /* All pages are pinned (only possible if max_pages_ <= pinned window) */
            break;
        }
    }
}

void PagedHttpStream::prefetch_loop() {
    if (!seekable_) {
        return;
    }

    int consecutive_errors = 0;

    while (true) {
        {
            std::lock_guard<std::mutex> lock(prefetch_mutex_);
            if (prefetch_stop_ || cancelled_.load(std::memory_order_acquire)) {
                return;
            }
        }

        const int64_t cur_page = cursor_.load(std::memory_order_acquire) / kPageSize;
        const int64_t total_len = total_length_.load(std::memory_order_acquire);
        const int64_t total_pages = (total_len >= 0)
                                        ? ((total_len + kPageSize - 1) / kPageSize)
                                        : (cur_page + kPrefetchAheadPages + 1);
        const int64_t max_target = std::min(cur_page + kPrefetchAheadPages, total_pages - 1);

        int64_t missing_page = -1;
        int64_t aligned_start = 0;
        int64_t pages_to_fetch = 0;
        bool wait_main_in_flight = false;
        {
            std::unique_lock<std::mutex> lock(cache_mutex_);
            for (int64_t p = cur_page; p <= max_target; ++p) {
                if (page_map_.find(p) == page_map_.end()) {
                    missing_page = p;
                    break;
                }
            }
            if (missing_page >= 0) {
                aligned_start = missing_page & ~(kCoalescedFetchPages - 1);
                pages_to_fetch = kCoalescedFetchPages;
                if (total_len >= 0) {
                    pages_to_fetch = std::min(pages_to_fetch, total_pages - aligned_start);
                }
                if (pages_to_fetch > 0) {
                    if (overlaps_in_flight_locked(main_in_flight_, aligned_start, pages_to_fetch)) {
                        wait_main_in_flight = true;
                        in_flight_cv_.wait(lock, [this, aligned_start, pages_to_fetch]() {
                            return cancelled_.load(std::memory_order_acquire) ||
                                   !overlaps_in_flight_locked(main_in_flight_, aligned_start, pages_to_fetch);
                        });
                    } else {
                        prefetch_in_flight_.start = aligned_start;
                        prefetch_in_flight_.count = pages_to_fetch;
                    }
                }
            }
        }

        if (wait_main_in_flight) {
            continue;
        }

        if (missing_page < 0) {
            /* Everything up to +512 KB is already cached; wait for cursor change */
            const uint64_t seen_seq = prefetch_reset_seq_.load(std::memory_order_acquire);
            std::unique_lock<std::mutex> lock(prefetch_mutex_);
            prefetch_cv_.wait(lock, [this, cur_page, seen_seq]() {
                return prefetch_stop_ ||
                       cancelled_.load(std::memory_order_acquire) ||
                       (cursor_.load(std::memory_order_acquire) / kPageSize) != cur_page ||
                       prefetch_reset_seq_.load(std::memory_order_acquire) != seen_seq;
            });
            consecutive_errors = 0;
            continue;
        }

        if (pages_to_fetch > 0) {
            bool ok = fetch_and_store_pages(aligned_start, pages_to_fetch, prefetch_token_id_);
            if (ok) {
                /* Guard against short/truncated 206 responses that store earlier pages without
                 * populating missing_page (which would otherwise spin immediately). */
                const int64_t updated_len = total_length_.load(std::memory_order_acquire);
                const int64_t updated_total_pages = (updated_len >= 0)
                                                        ? ((updated_len + kPageSize - 1) / kPageSize)
                                                        : -1;
                if (updated_total_pages < 0 || missing_page < updated_total_pages) {
                    std::lock_guard<std::mutex> lock(cache_mutex_);
                    if (page_map_.find(missing_page) == page_map_.end()) {
                        ok = false;
                    }
                }
            }
            if (ok) {
                consecutive_errors = 0;
            } else if (!cancelled_.load(std::memory_order_acquire)) {
                ++consecutive_errors;
                if (consecutive_errors >= 2) {
                    /* Stop hammering the server; pause until cursor advances or seek() resets. */
                    const uint64_t seen_seq = prefetch_reset_seq_.load(std::memory_order_acquire);
                    std::unique_lock<std::mutex> lock(prefetch_mutex_);
                    prefetch_cv_.wait(lock, [this, cur_page, seen_seq]() {
                        return prefetch_stop_ ||
                               cancelled_.load(std::memory_order_acquire) ||
                               (cursor_.load(std::memory_order_acquire) / kPageSize) != cur_page ||
                               prefetch_reset_seq_.load(std::memory_order_acquire) != seen_seq;
                    });
                    consecutive_errors = 0;
                } else {
                    /* Brief interruptible backoff before retrying a transient prefetch error */
                    std::unique_lock<std::mutex> lock(prefetch_mutex_);
                    prefetch_cv_.wait_for(lock, std::chrono::milliseconds(50), [this]() {
                        return prefetch_stop_ || cancelled_.load(std::memory_order_acquire);
                    });
                }
            }
        }
    }
}

int PagedHttpStream::read_non_seekable(uint8_t* dst, int size) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
    if (seq_offset_ >= seq_buf_.size()) {
        if (seq_eof_ || !accept_ranges_) {
            seq_eof_ = true;
            return AVERROR_EOF;
        }
        std::vector<uint8_t> chunk(static_cast<size_t>(kInitialFetchSize));
        const int64_t cur = cursor_.load(std::memory_order_relaxed);
        const yw_http_response_t resp = fetch_range_with_retry(
            cur,
            kInitialFetchSize,
            chunk.data(),
            main_token_id_
        );
        if (cancelled_.load(std::memory_order_acquire) || resp.error_code == YW_HTTP_CANCELLED) {
            return AVERROR_EXIT;
        }
        if (cur > 0 && resp.http_status != 206) {
            seq_eof_ = true;
            return AVERROR(EIO);
        }
        if (resp.error_code != YW_HTTP_OK || resp.bytes_read <= 0) {
            seq_eof_ = true;
            return AVERROR_EOF;
        }
        const int64_t got = std::clamp(resp.bytes_read, int64_t{0}, kInitialFetchSize);
        seq_buf_.assign(chunk.data(), chunk.data() + got);
        seq_offset_ = 0;
        if (got < kInitialFetchSize) {
            seq_eof_ = true;
        }
    }

    const size_t avail = seq_buf_.size() - seq_offset_;
    const size_t to_copy = std::min(static_cast<size_t>(size), avail);
    std::memcpy(dst, seq_buf_.data() + seq_offset_, to_copy);
    seq_offset_ += to_copy;
    cursor_.fetch_add(static_cast<int64_t>(to_copy), std::memory_order_release);
    return static_cast<int>(to_copy);
}

int PagedHttpStream::read(uint8_t* dst, int size) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
    if (!dst || size <= 0) {
        return AVERROR(EINVAL);
    }

    if (!seekable_) {
        return read_non_seekable(dst, size);
    }

    const int64_t cur = cursor_.load(std::memory_order_relaxed);
    const int64_t total_len = total_length_.load(std::memory_order_acquire);
    if (total_len >= 0 && cur >= total_len) {
        return AVERROR_EOF;
    }

    const int64_t page_idx = cur / kPageSize;
    const int64_t page_off = cur % kPageSize;

    /* Fast path: check LRU cache, or wait if prefetch is already fetching this page */
    const int64_t aligned_start = page_idx & ~(kCoalescedFetchPages - 1);
    int64_t pages_to_fetch = kCoalescedFetchPages;
    if (total_len >= 0) {
        const int64_t total_pages = (total_len + kPageSize - 1) / kPageSize;
        pages_to_fetch = std::min(pages_to_fetch, total_pages - aligned_start);
    }
    pages_to_fetch = std::max<int64_t>(1, pages_to_fetch);

    {
        auto try_read_hit_locked = [&](int& out_res) -> bool {
            auto it = page_map_.find(page_idx);
            if (it == page_map_.end()) {
                return false;
            }
            lru_.splice(lru_.begin(), lru_, it->second);
            const auto& page_data = it->second->data;
            if (static_cast<size_t>(page_off) < page_data.size()) {
                const size_t avail = page_data.size() - static_cast<size_t>(page_off);
                const size_t to_copy = std::min(static_cast<size_t>(size), avail);
                std::memcpy(dst, page_data.data() + page_off, to_copy);
                cursor_.store(cur + static_cast<int64_t>(to_copy), std::memory_order_release);
                cache_hits_.fetch_add(1, std::memory_order_relaxed);
                out_res = static_cast<int>(to_copy);
                return true;
            }
            out_res = AVERROR_EOF;
            return true;
        };

        std::unique_lock<std::mutex> lock(cache_mutex_);
        int hit_res = 0;
        if (try_read_hit_locked(hit_res)) {
            lock.unlock();
            if (hit_res > 0) {
                notify_prefetch();
            }
            return hit_res;
        }

        if (is_page_in_flight_locked(prefetch_in_flight_, page_idx)) {
            in_flight_cv_.wait(lock, [this, page_idx]() {
                return cancelled_.load(std::memory_order_acquire) ||
                       !is_page_in_flight_locked(prefetch_in_flight_, page_idx);
            });
            if (cancelled_.load(std::memory_order_acquire)) {
                return AVERROR_EXIT;
            }
            if (try_read_hit_locked(hit_res)) {
                lock.unlock();
                if (hit_res > 0) {
                    notify_prefetch();
                }
                return hit_res;
            }
        }

        /* Claim in-flight range before releasing cache_mutex_ so prefetch skips duplicates. */
        main_in_flight_.start = aligned_start;
        main_in_flight_.count = pages_to_fetch;
    }

    /* Cache miss: coalesced 256 KB aligned Range fetch */
    cache_misses_.fetch_add(1, std::memory_order_relaxed);

    if (!fetch_and_store_pages(aligned_start, pages_to_fetch, main_token_id_)) {
        if (cancelled_.load(std::memory_order_acquire)) {
            return AVERROR_EXIT;
        }
        return AVERROR(EIO);
    }

    /* Read from newly populated cache page */
    std::lock_guard<std::mutex> lock(cache_mutex_);
    auto it = page_map_.find(page_idx);
    if (it == page_map_.end()) {
        return AVERROR_EOF;
    }
    const auto& page_data = it->second->data;
    if (static_cast<size_t>(page_off) >= page_data.size()) {
        return AVERROR_EOF;
    }
    const size_t avail = page_data.size() - static_cast<size_t>(page_off);
    const size_t to_copy = std::min(static_cast<size_t>(size), avail);
    std::memcpy(dst, page_data.data() + page_off, to_copy);
    cursor_.store(cur + static_cast<int64_t>(to_copy), std::memory_order_release);
    notify_prefetch();
    return static_cast<int>(to_copy);
}

int64_t PagedHttpStream::seek(int64_t offset, int whence) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
    if (!seekable_) {
        return AVERROR(ENOSYS);
    }
    const int64_t total_len = total_length_.load(std::memory_order_acquire);
    if (whence == AVSEEK_SIZE) {
        return total_len >= 0 ? total_len : AVERROR(ENOSYS);
    }

    const int base_whence = whence & ~AVSEEK_FORCE;
    int64_t target = cursor_.load(std::memory_order_relaxed);
    if (base_whence == SEEK_SET) {
        target = offset;
    } else if (base_whence == SEEK_CUR) {
        target += offset;
    } else if (base_whence == SEEK_END) {
        if (total_len < 0) return AVERROR(ENOSYS);
        target = total_len + offset;
    } else {
        return AVERROR(EINVAL);
    }

    if (target < 0) {
        return AVERROR(EINVAL);
    }
    cursor_.store(target, std::memory_order_release);
    prefetch_reset_seq_.fetch_add(1, std::memory_order_release);
    notify_prefetch();
    return target;
}

}  // namespace yw
