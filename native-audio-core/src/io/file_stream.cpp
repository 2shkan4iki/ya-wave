#include "io/file_stream.h"

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

extern "C" {
#include <libavformat/avio.h>
#include <libavutil/error.h>
}

namespace yw {

namespace {
int hex_val(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return 10 + (c - 'a');
    if (c >= 'A' && c <= 'F') return 10 + (c - 'A');
    return -1;
}

std::string percent_decode(const std::string& in) {
    std::string out;
    out.reserve(in.size());
    for (size_t i = 0; i < in.size(); ++i) {
        if (in[i] == '%' && i + 2 < in.size()) {
            const int hi = hex_val(in[i + 1]);
            const int lo = hex_val(in[i + 2]);
            if (hi >= 0 && lo >= 0) {
                out.push_back(static_cast<char>((hi << 4) | lo));
                i += 2;
                continue;
            }
        }
        out.push_back(in[i]);
    }
    return out;
}
}  // namespace

PosixFileStream::~PosixFileStream() {
    close();
}

bool PosixFileStream::is_local_url(const std::string& url) {
    if (url.rfind("http://", 0) == 0 || url.rfind("https://", 0) == 0) {
        return false;
    }
    if (url.rfind("file://", 0) == 0) {
        return true;
    }
    /* Bare path (absolute or relative) without a network scheme */
    return url.find("://") == std::string::npos;
}

std::string PosixFileStream::url_to_local_path(const std::string& url) {
    if (url.rfind("file://localhost/", 0) == 0) {
        return percent_decode(url.substr(16)); /* keep leading '/' */
    }
    if (url.rfind("file://", 0) == 0) {
        return percent_decode(url.substr(7));
    }
    return url;
}

bool PosixFileStream::open(const std::string& url_or_path) {
    close();
    cancelled_.store(false, std::memory_order_release);
    error_msg_.clear();

    const std::string path = url_to_local_path(url_or_path);
    fd_ = ::open(path.c_str(), O_RDONLY);
    if (fd_ < 0) {
        error_msg_ = "Failed to open local file: " + std::string(std::strerror(errno));
        return false;
    }

    struct stat st{};
    if (::fstat(fd_, &st) != 0) {
        error_msg_ = "Failed to stat local file: " + std::string(std::strerror(errno));
        close();
        return false;
    }

    file_size_ = static_cast<int64_t>(st.st_size);
    pos_ = 0;
    return true;
}

void PosixFileStream::close() {
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
    file_size_ = -1;
    pos_ = 0;
}

int PosixFileStream::read(uint8_t* dst, int size) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
    if (fd_ < 0 || !dst || size <= 0) {
        return AVERROR(EINVAL);
    }
    if (pos_ >= file_size_) {
        return AVERROR_EOF;
    }

    const ssize_t n = ::pread(fd_, dst, static_cast<size_t>(size), static_cast<off_t>(pos_));
    if (n < 0) {
        error_msg_ = "pread failed: " + std::string(std::strerror(errno));
        return AVERROR(errno);
    }
    if (n == 0) {
        return AVERROR_EOF;
    }
    pos_ += static_cast<int64_t>(n);
    return static_cast<int>(n);
}

int64_t PosixFileStream::seek(int64_t offset, int whence) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
    if (fd_ < 0) {
        return AVERROR(EINVAL);
    }
    if (whence == AVSEEK_SIZE) {
        return file_size_;
    }

    int64_t target = pos_;
    const int base_whence = whence & ~AVSEEK_FORCE;
    if (base_whence == SEEK_SET) {
        target = offset;
    } else if (base_whence == SEEK_CUR) {
        target = pos_ + offset;
    } else if (base_whence == SEEK_END) {
        target = file_size_ + offset;
    } else {
        return AVERROR(EINVAL);
    }

    if (target < 0) {
        return AVERROR(EINVAL);
    }
    pos_ = target;
    return pos_;
}

}  // namespace yw
