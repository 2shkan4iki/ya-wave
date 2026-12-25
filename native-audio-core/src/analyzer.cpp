#include "analyzer.h"

#include <algorithm>
#include <atomic>
#include <cstring>
#include <memory>
#include <vector>

#include "io/avio_bridge.h"
#include "io/file_stream.h"
#include "io/paged_http_stream.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
}

namespace yw {

namespace {

int analyzer_interrupt_cb(void* opaque) {
    auto* stop_flag = static_cast<std::atomic<bool>*>(opaque);
    return (stop_flag && stop_flag->load(std::memory_order_acquire)) ? 1 : 0;
}

std::string ff_err_str(int errnum) {
    char buf[AV_ERROR_MAX_STRING_SIZE]{};
    av_strerror(errnum, buf, sizeof(buf));
    return std::string(buf);
}

void write_error(char* out_error, size_t out_error_size, const std::string& msg) {
    if (!out_error || out_error_size == 0) return;
    const size_t n = std::min(msg.size(), out_error_size - 1);
    if (n > 0) {
        std::memcpy(out_error, msg.data(), n);
    }
    out_error[n] = '\0';
}

bool init_mono_s16_swr(
    SwrContext*& swr,
    const AVCodecContext* codec_ctx,
    int32_t out_sample_rate
) {
    swr_free(&swr);

    AVChannelLayout out_layout = AV_CHANNEL_LAYOUT_MONO;
    AVChannelLayout in_layout{};
    int ret = av_channel_layout_copy(&in_layout, &codec_ctx->ch_layout);
    if (ret < 0 || in_layout.order == AV_CHANNEL_ORDER_UNSPEC || in_layout.nb_channels <= 0) {
        av_channel_layout_uninit(&in_layout);
        const int ch = (codec_ctx->ch_layout.nb_channels > 0) ? codec_ctx->ch_layout.nb_channels : 2;
        av_channel_layout_default(&in_layout, ch);
    }

    ret = swr_alloc_set_opts2(
        &swr,
        &out_layout,
        AV_SAMPLE_FMT_S16,
        out_sample_rate,
        &in_layout,
        codec_ctx->sample_fmt,
        codec_ctx->sample_rate > 0 ? codec_ctx->sample_rate : out_sample_rate,
        0,
        nullptr
    );
    av_channel_layout_uninit(&in_layout);

    if (ret < 0 || !swr) {
        swr_free(&swr);
        return false;
    }
    if (swr_init(swr) < 0) {
        swr_free(&swr);
        return false;
    }
    return true;
}

}  // namespace

int32_t analyze_audio_mono_s16le(
    const std::string& url,
    const std::string& user_agent,
    int32_t target_sample_rate,
    const yw_http_callbacks_t* http_callbacks,
    yw_analyze_pcm_cb_t on_pcm,
    void* on_pcm_user_data,
    char* out_error,
    size_t out_error_size
) {
    if (out_error && out_error_size > 0) {
        out_error[0] = '\0';
    }
    if (url.empty()) {
        write_error(out_error, out_error_size, "Empty URL");
        return -1;
    }
    if (!on_pcm) {
        write_error(out_error, out_error_size, "Null PCM callback");
        return -2;
    }

    const int32_t out_sr = (target_sample_rate <= 0)
        ? 8000
        : std::clamp(target_sample_rate, 4000, 48000);

    std::atomic<bool> stop_flag{false};
    std::shared_ptr<StreamSource> stream;
    AvioBridge avio_bridge;
    AVFormatContext* fmt_ctx = nullptr;
    AVCodecContext* codec_ctx = nullptr;
    SwrContext* swr_ctx = nullptr;
    AVPacket* pkt = nullptr;
    AVFrame* frame = nullptr;

    auto cleanup = [&]() {
        if (frame) av_frame_free(&frame);
        if (pkt) av_packet_free(&pkt);
        if (swr_ctx) swr_free(&swr_ctx);
        if (codec_ctx) avcodec_free_context(&codec_ctx);
        if (fmt_ctx) {
            fmt_ctx->pb = nullptr; /* owned by AvioBridge */
            avformat_close_input(&fmt_ctx);
        }
        avio_bridge.reset();
        stream.reset();
    };

    /* 1. Open StreamSource (local file or paged HTTP) */
    if (PosixFileStream::is_local_url(url)) {
        auto fs = std::make_shared<PosixFileStream>();
        if (!fs->open(url)) {
            write_error(out_error, out_error_size, fs->error_message());
            return -3;
        }
        stream = std::move(fs);
    } else {
        if (!http_callbacks || !http_callbacks->read_range) {
            write_error(out_error, out_error_size, "HTTP callbacks not provided for remote URL");
            return -4;
        }
        auto hs = std::make_shared<PagedHttpStream>(*http_callbacks);
        if (!hs->open(url, user_agent, false)) {
            write_error(out_error, out_error_size, hs->error_message());
            return -5;
        }
        stream = std::move(hs);
    }

    /* 2. Bridge into AVIOContext & open AVFormatContext */
    if (!avio_bridge.init(stream.get())) {
        write_error(out_error, out_error_size, "Failed to allocate AVIOContext");
        cleanup();
        return -6;
    }

    fmt_ctx = avformat_alloc_context();
    if (!fmt_ctx) {
        write_error(out_error, out_error_size, "Failed to allocate AVFormatContext");
        cleanup();
        return -7;
    }
    fmt_ctx->pb = avio_bridge.context();
    fmt_ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    fmt_ctx->probesize = 262144;
    fmt_ctx->max_analyze_duration = 500000;
    fmt_ctx->interrupt_callback.callback = &analyzer_interrupt_cb;
    fmt_ctx->interrupt_callback.opaque = &stop_flag;

    int ret = avformat_open_input(&fmt_ctx, nullptr, nullptr, nullptr);
    if (ret < 0) {
        write_error(out_error, out_error_size, "avformat_open_input failed: " + ff_err_str(ret));
        cleanup();
        return -8;
    }

    ret = avformat_find_stream_info(fmt_ctx, nullptr);
    if (ret < 0) {
        write_error(out_error, out_error_size, "avformat_find_stream_info failed: " + ff_err_str(ret));
        cleanup();
        return -9;
    }

    const int stream_idx = av_find_best_stream(fmt_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (stream_idx < 0) {
        write_error(out_error, out_error_size, "No audio stream found");
        cleanup();
        return -10;
    }

    AVStream* audio_stream = fmt_ctx->streams[stream_idx];
    const AVCodec* decoder = avcodec_find_decoder(audio_stream->codecpar->codec_id);
    if (!decoder) {
        write_error(out_error, out_error_size, "Audio decoder not found");
        cleanup();
        return -11;
    }

    codec_ctx = avcodec_alloc_context3(decoder);
    if (!codec_ctx) {
        write_error(out_error, out_error_size, "Failed to allocate AVCodecContext");
        cleanup();
        return -12;
    }

    ret = avcodec_parameters_to_context(codec_ctx, audio_stream->codecpar);
    if (ret < 0) {
        write_error(out_error, out_error_size, "avcodec_parameters_to_context failed: " + ff_err_str(ret));
        cleanup();
        return -13;
    }

    ret = avcodec_open2(codec_ctx, decoder, nullptr);
    if (ret < 0) {
        write_error(out_error, out_error_size, "avcodec_open2 failed: " + ff_err_str(ret));
        cleanup();
        return -14;
    }

    if (!init_mono_s16_swr(swr_ctx, codec_ctx, out_sr)) {
        write_error(out_error, out_error_size, "Failed to initialize SwrContext");
        cleanup();
        return -15;
    }

    pkt = av_packet_alloc();
    frame = av_frame_alloc();
    if (!pkt || !frame) {
        write_error(out_error, out_error_size, "Failed to allocate AVPacket/AVFrame");
        cleanup();
        return -16;
    }

    const int in_sample_rate = codec_ctx->sample_rate > 0 ? codec_ctx->sample_rate : out_sr;
    std::vector<int16_t> out_buf(4096);

    auto emit_converted = [&](const uint8_t* const* in_data, int in_samples, int src_sr) -> int32_t {
        const int effective_sr = src_sr > 0 ? src_sr : in_sample_rate;
        const int64_t delay = swr_get_delay(swr_ctx, effective_sr);
        const int64_t max_out =
            av_rescale_rnd(delay + in_samples, out_sr, effective_sr, AV_ROUND_UP) + 32;
        if (max_out > 0 && static_cast<size_t>(max_out) > out_buf.size()) {
            out_buf.resize(static_cast<size_t>(max_out));
        }

        uint8_t* dst_planes[1] = {reinterpret_cast<uint8_t*>(out_buf.data())};
        const int converted = swr_convert(
            swr_ctx,
            dst_planes,
            static_cast<int>(out_buf.size()),
            in_data,
            in_samples
        );
        if (converted < 0) {
            write_error(out_error, out_error_size, "swr_convert failed: " + ff_err_str(converted));
            return -17;
        }
        if (converted > 0) {
            if (!on_pcm(on_pcm_user_data, out_buf.data(), static_cast<int32_t>(converted))) {
                stop_flag.store(true, std::memory_order_release);
                stream->cancel();
                return 1;
            }
        }
        return 0;
    };

    /* 3. Demux & decode loop */
    while (!stop_flag.load(std::memory_order_acquire)) {
        ret = av_read_frame(fmt_ctx, pkt);
        if (ret == AVERROR_EOF) {
            break;
        }
        if (ret < 0) {
            if (stop_flag.load(std::memory_order_acquire) || ret == AVERROR_EXIT) {
                cleanup();
                return 1;
            }
            write_error(out_error, out_error_size, "av_read_frame failed: " + ff_err_str(ret));
            cleanup();
            return -18;
        }

        if (pkt->stream_index != stream_idx) {
            av_packet_unref(pkt);
            continue;
        }

        ret = avcodec_send_packet(codec_ctx, pkt);
        av_packet_unref(pkt);
        if (ret < 0 && ret != AVERROR(EAGAIN)) {
            if (ret == AVERROR_INVALIDDATA) {
                continue;
            }
            write_error(out_error, out_error_size, "avcodec_send_packet failed: " + ff_err_str(ret));
            cleanup();
            return -19;
        }

        while (!stop_flag.load(std::memory_order_acquire)) {
            ret = avcodec_receive_frame(codec_ctx, frame);
            if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF) {
                break;
            }
            if (ret < 0) {
                if (ret == AVERROR_INVALIDDATA) {
                    break;
                }
                write_error(out_error, out_error_size, "avcodec_receive_frame failed: " + ff_err_str(ret));
                cleanup();
                return -20;
            }

            const int32_t emit_rc = emit_converted(
                const_cast<const uint8_t* const*>(frame->extended_data),
                frame->nb_samples,
                frame->sample_rate
            );
            av_frame_unref(frame);
            if (emit_rc != 0) {
                cleanup();
                return emit_rc;
            }
        }
    }

    /* 4. Flush decoder */
    if (!stop_flag.load(std::memory_order_acquire)) {
        ret = avcodec_send_packet(codec_ctx, nullptr);
        if (ret >= 0 || ret == AVERROR_EOF) {
            while (!stop_flag.load(std::memory_order_acquire)) {
                ret = avcodec_receive_frame(codec_ctx, frame);
                if (ret == AVERROR(EAGAIN) || ret == AVERROR_EOF || ret < 0) {
                    break;
                }
                const int32_t emit_rc = emit_converted(
                    const_cast<const uint8_t* const*>(frame->extended_data),
                    frame->nb_samples,
                    frame->sample_rate
                );
                av_frame_unref(frame);
                if (emit_rc != 0) {
                    cleanup();
                    return emit_rc;
                }
            }
        }
    }

    /* 5. Flush SwrContext delay */
    while (!stop_flag.load(std::memory_order_acquire)) {
        uint8_t* dst_planes[1] = {reinterpret_cast<uint8_t*>(out_buf.data())};
        const int converted = swr_convert(
            swr_ctx,
            dst_planes,
            static_cast<int>(out_buf.size()),
            nullptr,
            0
        );
        if (converted < 0) {
            write_error(out_error, out_error_size, "swr_convert flush failed: " + ff_err_str(converted));
            cleanup();
            return -21;
        }
        if (converted == 0) {
            break;
        }
        if (!on_pcm(on_pcm_user_data, out_buf.data(), static_cast<int32_t>(converted))) {
            stop_flag.store(true, std::memory_order_release);
            stream->cancel();
            cleanup();
            return 1;
        }
    }

    const bool cancelled = stop_flag.load(std::memory_order_acquire);
    cleanup();
    return cancelled ? 1 : 0;
}

}  // namespace yw
