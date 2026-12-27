#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

#include <atomic>
#include <cassert>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include "io/paged_http_stream.h"

extern "C" {
#include <libavformat/avio.h>
}

namespace {

class LoopbackHttpServer {
public:
    enum class Mode {
        Range206,
        NonSeekable200,
        Range206AtZeroThen200,
        StallForever
    };

    LoopbackHttpServer(std::vector<uint8_t> payload, Mode mode)
        : payload_(std::move(payload)), mode_(mode) {
        listen_fd_ = ::socket(AF_INET, SOCK_STREAM, 0);
        assert(listen_fd_ >= 0);
        int opt = 1;
        ::setsockopt(listen_fd_, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        addr.sin_port = 0;
        assert(::bind(listen_fd_, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) == 0);
        assert(::listen(listen_fd_, 16) == 0);

        socklen_t len = sizeof(addr);
        assert(::getsockname(listen_fd_, reinterpret_cast<sockaddr*>(&addr), &len) == 0);
        port_ = ntohs(addr.sin_port);

        thread_ = std::thread(&LoopbackHttpServer::serve_loop, this);
    }

    ~LoopbackHttpServer() {
        stop_.store(true, std::memory_order_release);
        if (listen_fd_ >= 0) {
            ::shutdown(listen_fd_, SHUT_RDWR);
            ::close(listen_fd_);
            listen_fd_ = -1;
        }
        if (thread_.joinable()) {
            thread_.join();
        }
    }

    std::string url() const {
        return "http://127.0.0.1:" + std::to_string(port_) + "/track.bin";
    }

private:
    void serve_loop() {
        while (!stop_.load(std::memory_order_acquire)) {
            sockaddr_in cli{};
            socklen_t cli_len = sizeof(cli);
            const int fd = ::accept(listen_fd_, reinterpret_cast<sockaddr*>(&cli), &cli_len);
            if (fd < 0) break;

            if (mode_ == Mode::StallForever) {
                /* Hold socket open until server stops or client disconnects */
                char tmp[64];
                while (!stop_.load(std::memory_order_acquire)) {
                    const ssize_t r = ::recv(fd, tmp, sizeof(tmp), MSG_DONTWAIT);
                    if (r == 0) break;
                    std::this_thread::sleep_for(std::chrono::milliseconds(5));
                }
                ::close(fd);
                continue;
            }

            char req_buf[2048]{};
            const ssize_t n = ::recv(fd, req_buf, sizeof(req_buf) - 1, 0);
            if (n <= 0) {
                ::close(fd);
                continue;
            }
            const std::string req(req_buf, static_cast<size_t>(n));

            int64_t range_start = 0;
            int64_t range_end = static_cast<int64_t>(payload_.size()) - 1;
            bool has_range = false;
            const size_t rpos = req.find("Range: bytes=");
            if (rpos != std::string::npos) {
                const size_t start_idx = rpos + 13;
                const size_t dash = req.find('-', start_idx);
                const size_t eol = req.find("\r\n", start_idx);
                if (dash != std::string::npos && dash < eol) {
                    range_start = std::stoll(req.substr(start_idx, dash - start_idx));
                    if (dash + 1 < eol) {
                        range_end = std::stoll(req.substr(dash + 1, eol - dash - 1));
                    }
                    has_range = true;
                }
            }

            std::ostringstream hdr;
            const uint8_t* body_ptr = payload_.data();
            size_t body_len = payload_.size();

            if ((mode_ == Mode::Range206 && has_range) ||
                (mode_ == Mode::Range206AtZeroThen200 && has_range && range_start == 0)) {
                if (range_start < 0) range_start = 0;
                if (range_end >= static_cast<int64_t>(payload_.size())) {
                    range_end = static_cast<int64_t>(payload_.size()) - 1;
                }
                body_ptr = payload_.data() + range_start;
                body_len = (range_end >= range_start) ? static_cast<size_t>(range_end - range_start + 1) : 0;

                hdr << "HTTP/1.1 206 Partial Content\r\n"
                    << "Accept-Ranges: bytes\r\n"
                    << "Content-Range: bytes " << range_start << "-" << range_end
                    << "/" << payload_.size() << "\r\n"
                    << "Content-Length: " << body_len << "\r\n"
                    << "Connection: close\r\n\r\n";
            } else {
                hdr << "HTTP/1.1 200 OK\r\n"
                    << "Content-Length: " << body_len << "\r\n"
                    << "Connection: close\r\n\r\n";
            }

            const std::string hdr_str = hdr.str();
            (void)::send(fd, hdr_str.data(), hdr_str.size(), MSG_NOSIGNAL);
            size_t sent = 0;
            while (sent < body_len) {
                const ssize_t s = ::send(fd, body_ptr + sent, body_len - sent, MSG_NOSIGNAL);
                if (s <= 0) break;
                sent += static_cast<size_t>(s);
            }
            ::close(fd);
        }
    }

    std::vector<uint8_t> payload_;
    Mode mode_;
    int listen_fd_{-1};
    uint16_t port_{0};
    std::atomic<bool> stop_{false};
    std::thread thread_;
};

struct TcpHttpClient {
    std::mutex mu;
    std::unordered_map<uint64_t, int> active_fds;
    std::atomic<int> inject_transient_failures{0};

