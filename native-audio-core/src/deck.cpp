#include "deck.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

#include "io/file_stream.h"
#include "io/paged_http_stream.h"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/mathematics.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
}

namespace yw {

namespace {

int ffmpeg_interrupt_cb(void* opaque) {
    auto* stop_flag = static_cast<std::atomic<bool>*>(opaque);
    return (stop_flag && stop_flag->load(std::memory_order_acquire)) ? 1 : 0;
}

std::string ff_err_str(int errnum) {
    char buf[AV_ERROR_MAX_STRING_SIZE]{};
    av_strerror(errnum, buf, sizeof(buf));
    return std::string(buf);
}

void normalize_channel_layout(
    AVChannelLayout& dst,
    const AVChannelLayout* primary,
    const AVChannelLayout* fallback
) {
    dst = AVChannelLayout{};
    const AVChannelLayout* src = nullptr;
    if (primary && primary->nb_channels > 0) {
        src = primary;
    } else if (fallback && fallback->nb_channels > 0) {
        src = fallback;
    }
    if (src && src->order != AV_CHANNEL_ORDER_UNSPEC) {
        if (av_channel_layout_copy(&dst, src) >= 0) {
            return;
        }
        av_channel_layout_uninit(&dst);
    }
    const int ch = (src && src->nb_channels > 0) ? src->nb_channels : 2;
    av_channel_layout_default(&dst, ch);
}

bool init_swr(
    SwrContext*& swr,
    int32_t in_sample_rate,
    AVSampleFormat in_sample_fmt,
    const AVChannelLayout& in_layout,
    int32_t out_sample_rate
) {
    swr_free(&swr);

    AVChannelLayout out_layout = AV_CHANNEL_LAYOUT_STEREO;
    const int ret = swr_alloc_set_opts2(
        &swr,
        &out_layout,
        AV_SAMPLE_FMT_FLT,
        out_sample_rate,
        &in_layout,
        in_sample_fmt,
        in_sample_rate > 0 ? in_sample_rate : out_sample_rate,
        0,
        nullptr
    );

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

Deck::Deck()
    : ring_(PcmRingBuffer::kDefaultCapacityFrames, /*allocate_now=*/false),
      dsp_frame_tb_(DjDspProcessor::neutral_frame()) {
    codec_[0] = '\0';
    error_[0] = '\0';
}

Deck::~Deck() {
    close_and_join();
}

std::string Deck::normalize_codec_name(int codec_id_int) {
    const auto id = static_cast<AVCodecID>(codec_id_int);
    switch (id) {
        case AV_CODEC_ID_FLAC:
            return "flac";
        case AV_CODEC_ID_MP3:
            return "mp3";
        case AV_CODEC_ID_AAC:
        case AV_CODEC_ID_AAC_LATM:
            return "aac";
        case AV_CODEC_ID_OPUS:
            return "opus";
        case AV_CODEC_ID_VORBIS:
            return "vorbis";
        default:
            break;
    }
    if (id >= AV_CODEC_ID_FIRST_AUDIO && id < AV_CODEC_ID_ADPCM_IMA_QT) {
        /* All uncompressed PCM codecs map to "wav" */
        return "wav";
    }
    const char* name = avcodec_get_name(id);
    if (!name || !name[0]) return "";
    return std::string(name);
}

void Deck::set_error(const std::string& msg) {
    std::lock_guard<std::mutex> lock(meta_mutex_);
    std::strncpy(error_, msg.c_str(), sizeof(error_) - 1);
    error_[sizeof(error_) - 1] = '\0';
}

void Deck::set_codec(const std::string& codec) {
    std::lock_guard<std::mutex> lock(meta_mutex_);
    std::strncpy(codec_, codec.c_str(), sizeof(codec_) - 1);
    codec_[sizeof(codec_) - 1] = '\0';
}

void Deck::copy_codec(char out[16]) const noexcept {
    std::lock_guard<std::mutex> lock(meta_mutex_);
    std::memcpy(out, codec_, 16);
}

void Deck::copy_error(char out[256]) const noexcept {
    std::lock_guard<std::mutex> lock(meta_mutex_);
    std::memcpy(out, error_, 256);
}

double Deck::played_source_frames() const noexcept {
    return u64_to_double(played_source_frames_bits_.load(std::memory_order_acquire));
}

void Deck::set_played_source_frames(double frames) noexcept {
    played_source_frames_bits_.store(double_to_u64(std::max(0.0, frames)), std::memory_order_release);
}

void Deck::advance_played_source_frames(double delta_frames) noexcept {
    if (delta_frames <= 0.0) return;
    const double cur = played_source_frames();
    set_played_source_frames(cur + delta_frames);
}

int64_t Deck::position_ms() const noexcept {
    const int32_t sr = std::max(8000, active_sample_rate_.load(std::memory_order_acquire));
    const double sec = played_source_frames() / static_cast<double>(sr);
    const int64_t ms = static_cast<int64_t>(std::llround(sec * 1000.0));
    const int64_t dur = duration_ms_.load(std::memory_order_acquire);
    if (dur > 0 && ms > dur) return dur;
    return std::max<int64_t>(0, ms);
}

int64_t Deck::buffered_ms() const noexcept {
    const int32_t sr = std::max(8000, active_sample_rate_.load(std::memory_order_acquire));
    const double ring_sec = static_cast<double>(ring_.available_read()) / static_cast<double>(sr);
    const int64_t pos = position_ms();
    const int64_t buf = pos + static_cast<int64_t>(std::llround(ring_sec * 1000.0));
    const int64_t dur = duration_ms_.load(std::memory_order_acquire);
    if (eof_reached_.load(std::memory_order_acquire) && dur > 0) {
        return dur;
    }
    if (dur > 0 && buf > dur) return dur;
    return std::max(pos, buf);
}

void Deck::set_target_sample_rate(int32_t sample_rate) {
    const int32_t clamped = std::clamp(sample_rate, 8000, 192000);
    {
        std::lock_guard<std::mutex> lock(wake_mutex_);
        target_sample_rate_.store(clamped, std::memory_order_release);
    }
    wake_cv_.notify_one();
}

void Deck::set_consuming(bool consuming) {
    if (consuming_.load(std::memory_order_relaxed) == consuming) {
        return;
    }
    {
        std::lock_guard<std::mutex> lock(wake_mutex_);
        consuming_.store(consuming, std::memory_order_release);
    }
    if (consuming) {
        wake_cv_.notify_one();
    }
}

void Deck::set_normalization_db(float gain_db) noexcept {
    const float clamped = std::isfinite(gain_db) ? std::clamp(gain_db, -24.0f, 12.0f) : 0.0f;
    normalization_db_.store(clamped, std::memory_order_release);
    normalization_linear_.store(
        static_cast<float>(std::pow(10.0, static_cast<double>(clamped) / 20.0)),
        std::memory_order_release
    );
}

void Deck::set_dsp_frame(const yw_deck_dsp_frame_t& frame) noexcept {
    dsp_frame_tb_.write(frame);
}

bool Deck::matches_preload(
    const std::string& url,
    const std::string& user_agent,
    float start_position_sec
) const {
    const DeckState st = state_.load(std::memory_order_acquire);
    if (st != DeckState::Opening && st != DeckState::Ready) {
        return false;
    }
    std::lock_guard<std::mutex> lock(meta_mutex_);
    if (spec_.url.empty() || spec_.url != url || spec_.user_agent != user_agent) {
        return false;
    }
    const float req_start = std::isfinite(start_position_sec) ? std::max(0.0f, start_position_sec) : 0.0f;
    return std::abs(spec_.start_position_sec - req_start) < 0.05f;
}

bool Deck::can_reuse_preload_with_seek(
    const std::string& url,
    const std::string& user_agent
) const {
    if (state_.load(std::memory_order_acquire) != DeckState::Ready) {
        return false;
    }
    {
        std::lock_guard<std::mutex> lock(meta_mutex_);
        if (spec_.url.empty() || spec_.url != url || spec_.user_agent != user_agent) {
            return false;
        }
    }
    std::lock_guard<std::mutex> slock(stream_mutex_);
    return active_stream_ && active_stream_->is_seekable();
}

bool Deck::reposition_preload(float target_sec) {
    const float clamped = std::isfinite(target_sec) ? std::max(0.0f, target_sec) : 0.0f;
    {
        std::lock_guard<std::mutex> lock(wake_mutex_);
        DeckState expected = DeckState::Ready;
        if (!state_.compare_exchange_strong(
                expected, DeckState::Opening, std::memory_order_acq_rel)) {
            return false;
        }
        seek_target_sec_.store(clamped, std::memory_order_release);
        seek_pending_.store(true, std::memory_order_release);
        rebuffer_on_seek_.store(true, std::memory_order_release);
    }
    {
        std::lock_guard<std::mutex> mlock(meta_mutex_);
        spec_.start_position_sec = clamped;
    }
    wake_cv_.notify_all();
    return true;
}

void Deck::flush_ring_and_reset_rt(double new_pos_frames, bool release_buffers) {
    flush_pending_.store(1, std::memory_order_seq_cst);
    while (rt_busy_.load(std::memory_order_seq_cst) != 0) {
        std::this_thread::yield();
    }
    ring_.reset_unsafe();
    if (release_buffers) {
        ring_.release();
        rate_processor_.reset();
    } else if (rate_processor_) {
        rate_processor_->reset();
    }
    const int32_t sr = std::max(8000, active_sample_rate_.load(std::memory_order_acquire));
    const int32_t fade_in_samples = std::max(1, sr * 8 / 1000);
    pending_fade_in_samples_.store(fade_in_samples, std::memory_order_release);
    set_played_source_frames(new_pos_frames);
    eof_reached_.store(false, std::memory_order_release);
    flush_pending_.store(0, std::memory_order_seq_cst);
}

void Deck::request_seek(float target_sec) {
    const float clamped = std::isfinite(target_sec) ? std::max(0.0f, target_sec) : 0.0f;
    {
        std::lock_guard<std::mutex> lock(wake_mutex_);
        seek_target_sec_.store(clamped, std::memory_order_release);
        seek_pending_.store(true, std::memory_order_release);
    }
    wake_cv_.notify_one();
}

void Deck::close_and_join() {
    {
        std::lock_guard<std::mutex> lock(wake_mutex_);
        stop_requested_.store(true, std::memory_order_release);
    }
    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        if (active_stream_) {
            active_stream_->cancel();
        }
    }
    wake_cv_.notify_all();
    if (decode_thread_.joinable()) {
        decode_thread_.join();
    }
    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        active_stream_.reset();
    }

