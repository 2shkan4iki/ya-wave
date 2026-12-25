#pragma once

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>

#include "io/stream_source.h"

namespace yw {

/**
 * Cross-platform local file stream source (POSIX pread / Win32 CreateFileW).
 * Supports bare filesystem paths (POSIX, Windows drive/UNC) and percent-encoded `file://` URLs.
 */
class PosixFileStream final : public StreamSource {
public:
    PosixFileStream() = default;
    ~PosixFileStream() override;

    PosixFileStream(const PosixFileStream&) = delete;
    PosixFileStream& operator=(const PosixFileStream&) = delete;

    static bool is_local_url(const std::string& url);
    static std::string url_to_local_path(const std::string& url);

    bool open(const std::string& url_or_path);
    void close();

    int read(uint8_t* dst, int size) override;
    int64_t seek(int64_t offset, int whence) override;
    int64_t size() const override { return file_size_; }
    bool is_seekable() const override {
#ifdef _WIN32
        return handle_ != nullptr && file_size_ >= 0;
#else
        return fd_ >= 0 && file_size_ >= 0;
#endif
    }
    bool is_cancelled() const override { return cancelled_.load(std::memory_order_acquire); }
    void cancel() override { cancelled_.store(true, std::memory_order_release); }
    std::string error_message() const override { return error_msg_; }

private:
#ifdef _WIN32
    void* handle_{nullptr};
    std::mutex io_mutex_;
#else
    int fd_{-1};
#endif
    int64_t file_size_{-1};
    int64_t pos_{0};
    std::atomic<bool> cancelled_{false};
    std::string error_msg_;
};

}  // namespace yw