    static yw_http_response_t read_range_cb(
        void* user_data,
        uint64_t token,
        const char* url,
        const char* user_agent,
        int64_t offset,
        int64_t length,
        uint8_t* dst_buf
    ) {
        auto* self = static_cast<TcpHttpClient*>(user_data);
        yw_http_response_t resp{};
        resp.total_length = -1;

        int rem_fail = self->inject_transient_failures.load(std::memory_order_acquire);
        while (rem_fail > 0) {
            if (self->inject_transient_failures.compare_exchange_weak(rem_fail, rem_fail - 1)) {
                resp.error_code = YW_HTTP_TRANSIENT_IO;
                return resp;
            }
        }

        /* Parse http://127.0.0.1:<port>/path */
        const std::string u(url);
        const size_t colon = u.find(':', 7);
        const size_t slash = u.find('/', colon);
        const uint16_t port = static_cast<uint16_t>(std::stoi(u.substr(colon + 1, slash - colon - 1)));
        const std::string path = u.substr(slash);

        const int fd = ::socket(AF_INET, SOCK_STREAM, 0);
        if (fd < 0) {
            resp.error_code = YW_HTTP_TRANSIENT_IO;
            return resp;
        }
        {
            std::lock_guard<std::mutex> lk(self->mu);
            self->active_fds[token] = fd;
        }

        auto unregister_fd = [&]() {
            std::lock_guard<std::mutex> lk(self->mu);
            self->active_fds.erase(token);
            ::close(fd);
        };

        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        addr.sin_port = htons(port);
        if (::connect(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) != 0) {
            unregister_fd();
            resp.error_code = YW_HTTP_TRANSIENT_IO;
            return resp;
        }

        std::ostringstream req;
        req << "GET " << path << " HTTP/1.1\r\n"
            << "Host: 127.0.0.1:" << port << "\r\n"
            << "User-Agent: " << (user_agent ? user_agent : "YaWaveTest") << "\r\n"
            << "Range: bytes=" << offset << "-" << (offset + length - 1) << "\r\n"
            << "Connection: close\r\n\r\n";
        const std::string req_str = req.str();
        if (::send(fd, req_str.data(), req_str.size(), MSG_NOSIGNAL) <= 0) {
            unregister_fd();
            resp.error_code = YW_HTTP_CANCELLED;
            return resp;
        }

        std::string raw;
        char chunk[4096];
        size_t header_end = std::string::npos;
        while (header_end == std::string::npos) {
            const ssize_t r = ::recv(fd, chunk, sizeof(chunk), 0);
            if (r <= 0) {
                unregister_fd();
                resp.error_code = YW_HTTP_CANCELLED;
                return resp;
            }
            raw.append(chunk, static_cast<size_t>(r));
            header_end = raw.find("\r\n\r\n");
        }

        const std::string hdrs = raw.substr(0, header_end);
        if (hdrs.find("206 Partial Content") != std::string::npos) {
            resp.http_status = 206;
            resp.accept_ranges = true;
            const size_t cr = hdrs.find("Content-Range:");
            if (cr != std::string::npos) {
                const size_t sl = hdrs.find('/', cr);
                const size_t eol = hdrs.find("\r\n", sl);
                if (sl != std::string::npos) {
                    resp.total_length = std::stoll(hdrs.substr(sl + 1, eol - sl - 1));
                }
            }
        } else if (hdrs.find("200 OK") != std::string::npos) {
            resp.http_status = 200;
            resp.accept_ranges = (hdrs.find("Accept-Ranges: bytes") != std::string::npos);
            const size_t cl = hdrs.find("Content-Length:");
            if (cl != std::string::npos) {
                const size_t eol = hdrs.find("\r\n", cl);
                resp.total_length = std::stoll(hdrs.substr(cl + 15, eol - (cl + 15)));
            }
        } else {
            unregister_fd();
            resp.http_status = 500;
            resp.error_code = YW_HTTP_FATAL_HTTP;
            return resp;
        }

        int64_t copied = 0;
        const size_t body_start = header_end + 4;
        if (body_start < raw.size()) {
            const int64_t avail = static_cast<int64_t>(raw.size() - body_start);
            const int64_t take = std::min(avail, length);
            std::memcpy(dst_buf, raw.data() + body_start, static_cast<size_t>(take));
            copied += take;
        }

        while (copied < length) {
            const ssize_t r = ::recv(fd, dst_buf + copied, static_cast<size_t>(length - copied), 0);
            if (r <= 0) break;
            copied += static_cast<int64_t>(r);
        }

        unregister_fd();
        resp.bytes_read = copied;
        resp.error_code = YW_HTTP_OK;
        return resp;
    }

