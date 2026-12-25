#pragma once

#include <cstdint>
#include <string>

namespace yw {

/**
 * Abstract byte stream source bridged into FFmpeg's AVIOContext.
 */
class StreamSource {
public:
    virtual ~StreamSource() = default;

    /**
     * Reads up to `size` bytes into `dst`.
     * Returns >0 bytes read, 0 on clean EOF, or <0 on error / cancellation.
     */
    virtual int read(uint8_t* dst, int size) = 0;

    /**
     * Seeks to `offset` with `whence` (SEEK_SET=0, SEEK_CUR=1, SEEK_END=2, or AVSEEK_SIZE=0x10000).
     * Returns new byte offset (>=0), total size for AVSEEK_SIZE, or <0 if unsupported/error.
     */
    virtual int64_t seek(int64_t offset, int whence) = 0;

    virtual int64_t size() const = 0;
    virtual bool is_seekable() const = 0;
    virtual bool is_cancelled() const = 0;
    virtual void cancel() = 0;
    virtual std::string error_message() const = 0;
};

}  // namespace yw
