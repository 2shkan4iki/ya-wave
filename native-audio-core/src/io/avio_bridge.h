#pragma once

#include "io/stream_source.h"

struct AVIOContext;

namespace yw {

/**
 * RAII wrapper bridging a StreamSource into an FFmpeg AVIOContext.
 * Uses write_flag=0 and write_packet=nullptr for FFmpeg 7.x and 8.x compatibility.
 */
class AvioBridge {
public:
    static constexpr int kBufferSize = 32768;

    AvioBridge() = default;
    ~AvioBridge();

    AvioBridge(const AvioBridge&) = delete;
    AvioBridge& operator=(const AvioBridge&) = delete;

    bool init(StreamSource* source);
    void reset();

    AVIOContext* context() const noexcept { return avio_ctx_; }

private:
    static int read_packet_cb(void* opaque, uint8_t* buf, int buf_size);
    static int64_t seek_cb(void* opaque, int64_t offset, int whence);

    AVIOContext* avio_ctx_{nullptr};
};

}  // namespace yw
