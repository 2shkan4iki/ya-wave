#include "io/avio_bridge.h"

extern "C" {
#include <libavformat/avio.h>
#include <libavutil/error.h>
#include <libavutil/mem.h>
}

namespace yw {

AvioBridge::~AvioBridge() {
    reset();
}

bool AvioBridge::init(StreamSource* source) {
    reset();
    if (!source) return false;

    auto* buffer = static_cast<uint8_t*>(av_malloc(kBufferSize));
    if (!buffer) return false;

    avio_ctx_ = avio_alloc_context(
        buffer,
        kBufferSize,
        0, /* write_flag = 0 (read-only) */
        source,
        &AvioBridge::read_packet_cb,
        nullptr, /* write_packet = nullptr */
        &AvioBridge::seek_cb
    );
    if (!avio_ctx_) {
        av_free(buffer);
        return false;
    }

    avio_ctx_->seekable = source->is_seekable() ? AVIO_SEEKABLE_NORMAL : 0;
    return true;
}

void AvioBridge::reset() {
    if (avio_ctx_) {
        av_freep(&avio_ctx_->buffer);
        avio_context_free(&avio_ctx_);
    }
}

int AvioBridge::read_packet_cb(void* opaque, uint8_t* buf, int buf_size) {
    auto* src = static_cast<StreamSource*>(opaque);
    if (!src) return AVERROR(EINVAL);
    const int ret = src->read(buf, buf_size);
    if (ret == 0) return AVERROR_EOF;
    return ret;
}

int64_t AvioBridge::seek_cb(void* opaque, int64_t offset, int whence) {
    auto* src = static_cast<StreamSource*>(opaque);
    if (!src) return AVERROR(EINVAL);
    return src->seek(offset, whence);
}

}  // namespace yw