    flush_ring_and_reset_rt(0.0, /*release_buffers=*/true);
    pending_fade_in_samples_.store(0, std::memory_order_release);
    fade_ramp_.reset(1.0f);
    retire_fade_.reset();
    dsp_frame_tb_.write(DjDspProcessor::neutral_frame());

    state_.store(DeckState::Idle, std::memory_order_release);
    eof_reached_.store(false, std::memory_order_release);
    seek_pending_.store(false, std::memory_order_release);
    rebuffer_on_seek_.store(false, std::memory_order_release);
    consuming_.store(true, std::memory_order_release);
    duration_ms_.store(0, std::memory_order_release);
    {
        std::lock_guard<std::mutex> lock(meta_mutex_);
        spec_ = DeckLoadSpec{};
        codec_[0] = '\0';
        error_[0] = '\0';
    }
}

void Deck::open_async(
    const DeckLoadSpec& spec,
    const yw_http_callbacks_t& http_cb,
    int32_t output_sample_rate
) {
    close_and_join();

    ring_.allocate();
    if (!rate_processor_) {
        rate_processor_ = std::make_unique<RateProcessor>();
    }

    open_generation_.fetch_add(1, std::memory_order_acq_rel);
    const int32_t sr = std::clamp(output_sample_rate, 8000, 192000);
    target_sample_rate_.store(sr, std::memory_order_release);
    active_sample_rate_.store(sr, std::memory_order_release);
    set_normalization_db(spec.normalization_db);
    stop_requested_.store(false, std::memory_order_release);
    eof_reached_.store(false, std::memory_order_release);
    seek_pending_.store(false, std::memory_order_release);
    rebuffer_on_seek_.store(false, std::memory_order_release);

    DeckLoadSpec clean_spec = spec;
    clean_spec.start_position_sec = std::isfinite(spec.start_position_sec)
                                        ? std::max(0.0f, spec.start_position_sec)
                                        : 0.0f;
    {
        std::lock_guard<std::mutex> lock(meta_mutex_);
        spec_ = clean_spec;
        codec_[0] = '\0';
        error_[0] = '\0';
    }
    set_played_source_frames(static_cast<double>(clean_spec.start_position_sec) * static_cast<double>(sr));
    state_.store(DeckState::Opening, std::memory_order_release);

    decode_thread_ = std::thread(&Deck::decode_thread_main, this, clean_spec, http_cb, sr);
}

void Deck::decode_thread_main(DeckLoadSpec spec, yw_http_callbacks_t http_cb, int32_t initial_sr) {
    AVFormatContext* fmt_ctx = nullptr;
    AVCodecContext* codec_ctx = nullptr;
    SwrContext* swr_ctx = nullptr;
    int32_t swr_in_sr = 0;
    AVSampleFormat swr_in_fmt = AV_SAMPLE_FMT_NONE;
    AVChannelLayout swr_in_ch_layout{};
    AVPacket* pkt = nullptr;
    AVFrame* frame = nullptr;
    AvioBridge avio_bridge;

    auto cleanup = [&]() {
        if (frame) av_frame_free(&frame);
        if (pkt) av_packet_free(&pkt);
        if (swr_ctx) swr_free(&swr_ctx);
        av_channel_layout_uninit(&swr_in_ch_layout);
        if (codec_ctx) avcodec_free_context(&codec_ctx);
        if (fmt_ctx) {
            fmt_ctx->pb = nullptr; /* owned by AvioBridge */
            avformat_close_input(&fmt_ctx);
        }
        avio_bridge.reset();
        std::lock_guard<std::mutex> lock(stream_mutex_);
        active_stream_.reset();
    };

    /* 1. Open StreamSource (local file or paged HTTP) */
    const bool is_local_stream = PosixFileStream::is_local_url(spec.url);
    const int32_t prebuffer_frames = std::min<int32_t>(
        is_local_stream ? kLocalPrebufferFrames : kHttpPrebufferFrames,
        static_cast<int32_t>(ring_.capacity_frames() / 2)
    );
    std::shared_ptr<StreamSource> stream;
    if (is_local_stream) {
        auto fs = std::make_shared<PosixFileStream>();
        if (!fs->open(spec.url)) {
            set_error(fs->error_message());
            state_.store(DeckState::Failed, std::memory_order_release);
            return;
        }
        stream = std::move(fs);
    } else {
        auto hs = std::make_shared<PagedHttpStream>(http_cb);
        {
            std::lock_guard<std::mutex> lock(stream_mutex_);
            active_stream_ = hs;
        }
        if (!hs->open(spec.url, spec.user_agent, spec.expect_flac)) {
            if (!stop_requested_.load(std::memory_order_acquire)) {
                set_error(hs->error_message());
                state_.store(DeckState::Failed, std::memory_order_release);
            }
            cleanup();
            return;
        }
        stream = std::move(hs);
    }

    {
        std::lock_guard<std::mutex> lock(stream_mutex_);
        active_stream_ = stream;
    }

    if (stop_requested_.load(std::memory_order_acquire)) {
        cleanup();
        return;
    }

    /* 2. Bridge into AVIOContext & open AVFormatContext */
    if (!avio_bridge.init(stream.get())) {
        set_error("Failed to allocate AVIOContext");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    fmt_ctx = avformat_alloc_context();
    if (!fmt_ctx) {
        set_error("Failed to allocate AVFormatContext");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }
    fmt_ctx->pb = avio_bridge.context();
    fmt_ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    fmt_ctx->probesize = 262144;
    fmt_ctx->max_analyze_duration = 500000;
    fmt_ctx->interrupt_callback.callback = &ffmpeg_interrupt_cb;
    fmt_ctx->interrupt_callback.opaque = &stop_requested_;

    int ret = avformat_open_input(&fmt_ctx, nullptr, nullptr, nullptr);
    if (ret < 0) {
        if (!stop_requested_.load(std::memory_order_acquire)) {
            set_error("avformat_open_input failed: " + ff_err_str(ret));
            state_.store(DeckState::Failed, std::memory_order_release);
        }
        cleanup();
        return;
    }

    ret = avformat_find_stream_info(fmt_ctx, nullptr);
    if (ret < 0) {
        if (!stop_requested_.load(std::memory_order_acquire)) {
            set_error("avformat_find_stream_info failed: " + ff_err_str(ret));
            state_.store(DeckState::Failed, std::memory_order_release);
        }
        cleanup();
        return;
    }

    const int stream_idx = av_find_best_stream(fmt_ctx, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (stream_idx < 0) {
        set_error("No audio stream found");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    AVStream* audio_stream = fmt_ctx->streams[stream_idx];
    const AVCodec* decoder = avcodec_find_decoder(audio_stream->codecpar->codec_id);
    if (!decoder) {
        set_error("Audio decoder not found");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    codec_ctx = avcodec_alloc_context3(decoder);
    if (!codec_ctx) {
        set_error("Failed to allocate AVCodecContext");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    ret = avcodec_parameters_to_context(codec_ctx, audio_stream->codecpar);
    if (ret < 0) {
        set_error("avcodec_parameters_to_context failed: " + ff_err_str(ret));
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    ret = avcodec_open2(codec_ctx, decoder, nullptr);
    if (ret < 0) {
        set_error("avcodec_open2 failed: " + ff_err_str(ret));
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    /* Record codec, start_time offset, and duration */
    set_codec(normalize_codec_name(static_cast<int>(codec_ctx->codec_id)));
    double stream_start_sec = 0.0;
    if (audio_stream->start_time != AV_NOPTS_VALUE) {
        stream_start_sec = static_cast<double>(audio_stream->start_time) * av_q2d(audio_stream->time_base);
    } else if (fmt_ctx->start_time != AV_NOPTS_VALUE) {
        stream_start_sec = static_cast<double>(fmt_ctx->start_time) / static_cast<double>(AV_TIME_BASE);
    }

    int64_t dur_ms = 0;
    if (audio_stream->duration != AV_NOPTS_VALUE && audio_stream->duration > 0) {
        const double sec = static_cast<double>(audio_stream->duration) * av_q2d(audio_stream->time_base);
        dur_ms = static_cast<int64_t>(std::llround(sec * 1000.0));
    } else if (fmt_ctx->duration != AV_NOPTS_VALUE && fmt_ctx->duration > 0) {
        dur_ms = static_cast<int64_t>(std::llround(static_cast<double>(fmt_ctx->duration) / 1000.0));
    }
    duration_ms_.store(std::max<int64_t>(0, dur_ms), std::memory_order_release);

    int32_t out_sr = target_sample_rate_.load(std::memory_order_acquire);
    if (out_sr <= 0) out_sr = initial_sr;
    active_sample_rate_.store(out_sr, std::memory_order_release);

    auto reset_swr_from_codec = [&]() -> bool {
        if (codec_ctx->sample_fmt == AV_SAMPLE_FMT_NONE) {
            swr_free(&swr_ctx);
            av_channel_layout_uninit(&swr_in_ch_layout);
            swr_in_sr = 0;
            swr_in_fmt = AV_SAMPLE_FMT_NONE;
            return true;
        }
        const int32_t init_sr = codec_ctx->sample_rate > 0 ? codec_ctx->sample_rate : out_sr;
        AVChannelLayout init_layout{};
        normalize_channel_layout(init_layout, &codec_ctx->ch_layout, nullptr);
        if (!init_swr(swr_ctx, init_sr, codec_ctx->sample_fmt, init_layout, out_sr)) {
            av_channel_layout_uninit(&init_layout);
            return false;
        }
        swr_in_sr = init_sr;
        swr_in_fmt = codec_ctx->sample_fmt;
        av_channel_layout_uninit(&swr_in_ch_layout);
        swr_in_ch_layout = init_layout;
        return true;
    };

    auto ensure_swr_for_frame = [&](const AVFrame* f) -> bool {
        const int32_t f_sr = (f->sample_rate > 0)
            ? f->sample_rate
            : (codec_ctx->sample_rate > 0 ? codec_ctx->sample_rate : out_sr);
        const AVSampleFormat f_fmt = (f->format != AV_SAMPLE_FMT_NONE)
            ? static_cast<AVSampleFormat>(f->format)
            : codec_ctx->sample_fmt;
        AVChannelLayout f_layout{};
        normalize_channel_layout(f_layout, &f->ch_layout, &codec_ctx->ch_layout);

        const bool changed = (swr_ctx == nullptr) ||
                             (f_sr != swr_in_sr) ||
                             (f_fmt != swr_in_fmt) ||
                             (av_channel_layout_compare(&f_layout, &swr_in_ch_layout) != 0);
        if (!changed) {
            av_channel_layout_uninit(&f_layout);
            return true;
        }

        if (!init_swr(swr_ctx, f_sr, f_fmt, f_layout, out_sr)) {
            av_channel_layout_uninit(&f_layout);
            set_error("Failed to reinitialize SwrContext for frame format");
            state_.store(DeckState::Failed, std::memory_order_release);
            return false;
        }

        swr_in_sr = f_sr;
        swr_in_fmt = f_fmt;
        av_channel_layout_uninit(&swr_in_ch_layout);
        swr_in_ch_layout = f_layout;
        return true;
    };

    if (!reset_swr_from_codec()) {
        set_error("Failed to initialize SwrContext");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    pkt = av_packet_alloc();
    frame = av_frame_alloc();
    if (!pkt || !frame) {
        set_error("Failed to allocate AVPacket/AVFrame");
        state_.store(DeckState::Failed, std::memory_order_release);
        cleanup();
        return;
    }

    double discard_before_sec = -1.0;
    auto perform_seek = [&](double target_sec) -> bool {
        const double clamped_sec = std::max(0.0, target_sec);
        if (stream->is_seekable()) {
            const double abs_target_sec = clamped_sec + stream_start_sec;
            const int64_t target_us = static_cast<int64_t>(std::llround(abs_target_sec * static_cast<double>(AV_TIME_BASE)));
            int sret = avformat_seek_file(fmt_ctx, -1, INT64_MIN, target_us, target_us, AVSEEK_FLAG_BACKWARD);
            if (sret < 0) {
                av_seek_frame(fmt_ctx, -1, target_us, AVSEEK_FLAG_BACKWARD);
            }
        }
        avcodec_flush_buffers(codec_ctx);
        if (!reset_swr_from_codec()) {
            set_error("Failed to reinitialize SwrContext");
            state_.store(DeckState::Failed, std::memory_order_release);
            return false;
        }
        flush_ring_and_reset_rt(clamped_sec * static_cast<double>(out_sr));
        discard_before_sec = clamped_sec;
        return true;
    };

    if (spec.start_position_sec > 0.001f) {
        if (!perform_seek(static_cast<double>(spec.start_position_sec))) {
            cleanup();
            return;
        }
    }

    std::vector<float> convert_buf(8192 * 2, 0.0f);
    bool demux_eof = false;
    bool has_pending_pkt = false;
    bool fatal_error = false;
    bool marked_ready = false;
    double running_pts_sec = (discard_before_sec >= 0.0) ? 0.0 : 0.0;
    bool have_running_pts = false;

    auto push_pcm_to_ring = [&](const float* data, int32_t frames) -> bool {
        int32_t written = 0;
        while (written < frames) {
            if (stop_requested_.load(std::memory_order_acquire)) {
                return false;
            }
            if (seek_pending_.load(std::memory_order_acquire)) {
                return false;
            }
            if (target_sample_rate_.load(std::memory_order_acquire) != out_sr) {
                return false;
            }
            const size_t n = ring_.write_frames(
                data + static_cast<size_t>(written) * 2,
                static_cast<size_t>(frames - written)
            );
            written += static_cast<int32_t>(n);

            if (!marked_ready &&
                !rebuffer_on_seek_.load(std::memory_order_acquire) &&
                !seek_pending_.load(std::memory_order_acquire) &&
                static_cast<int32_t>(ring_.available_read()) >= prebuffer_frames) {
                std::lock_guard<std::mutex> lock(wake_mutex_);
                if (!rebuffer_on_seek_.load(std::memory_order_acquire) &&
                    !seek_pending_.load(std::memory_order_acquire)) {
                    marked_ready = true;
                    state_.store(DeckState::Ready, std::memory_order_release);
                }
            }

            if (written < frames) {
                std::unique_lock<std::mutex> lock(wake_mutex_);
                if (!consuming_.load(std::memory_order_acquire)) {
                    wake_cv_.wait(lock, [&]() {
                        return stop_requested_.load(std::memory_order_acquire) ||
                               seek_pending_.load(std::memory_order_acquire) ||
                               target_sample_rate_.load(std::memory_order_acquire) != out_sr ||
                               consuming_.load(std::memory_order_acquire) ||
                               ring_.available_write() >= 4096;
                    });
                } else {
                    wake_cv_.wait_for(lock, std::chrono::milliseconds(100), [&]() {
                        return stop_requested_.load(std::memory_order_acquire) ||
                               seek_pending_.load(std::memory_order_acquire) ||
                               target_sample_rate_.load(std::memory_order_acquire) != out_sr ||
                               ring_.available_write() >= 4096;
                    });
                }
            }
        }
        return true;
    };

    /* 3. Main decode loop */
    while (!stop_requested_.load(std::memory_order_acquire)) {
        /* Handle dynamic output sample rate change */
        const int32_t desired_sr = target_sample_rate_.load(std::memory_order_acquire);
        if (desired_sr != out_sr && desired_sr >= 8000 && desired_sr <= 192000) {
            const double cur_sec = played_source_frames() / static_cast<double>(out_sr);
            out_sr = desired_sr;
            active_sample_rate_.store(out_sr, std::memory_order_release);
            av_packet_unref(pkt);
            has_pending_pkt = false;
            if (!perform_seek(cur_sec)) {
                break;
            }
            demux_eof = false;
            have_running_pts = false;
            continue;
        }

        /* Handle pending seek */
        if (seek_pending_.load(std::memory_order_acquire)) {
            float target = 0.0f;
            bool do_seek = false;
            {
                std::lock_guard<std::mutex> lock(wake_mutex_);
                if (seek_pending_.exchange(false, std::memory_order_acq_rel)) {
                    do_seek = true;
                    target = seek_target_sec_.load(std::memory_order_acquire);
                    if (rebuffer_on_seek_.exchange(false, std::memory_order_acq_rel)) {
                        marked_ready = false;
                    }
                }
            }
            if (do_seek) {
                av_packet_unref(pkt);
                has_pending_pkt = false;
                if (!perform_seek(static_cast<double>(target))) {
                    break;
                }
                demux_eof = false;
                have_running_pts = false;
                continue;
            }
        }

        /* If we already hit EOF and decoder drained, wait for seek, rate change, or stop */
        if (demux_eof && eof_reached_.load(std::memory_order_acquire)) {
            std::unique_lock<std::mutex> lock(wake_mutex_);
            wake_cv_.wait(lock, [&]() {
                return stop_requested_.load(std::memory_order_acquire) ||
                       seek_pending_.load(std::memory_order_acquire) ||
                       target_sample_rate_.load(std::memory_order_acquire) != out_sr;
            });
            continue;
        }

        /* Read next audio packet (unless a previous packet returned EAGAIN) */
        if (!demux_eof && !has_pending_pkt) {
            ret = av_read_frame(fmt_ctx, pkt);
            if (ret < 0) {
                if (ret == AVERROR_EOF) {
                    demux_eof = true;
                    avcodec_send_packet(codec_ctx, nullptr); /* flush decoder */
                } else if (stop_requested_.load(std::memory_order_acquire)) {
                    break;
                } else {
                    /* Treat unexpected read error after EOF or fatal IO */
                    if (!marked_ready) {
                        set_error("av_read_frame failed: " + ff_err_str(ret));
                        state_.store(DeckState::Failed, std::memory_order_release);
                        break;
                    }
                    demux_eof = true;
                    avcodec_send_packet(codec_ctx, nullptr);
                }
            } else {
                if (pkt->stream_index != stream_idx) {
                    av_packet_unref(pkt);
                    continue;
                }
                has_pending_pkt = true;
            }
        }

        if (!demux_eof && has_pending_pkt) {
            ret = avcodec_send_packet(codec_ctx, pkt);
            if (ret == AVERROR(EAGAIN)) {
                /* Decoder input queue is full; drain output frames and retry this packet. */
            } else {
                av_packet_unref(pkt);
                has_pending_pkt = false;
                if (ret < 0) {
                    continue;
                }
            }
        }

        /* Drain all decoded frames from codec_ctx */
        while (!stop_requested_.load(std::memory_order_acquire) &&
               !seek_pending_.load(std::memory_order_acquire)) {
            ret = avcodec_receive_frame(codec_ctx, frame);
            if (ret == AVERROR(EAGAIN)) {
                break;
            }
            if (ret == AVERROR_EOF) {
                /* Flush remaining resampler delay */
                const int64_t delay = swr_ctx ? swr_get_delay(swr_ctx, out_sr) : 0;
                if (delay > 0) {
                    const int max_out = static_cast<int>(delay) + 64;
                    if (static_cast<size_t>(max_out) * 2 > convert_buf.size()) {
                        convert_buf.resize(static_cast<size_t>(max_out) * 2);
                    }
                    auto* out_ptr = reinterpret_cast<uint8_t*>(convert_buf.data());
                    const int flushed = swr_convert(swr_ctx, &out_ptr, max_out, nullptr, 0);
                    if (flushed > 0) {
                        push_pcm_to_ring(convert_buf.data(), flushed);
                    }
                }
                if (!marked_ready &&
                    !rebuffer_on_seek_.load(std::memory_order_acquire) &&
                    !seek_pending_.load(std::memory_order_acquire)) {
                    std::lock_guard<std::mutex> lock(wake_mutex_);
                    if (!rebuffer_on_seek_.load(std::memory_order_acquire) &&
                        !seek_pending_.load(std::memory_order_acquire)) {
                        marked_ready = true;
                        state_.store(DeckState::Ready, std::memory_order_release);
                    }
                }
                eof_reached_.store(true, std::memory_order_release);
                break;
            }
            if (ret < 0) {
                break;
            }

            /* Compute frame timestamp in seconds */
            const int in_sr = (frame->sample_rate > 0)
                                  ? frame->sample_rate
                                  : (codec_ctx->sample_rate > 0 ? codec_ctx->sample_rate : out_sr);
            const double frame_dur_sec = static_cast<double>(frame->nb_samples) / static_cast<double>(in_sr);
            double frame_pts_sec = running_pts_sec;
            if (frame->best_effort_timestamp != AV_NOPTS_VALUE) {
                frame_pts_sec = static_cast<double>(frame->best_effort_timestamp) * av_q2d(audio_stream->time_base) - stream_start_sec;
                running_pts_sec = frame_pts_sec + frame_dur_sec;
                have_running_pts = true;
            } else {
                if (!have_running_pts) {
                    frame_pts_sec = 0.0;
                    have_running_pts = true;
                }
                running_pts_sec = frame_pts_sec + frame_dur_sec;
            }

            if (!ensure_swr_for_frame(frame)) {
                av_frame_unref(frame);
                fatal_error = true;
                break;
            }

            /* Resample to stereo interleaved Float32 at out_sr */
            const int64_t dst_nb_samples = av_rescale_rnd(
                swr_get_delay(swr_ctx, in_sr) + frame->nb_samples,
                out_sr,
                in_sr,
                AV_ROUND_UP
            );
            if (dst_nb_samples <= 0) {
                av_frame_unref(frame);
                continue;
            }
            if (static_cast<size_t>(dst_nb_samples) * 2 > convert_buf.size()) {
                convert_buf.resize(static_cast<size_t>(dst_nb_samples) * 2);
            }

            auto* out_ptr = reinterpret_cast<uint8_t*>(convert_buf.data());
            const int converted = swr_convert(
                swr_ctx,
                &out_ptr,
                static_cast<int>(dst_nb_samples),
                const_cast<const uint8_t**>(frame->extended_data),
                frame->nb_samples
            );
            av_frame_unref(frame);

            if (converted <= 0) {
                continue;
            }

            /* Sample-accurate start/seek discard: zero frame-0 audio leak! */
            int32_t start_offset = 0;
            if (discard_before_sec >= 0.0) {
                const double converted_dur_sec = static_cast<double>(converted) / static_cast<double>(out_sr);
                if (frame_pts_sec + converted_dur_sec <= discard_before_sec) {
                    continue;
                }
                if (frame_pts_sec < discard_before_sec) {
                    const double skip_sec = discard_before_sec - frame_pts_sec;
                    start_offset = static_cast<int32_t>(std::llround(skip_sec * static_cast<double>(out_sr)));
                    start_offset = std::clamp(start_offset, 0, converted);
                }
                discard_before_sec = -1.0;
            }

            const int32_t valid_frames = converted - start_offset;
            if (valid_frames > 0) {
                if (!push_pcm_to_ring(convert_buf.data() + static_cast<size_t>(start_offset) * 2, valid_frames)) {
                    break;
                }
            }
        }
        if (fatal_error) {
            break;
        }
    }

    cleanup();
}

}  // namespace yw
