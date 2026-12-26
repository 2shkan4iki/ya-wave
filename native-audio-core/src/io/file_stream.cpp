#include "io/file_stream.h"

#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstring>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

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

bool starts_with_ci(const std::string& s, const char* prefix) {
    const size_t len = std::strlen(prefix);
    if (s.size() < len) return false;
    for (size_t i = 0; i < len; ++i) {
        if (std::tolower(static_cast<unsigned char>(s[i])) !=
            std::tolower(static_cast<unsigned char>(prefix[i]))) {
            return false;
        }
    }
    return true;
}

bool is_drive_letter_prefix(const std::string& s, size_t offset) {
    return s.size() >= offset + 3 &&
           std::isalpha(static_cast<unsigned char>(s[offset])) &&
           s[offset + 1] == ':' &&
           (s[offset + 2] == '\\' || s[offset + 2] == '/');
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

#ifdef _WIN32
std::wstring utf8_to_wide(const std::string& utf8) {
    if (utf8.empty()) return {};
    const int needed = MultiByteToWideChar(
        CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), nullptr, 0);
    if (needed <= 0) return {};
    std::wstring out(static_cast<size_t>(needed), L'\0');
    MultiByteToWideChar(
        CP_UTF8, 0, utf8.data(), static_cast<int>(utf8.size()), out.data(), needed);
    return out;
}
#endif
}  // namespace

PosixFileStream::~PosixFileStream() {
    close();
}

bool PosixFileStream::is_local_url(const std::string& url) {
    if (url.empty()) {
        return false;
    }
    if (starts_with_ci(url, "http://") || starts_with_ci(url, "https://")) {
        return false;
    }
    if (starts_with_ci(url, "file://")) {
        return true;
    }
    /* Bare Windows drive path (C:\..., C:/...) or UNC path (\\server\share) */
    if (is_drive_letter_prefix(url, 0)) {
        return true;
    }
    if (url.size() >= 2 && url[0] == '\\' && url[1] == '\\') {
        return true;
    }
    /* Bare path (absolute or relative) without a network scheme */
    return url.find("://") == std::string::npos;
}

std::string PosixFileStream::url_to_local_path(const std::string& url) {
    std::string path;
    bool is_unc = false;

    if (starts_with_ci(url, "file://localhost/")) {
        path = percent_decode(url.substr(16)); /* keep leading '/' */
    } else if (starts_with_ci(url, "file://")) {
        const std::string rest = percent_decode(url.substr(7));
        if (!rest.empty() && rest[0] == '/') {
            path = rest;
        } else if (is_drive_letter_prefix(rest, 0)) {
            path = rest;
        } else if (!rest.empty()) {
            /* file://server/share/... -> UNC path */
            is_unc = true;
            path = rest;
        }
    } else {
        return url;
    }

#ifdef _WIN32
    if (is_unc) {
        std::string unc = "\\\\" + path;
        for (char& c : unc) {
            if (c == '/') c = '\\';
        }
        return unc;
    }
    /* Strip leading '/' before Windows drive letter: "/C:/..." -> "C:/..." */
    if (is_drive_letter_prefix(path, 1) && path[0] == '/') {
        path.erase(0, 1);
    }
#else
    if (is_unc) {
        return "//" + path;
    }
#endif
    return path;
}

bool PosixFileStream::open(const std::string& url_or_path) {
    close();
    cancelled_.store(false, std::memory_order_release);
    error_msg_.clear();

    const std::string path = url_to_local_path(url_or_path);
#ifdef _WIN32
    std::lock_guard<std::mutex> lock(io_mutex_);
    const std::wstring wpath = utf8_to_wide(path);
    if (wpath.empty()) {
        error_msg_ = "Failed to convert local path to UTF-16";
        return false;
    }
    HANDLE h = CreateFileW(
        wpath.c_str(),
        GENERIC_READ,
        FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
        nullptr,
        OPEN_EXISTING,
        FILE_ATTRIBUTE_NORMAL,
        nullptr
    );
    if (h == INVALID_HANDLE_VALUE) {
        error_msg_ = "Failed to open local file (Win32 error " +
                     std::to_string(static_cast<unsigned long>(GetLastError())) + ")";
        return false;
    }

    LARGE_INTEGER sz{};
    if (!GetFileSizeEx(h, &sz)) {
        error_msg_ = "Failed to get local file size (Win32 error " +
                     std::to_string(static_cast<unsigned long>(GetLastError())) + ")";
        CloseHandle(h);
        return false;
    }

    handle_ = h;
    file_size_ = static_cast<int64_t>(sz.QuadPart);
    pos_ = 0;
    return true;
#else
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
#endif
}

void PosixFileStream::close() {
#ifdef _WIN32
    std::lock_guard<std::mutex> lock(io_mutex_);
    if (handle_ != nullptr) {
        CloseHandle(static_cast<HANDLE>(handle_));
        handle_ = nullptr;
    }
#else
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
#endif
    file_size_ = -1;
    pos_ = 0;
}

int PosixFileStream::read(uint8_t* dst, int size) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
#ifdef _WIN32
    std::lock_guard<std::mutex> lock(io_mutex_);
    if (handle_ == nullptr || !dst || size <= 0) {
        return AVERROR(EINVAL);
    }
    if (pos_ >= file_size_) {
        return AVERROR_EOF;
    }

    LARGE_INTEGER offset{};
    offset.QuadPart = pos_;
    if (!SetFilePointerEx(static_cast<HANDLE>(handle_), offset, nullptr, FILE_BEGIN)) {
        error_msg_ = "SetFilePointerEx failed (Win32 error " +
                     std::to_string(static_cast<unsigned long>(GetLastError())) + ")";
        return AVERROR(EIO);
    }

    DWORD bytes_read = 0;
    if (!ReadFile(static_cast<HANDLE>(handle_), dst, static_cast<DWORD>(size), &bytes_read, nullptr)) {
        error_msg_ = "ReadFile failed (Win32 error " +
                     std::to_string(static_cast<unsigned long>(GetLastError())) + ")";
        return AVERROR(EIO);
    }
    if (bytes_read == 0) {
        return AVERROR_EOF;
    }
    pos_ += static_cast<int64_t>(bytes_read);
    return static_cast<int>(bytes_read);
#else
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
#endif
}

int64_t PosixFileStream::seek(int64_t offset, int whence) {
    if (cancelled_.load(std::memory_order_acquire)) {
        return AVERROR_EXIT;
    }
#ifdef _WIN32
    std::lock_guard<std::mutex> lock(io_mutex_);
    if (handle_ == nullptr) {
        return AVERROR(EINVAL);
    }
#else
    if (fd_ < 0) {
        return AVERROR(EINVAL);
    }
#endif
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