    static void cancel_cb(void* user_data, uint64_t token) {
        auto* self = static_cast<TcpHttpClient*>(user_data);
        std::lock_guard<std::mutex> lk(self->mu);
        auto it = self->active_fds.find(token);
        if (it != self->active_fds.end()) {
            ::shutdown(it->second, SHUT_RDWR);
        }
    }

    yw_http_callbacks_t callbacks() {
        return yw_http_callbacks_t{this, &TcpHttpClient::read_range_cb, &TcpHttpClient::cancel_cb};
    }
};

std::vector<uint8_t> make_pattern(size_t size) {
    std::vector<uint8_t> v(size);
    for (size_t i = 0; i < size; ++i) {
        v[i] = static_cast<uint8_t>((i * 31 + 17) & 0xFF);
    }
    return v;
}

void test_206_range_and_moov_seek_and_lru() {
    auto data = make_pattern(1024 * 1024); /* 1 MB */
    LoopbackHttpServer server(data, LoopbackHttpServer::Mode::Range206);
    TcpHttpClient client;

    yw::PagedHttpStream stream(client.callbacks());
    assert(stream.open(server.url(), "YaWave/Test", false));
    assert(stream.is_seekable());
    assert(stream.size() == static_cast<int64_t>(data.size()));
    assert(stream.seek(0, AVSEEK_SIZE) == static_cast<int64_t>(data.size()));

    /* 1. Read first 16 KB (cache hit from initial 128 KB fetch) */
    std::vector<uint8_t> buf(16384);
    assert(stream.read(buf.data(), 16384) == 16384);
    assert(std::memcmp(buf.data(), data.data(), 16384) == 0);
    assert(stream.cache_hits() >= 1);

    /* 2. Seek to near-EOF (simulating MP4 moov-at-EOF) and read 8 KB */
    const int64_t moov_off = static_cast<int64_t>(data.size()) - 8192;
    assert(stream.seek(moov_off, SEEK_SET) == moov_off);
    assert(stream.read(buf.data(), 8192) == 8192);
    assert(std::memcmp(buf.data(), data.data() + moov_off, 8192) == 0);

    /* 3. Seek back to 0: page 0 is pinned -> cache hit! */
    const uint64_t misses_before = stream.cache_misses();
    assert(stream.seek(0, SEEK_SET) == 0);
    assert(stream.read(buf.data(), 4096) == 4096);
    assert(std::memcmp(buf.data(), data.data(), 4096) == 0);
    assert(stream.cache_misses() == misses_before);

    stream.close();
    std::printf("[PASS] test_206_range_and_moov_seek_and_lru (hits=%llu misses=%llu reqs=%llu)\n",
                static_cast<unsigned long long>(stream.cache_hits()),
                static_cast<unsigned long long>(stream.cache_misses()),
                static_cast<unsigned long long>(stream.http_requests()));
}

void test_200_non_seekable_fallback() {
    auto data = make_pattern(64 * 1024); /* 64 KB */
    LoopbackHttpServer server(data, LoopbackHttpServer::Mode::NonSeekable200);
    TcpHttpClient client;

    yw::PagedHttpStream stream(client.callbacks());
    assert(stream.open(server.url(), "YaWave/Test", false));
    assert(!stream.is_seekable());
    assert(stream.seek(0, AVSEEK_SIZE) < 0);

    std::vector<uint8_t> out;
    uint8_t chunk[4096];
    while (true) {
        const int r = stream.read(chunk, sizeof(chunk));
        if (r <= 0) break;
        out.insert(out.end(), chunk, chunk + r);
    }
    assert(out.size() == data.size());
    assert(std::memcmp(out.data(), data.data(), data.size()) == 0);
    std::printf("[PASS] test_200_non_seekable_fallback\n");
}

void test_transient_retry_recovery() {
    auto data = make_pattern(256 * 1024);
    LoopbackHttpServer server(data, LoopbackHttpServer::Mode::Range206);
    TcpHttpClient client;
    client.inject_transient_failures.store(2, std::memory_order_release);

    yw::PagedHttpStream stream(client.callbacks());
    assert(stream.open(server.url(), "YaWave/Test", false));
    assert(stream.size() == static_cast<int64_t>(data.size()));
    assert(stream.http_requests() >= 3);
    std::printf("[PASS] test_transient_retry_recovery (reqs=%llu)\n",
                static_cast<unsigned long long>(stream.http_requests()));
}

void test_instant_mid_request_cancellation() {
    auto data = make_pattern(64 * 1024);
    LoopbackHttpServer server(data, LoopbackHttpServer::Mode::StallForever);
    TcpHttpClient client;

    yw::PagedHttpStream stream(client.callbacks());
    std::atomic<bool> open_result{true};
    auto t0 = std::chrono::steady_clock::now();

    std::thread opener([&]() {
        open_result.store(stream.open(server.url(), "YaWave/Test", false), std::memory_order_release);
    });

    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    auto t_cancel = std::chrono::steady_clock::now();
    stream.cancel();
    opener.join();
    auto t_done = std::chrono::steady_clock::now();

    const auto cancel_ms = std::chrono::duration_cast<std::chrono::milliseconds>(t_done - t_cancel).count();
    assert(!open_result.load());
    assert(cancel_ms < 50);
    (void)t0;
    std::printf("[PASS] test_instant_mid_request_cancellation (unblocked in %lld ms)\n",
                static_cast<long long>(cancel_ms));
}

void test_200_at_nonzero_offset_rejected() {
    /* 1. Seekable stream whose server later returns 200 OK for offset > 0 must reject it (no byte-0 corruption) */
    {
        auto data = make_pattern(512 * 1024);
        LoopbackHttpServer server(data, LoopbackHttpServer::Mode::Range206AtZeroThen200);
        TcpHttpClient client;

        yw::PagedHttpStream stream(client.callbacks());
        assert(stream.open(server.url(), "YaWave/Test", false));
        assert(stream.is_seekable());

        const int64_t seek_off = 256 * 1024;
        assert(stream.seek(seek_off, SEEK_SET) == seek_off);
        std::vector<uint8_t> buf(4096, 0xAA);
        const int r = stream.read(buf.data(), static_cast<int>(buf.size()));
        assert(r < 0); /* Must fail with error, NOT return byte-0 data */
        stream.close();
    }

    /* 2. Non-seekable 200 OK stream larger than kInitialFetchSize must NOT issue offset > 0 requests or replay byte 0 */
    {
        auto data = make_pattern(static_cast<size_t>(yw::PagedHttpStream::kInitialFetchSize) * 2);
        LoopbackHttpServer server(data, LoopbackHttpServer::Mode::NonSeekable200);
        TcpHttpClient client;

        yw::PagedHttpStream stream(client.callbacks());
        assert(stream.open(server.url(), "YaWave/Test", false));
        assert(!stream.is_seekable());

        std::vector<uint8_t> out;
        uint8_t chunk[8192];
        while (true) {
            const int r = stream.read(chunk, sizeof(chunk));
            if (r <= 0) break;
            out.insert(out.end(), chunk, chunk + r);
        }
        assert(out.size() == static_cast<size_t>(yw::PagedHttpStream::kInitialFetchSize));
        assert(std::memcmp(out.data(), data.data(), out.size()) == 0);
        assert(stream.http_requests() == 1);
        stream.close();
    }

    std::printf("[PASS] test_200_at_nonzero_offset_rejected\n");
}

}  // namespace

int main() {
    test_206_range_and_moov_seek_and_lru();
    test_200_non_seekable_fallback();
    test_transient_retry_recovery();
    test_instant_mid_request_cancellation();
    test_200_at_nonzero_offset_rejected();
    return 0;
}
