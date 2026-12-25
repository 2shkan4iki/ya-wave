#import "YWNativeAudioEngine.h"

#import <AVFoundation/AVFoundation.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <vector>

#include "yawave_audio.h"

#pragma mark - Value Objects

@implementation YWNativeSnapshot

- (instancetype)initWithStatusRaw:(int32_t)statusRaw
                        buffering:(BOOL)buffering
                 hasAudibleOutput:(BOOL)hasAudibleOutput
                   outgoingActive:(BOOL)outgoingActive
                     preloadReady:(BOOL)preloadReady
                    preloadFailed:(BOOL)preloadFailed
                      activeGenId:(int64_t)activeGenId
                       positionMs:(int64_t)positionMs
                       durationMs:(int64_t)durationMs
                       bufferedMs:(int64_t)bufferedMs
                     playbackRate:(float)playbackRate
                       audioCodec:(NSString *)audioCodec
                     errorMessage:(nullable NSString *)errorMessage
                     preloadCodec:(NSString *)preloadCodec
                preloadDurationMs:(int64_t)preloadDurationMs
                     preloadError:(nullable NSString *)preloadError {
    self = [super init];
    if (self) {
        _statusRaw = statusRaw;
        _buffering = buffering;
        _hasAudibleOutput = hasAudibleOutput;
        _outgoingActive = outgoingActive;
        _preloadReady = preloadReady;
        _preloadFailed = preloadFailed;
        _activeGenId = activeGenId;
        _positionMs = positionMs;
        _durationMs = durationMs;
        _bufferedMs = bufferedMs;
        _playbackRate = playbackRate;
        _audioCodec = [audioCodec copy] ?: @"";
        _errorMessage = [errorMessage copy];
        _preloadCodec = [preloadCodec copy] ?: @"";
        _preloadDurationMs = preloadDurationMs;
        _preloadError = [preloadError copy];
    }
    return self;
}

@end

@implementation YWNativeBassSample

- (instancetype)initWithRmsLow:(float)rmsLow
                        rmsMid:(float)rmsMid
                         dtSec:(float)dtSec {
    self = [super init];
    if (self) {
        _rmsLow = rmsLow;
        _rmsMid = rmsMid;
        _dtSec = dtSec;
    }
    return self;
}

@end

#pragma mark - NSURLSession Range HTTP Bridge

namespace {

int64_t parseContentRangeTotalLength(NSString *headerValue) {
    if (headerValue.length == 0) {
        return -1;
    }
    NSRange slashRange = [headerValue rangeOfString:@"/" options:NSBackwardsSearch];
    if (slashRange.location == NSNotFound) {
        return -1;
    }
    NSString *totalPart = [[headerValue substringFromIndex:slashRange.location + 1]
        stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    if (totalPart.length == 0 || [totalPart isEqualToString:@"*"]) {
        return -1;
    }
    const char *cstr = totalPart.UTF8String;
    if (!cstr || cstr[0] == '\0') {
        return -1;
    }
    char *endPtr = nullptr;
    long long parsed = std::strtoll(cstr, &endPtr, 10);
    if (endPtr == cstr || parsed < 0) {
        return -1;
    }
    return static_cast<int64_t>(parsed);
}

struct YWHttpRequestState {
    std::mutex mutex;
    bool finished = false;
    bool cancelled = false;
    yw_http_response_t response{};
    uint8_t *dstBuf = nullptr;
    int64_t maxLen = 0;
    dispatch_semaphore_t sem = nullptr;
    __strong NSURLSessionDataTask *task = nil;
};

class YWHttpBridgeContext {
public:
    YWHttpBridgeContext() {
        @autoreleasepool {
            NSURLSessionConfiguration *config = [NSURLSessionConfiguration ephemeralSessionConfiguration];
            config.HTTPMaximumConnectionsPerHost = 4;
            config.waitsForConnectivity = NO;
            config.timeoutIntervalForRequest = 15.0;
            config.timeoutIntervalForResource = 60.0;
            config.URLCache = nil;
            config.requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData;
            session_ = [NSURLSession sessionWithConfiguration:config];
        }
    }

    ~YWHttpBridgeContext() {
        cancelAll();
        if (session_) {
            [session_ invalidateAndCancel];
            session_ = nil;
        }
    }

    yw_http_response_t readRange(
        uint64_t cancelTokenId,
        const char *urlStr,
        const char *userAgentStr,
        int64_t offset,
        int64_t length,
        uint8_t *dstBuf
    ) {
        yw_http_response_t resp{};
        resp.http_status = 0;
        resp.total_length = -1;
        resp.bytes_read = 0;
        resp.accept_ranges = false;
        resp.error_code = YW_HTTP_TRANSIENT_IO;

        if (!urlStr || urlStr[0] == '\0' || !dstBuf || offset < 0 || length <= 0) {
            resp.error_code = YW_HTTP_FATAL_HTTP;
            return resp;
        }

        @autoreleasepool {
            NSString *urlNSString = [NSString stringWithUTF8String:urlStr];
            NSURL *url = urlNSString ? [NSURL URLWithString:urlNSString] : nil;
            if (!url) {
                resp.error_code = YW_HTTP_FATAL_HTTP;
                return resp;
            }

            NSMutableURLRequest *request =
                [NSMutableURLRequest requestWithURL:url
                                        cachePolicy:NSURLRequestReloadIgnoringLocalCacheData
                                    timeoutInterval:15.0];
            request.HTTPMethod = @"GET";

            const int64_t rangeEnd = offset + length - 1;
            NSString *rangeHeader =
                [NSString stringWithFormat:@"bytes=%lld-%lld", (long long)offset, (long long)rangeEnd];
            [request setValue:rangeHeader forHTTPHeaderField:@"Range"];

            if (userAgentStr && userAgentStr[0] != '\0') {
                NSString *ua = [NSString stringWithUTF8String:userAgentStr];
                if (ua.length > 0) {
                    [request setValue:ua forHTTPHeaderField:@"User-Agent"];
                }
            }

            auto state = std::make_shared<YWHttpRequestState>();
            state->response = resp;
            state->dstBuf = dstBuf;
            state->maxLen = length;
            state->sem = dispatch_semaphore_create(0);

            NSURLSession *activeSession = nil;
            {
                std::lock_guard<std::mutex> lock(tasksMutex_);
                if (shuttingDown_) {
                    resp.error_code = YW_HTTP_CANCELLED;
                    return resp;
                }
                activeSession = session_;
                if (cancelTokenId != 0) {
                    activeRequests_[cancelTokenId] = state;
                }
            }

            if (!activeSession) {
                if (cancelTokenId != 0) {
                    std::lock_guard<std::mutex> lock(tasksMutex_);
                    activeRequests_.erase(cancelTokenId);
                }
                resp.error_code = YW_HTTP_CANCELLED;
                return resp;
            }

            NSURLSessionDataTask *task = [activeSession
                dataTaskWithRequest:request
                  completionHandler:^(NSData * _Nullable data,
                                      NSURLResponse * _Nullable response,
                                      NSError * _Nullable error) {
                      std::lock_guard<std::mutex> lock(state->mutex);
                      if (state->finished || state->cancelled || state->dstBuf == nullptr) {
                          return;
                      }

                      yw_http_response_t r{};
                      r.http_status = 0;
                      r.total_length = -1;
                      r.bytes_read = 0;
                      r.accept_ranges = false;
                      r.error_code = YW_HTTP_TRANSIENT_IO;

                      if (error != nil) {
                          if ([error.domain isEqualToString:NSURLErrorDomain] &&
                              error.code == NSURLErrorCancelled) {
                              r.error_code = YW_HTTP_CANCELLED;
                          } else {
                              r.error_code = YW_HTTP_TRANSIENT_IO;
                          }
                      } else if ([response isKindOfClass:[NSHTTPURLResponse class]]) {
                          NSHTTPURLResponse *httpResp = (NSHTTPURLResponse *)response;
                          r.http_status = static_cast<int32_t>(httpResp.statusCode);

                          NSString *contentRange = [httpResp valueForHTTPHeaderField:@"Content-Range"];
                          int64_t totalLen = parseContentRangeTotalLength(contentRange);

                          NSString *acceptRangesHdr = [httpResp valueForHTTPHeaderField:@"Accept-Ranges"];
                          bool headerAcceptsBytes =
                              acceptRangesHdr != nil &&
                              [acceptRangesHdr rangeOfString:@"bytes"
                                                     options:NSCaseInsensitiveSearch].location != NSNotFound;

                          if (r.http_status == 206) {
                              r.accept_ranges = true;
                              r.total_length = totalLen;
                              r.error_code = YW_HTTP_OK;
                              if (data.length > 0) {
                                  const int64_t toCopy = std::min<int64_t>(
                                      static_cast<int64_t>(data.length),
                                      state->maxLen
                                  );
                                  std::memcpy(state->dstBuf, data.bytes, static_cast<size_t>(toCopy));
                                  r.bytes_read = toCopy;
                              }
                          } else if (r.http_status == 200) {
                              r.accept_ranges = headerAcceptsBytes;
                              if (totalLen >= 0) {
                                  r.total_length = totalLen;
                              } else if (httpResp.expectedContentLength >= 0) {
                                  r.total_length = static_cast<int64_t>(httpResp.expectedContentLength);
                              }
                              r.error_code = YW_HTTP_OK;
                              if (data.length > 0) {
                                  const int64_t toCopy = std::min<int64_t>(
                                      static_cast<int64_t>(data.length),
                                      state->maxLen
                                  );
                                  std::memcpy(state->dstBuf, data.bytes, static_cast<size_t>(toCopy));
                                  r.bytes_read = toCopy;
                              }
                          } else if (r.http_status == 416) {
                              r.accept_ranges = true;
                              r.total_length = totalLen;
                              r.bytes_read = 0;
                              r.error_code = YW_HTTP_OK;
                          } else if (r.http_status == 408 || r.http_status == 429 ||
                                     (r.http_status >= 500 && r.http_status <= 599)) {
                              r.error_code = YW_HTTP_TRANSIENT_IO;
                          } else if (r.http_status >= 400 && r.http_status <= 499) {
                              r.error_code = YW_HTTP_FATAL_HTTP;
                          } else {
                              r.error_code = YW_HTTP_TRANSIENT_IO;
                          }
                      } else {
                          r.error_code = YW_HTTP_TRANSIENT_IO;
                      }

                      state->response = r;
                      state->finished = true;
                      dispatch_semaphore_signal(state->sem);
                  }];

            bool cancelledBeforeResume = false;
            {
                std::lock_guard<std::mutex> lock(state->mutex);
                if (state->cancelled) {
                    cancelledBeforeResume = true;
                } else {
                    state->task = task;
                }
            }

            if (cancelledBeforeResume) {
                [task cancel];
            } else {
                [task resume];
                dispatch_semaphore_wait(state->sem, DISPATCH_TIME_FOREVER);
            }

            if (cancelTokenId != 0) {
                std::lock_guard<std::mutex> lock(tasksMutex_);
                auto it = activeRequests_.find(cancelTokenId);
                if (it != activeRequests_.end() && it->second == state) {
                    activeRequests_.erase(it);
                }
            }

            {
                std::lock_guard<std::mutex> lock(state->mutex);
                state->dstBuf = nullptr;
                state->task = nil;
                if (state->cancelled) {
                    resp.http_status = 0;
                    resp.total_length = -1;
                    resp.bytes_read = 0;
                    resp.accept_ranges = false;
                    resp.error_code = YW_HTTP_CANCELLED;
                } else {
                    resp = state->response;
                }
            }
        }

        return resp;
    }

    void cancelRequest(uint64_t cancelTokenId) {
        if (cancelTokenId == 0) {
            return;
        }
        std::shared_ptr<YWHttpRequestState> state;
        {
            std::lock_guard<std::mutex> lock(tasksMutex_);
            auto it = activeRequests_.find(cancelTokenId);
            if (it != activeRequests_.end()) {
                state = it->second;
                activeRequests_.erase(it);
            }
        }
        if (state) {
            cancelState(state);
        }
    }

    void cancelAll() {
        std::vector<std::shared_ptr<YWHttpRequestState>> pending;
        {
            std::lock_guard<std::mutex> lock(tasksMutex_);
            shuttingDown_ = true;
            pending.reserve(activeRequests_.size());
            for (auto &kv : activeRequests_) {
                pending.push_back(kv.second);
            }
            activeRequests_.clear();
        }
        for (auto &state : pending) {
            cancelState(state);
        }
    }

    void resetForReuse() {
        std::lock_guard<std::mutex> lock(tasksMutex_);
        shuttingDown_ = false;
    }

private:
    static void cancelState(const std::shared_ptr<YWHttpRequestState> &state) {
        NSURLSessionDataTask *taskToCancel = nil;
        dispatch_semaphore_t semToSignal = nullptr;
        {
            std::lock_guard<std::mutex> lock(state->mutex);
            if (!state->cancelled) {
                state->cancelled = true;
                state->dstBuf = nullptr;
                taskToCancel = state->task;
                state->task = nil;
                if (!state->finished) {
                    semToSignal = state->sem;
                }
            }
        }
        if (taskToCancel) {
            [taskToCancel cancel];
        }
        if (semToSignal) {
            dispatch_semaphore_signal(semToSignal);
        }
    }

    __strong NSURLSession *session_ = nil;
    std::mutex tasksMutex_;
    bool shuttingDown_ = false;
    std::unordered_map<uint64_t, std::shared_ptr<YWHttpRequestState>> activeRequests_;
};

yw_http_response_t ywIosHttpReadRange(
    void *userData,
    uint64_t cancelTokenId,
    const char *url,
    const char *userAgent,
    int64_t offset,
    int64_t length,
    uint8_t *dstBuf
) {
    auto *ctx = static_cast<YWHttpBridgeContext *>(userData);
    if (!ctx) {
        yw_http_response_t resp{};
        resp.total_length = -1;
        resp.error_code = YW_HTTP_CANCELLED;
        return resp;
    }
    return ctx->readRange(cancelTokenId, url, userAgent, offset, length, dstBuf);
}

void ywIosHttpCancelRequest(void *userData, uint64_t cancelTokenId) {
    auto *ctx = static_cast<YWHttpBridgeContext *>(userData);
    if (!ctx) {
        return;
    }
    ctx->cancelRequest(cancelTokenId);
}

double querySessionSampleRate() {
    double sr = [AVAudioSession sharedInstance].sampleRate;
    if (!std::isfinite(sr) || sr <= 0.0) {
        return 48000.0;
    }
    return sr;
}

double querySessionOutputLatencyMs() {
    double latMs = [AVAudioSession sharedInstance].outputLatency * 1000.0;
    if (!std::isfinite(latMs) || latMs < 0.0) {
        return 0.0;
    }
    return std::min(latMs, 2000.0);
}

NSString *nsStringFromFixedCString(const char *buf, size_t maxLen) {
    if (!buf || maxLen == 0) {
        return @"";
    }
    size_t len = strnlen(buf, maxLen);
    if (len == 0) {
        return @"";
    }
    NSString *str = [[NSString alloc] initWithBytes:buf length:len encoding:NSUTF8StringEncoding];
    return str ?: @"";
}

} // namespace

#pragma mark - YWNativeAudioEngine

@implementation YWNativeAudioEngine {
    std::mutex _lifecycleMutex;
    std::unique_ptr<YWHttpBridgeContext> _httpContext;
    yw_engine_t *_engine;
    AVAudioEngine *_audioEngine;
    AVAudioSourceNode *_sourceNode;
    double _configuredSampleRate;
    BOOL _desiredRunning;
}

- (instancetype)init {
    self = [super init];
    if (self) {
        _httpContext = std::make_unique<YWHttpBridgeContext>();
        _engine = nullptr;
        _audioEngine = nil;
        _sourceNode = nil;
        _configuredSampleRate = 0.0;
        _desiredRunning = NO;
        std::lock_guard<std::mutex> lock(_lifecycleMutex);
        [self ensureNativeEngineLocked];
    }
    return self;
}

- (void)dealloc {
    [self releaseEngine];
    _httpContext.reset();
}

- (yw_engine_t *)ensureNativeEngineLocked {
    if (_engine == nullptr) {
        if (!_httpContext) {
            _httpContext = std::make_unique<YWHttpBridgeContext>();
        } else {
            _httpContext->resetForReuse();
        }
        yw_http_callbacks_t callbacks{};
        callbacks.user_data = _httpContext.get();
        callbacks.read_range = ywIosHttpReadRange;
        callbacks.cancel_request = ywIosHttpCancelRequest;
        _engine = yw_engine_create(&callbacks);

        const double sr = querySessionSampleRate();
        const double latMs = querySessionOutputLatencyMs();
        yw_engine_set_output_format(_engine, static_cast<int32_t>(std::llround(sr)), 2);
        yw_engine_set_output_latency_ms(_engine, static_cast<float>(latMs));
    }
    return _engine;
}

- (void)stopAndDetachAudioEngineLocked {
    if (_audioEngine) {
        if (_audioEngine.isRunning) {
            [_audioEngine stop];
        }
        if (_sourceNode) {
            [_audioEngine detachNode:_sourceNode];
            _sourceNode = nil;
        }
        [_audioEngine reset];
        _audioEngine = nil;
    } else {
        _sourceNode = nil;
    }
    _configuredSampleRate = 0.0;
}

- (void)buildAudioGraphLockedWithSampleRate:(double)sampleRate {
    [self stopAndDetachAudioEngineLocked];
    if (!_engine) {
        return;
    }

    yw_engine_t * const rawEngine = _engine;
    AVAudioFormat *format = [[AVAudioFormat alloc] initStandardFormatWithSampleRate:sampleRate
                                                                           channels:2];
    if (!format) {
        return;
    }

    // Real-time render block: captures rawEngine pointer ONLY.
    // Strictly lock-free, allocation-free, Obj-C-free.
    AVAudioSourceNode *sourceNode = [[AVAudioSourceNode alloc]
        initWithFormat:format
           renderBlock:^OSStatus(BOOL * _Nonnull isSilence,
                                 const AudioTimeStamp * _Nonnull timestamp,
                                 AVAudioFrameCount frameCount,
                                 AudioBufferList * _Nonnull outputData) {
               (void)timestamp;
               const int32_t frames = static_cast<int32_t>(frameCount);
               if (!rawEngine || frames <= 0 || !outputData || outputData->mNumberBuffers == 0) {
                   if (isSilence) {
                       *isSilence = YES;
                   }
                   return noErr;
               }

               if (outputData->mNumberBuffers >= 2) {
                   float *left = static_cast<float *>(outputData->mBuffers[0].mData);
                   float *right = static_cast<float *>(outputData->mBuffers[1].mData);
                   if (!left || !right) {
                       if (isSilence) {
                           *isSilence = YES;
                       }
                       return noErr;
                   }
                   const int32_t rendered = yw_engine_render_planar_f32(rawEngine, left, right, frames);
                   if (rendered < frames) {
                       const size_t tailBytes = static_cast<size_t>(frames - rendered) * sizeof(float);
                       std::memset(left + rendered, 0, tailBytes);
                       std::memset(right + rendered, 0, tailBytes);
                   }
                   for (UInt32 b = 2; b < outputData->mNumberBuffers; ++b) {
                       if (outputData->mBuffers[b].mData && outputData->mBuffers[b].mDataByteSize > 0) {
                           std::memset(outputData->mBuffers[b].mData, 0, outputData->mBuffers[b].mDataByteSize);
                       }
                   }
                   if (isSilence) {
                       *isSilence = (rendered == 0);
                   }
                   return noErr;
               }

               AudioBuffer &buf = outputData->mBuffers[0];
               float *out = static_cast<float *>(buf.mData);
               if (!out) {
                   if (isSilence) {
                       *isSilence = YES;
                   }
                   return noErr;
               }

               if (buf.mNumberChannels == 2) {
                   const int32_t rendered = yw_engine_render_interleaved_f32(rawEngine, out, frames);
                   if (rendered < frames) {
                       const size_t tailBytes = static_cast<size_t>(frames - rendered) * 2u * sizeof(float);
                       std::memset(out + (rendered * 2), 0, tailBytes);
                   }
                   if (isSilence) {
                       *isSilence = (rendered == 0);
                   }
                   return noErr;
               }

               if (buf.mNumberChannels == 1) {
                   constexpr int32_t kChunk = 512;
                   float tmpL[kChunk];
                   float tmpR[kChunk];
                   int32_t totalRendered = 0;
                   int32_t offset = 0;
                   while (offset < frames) {
                       const int32_t chunk = std::min<int32_t>(kChunk, frames - offset);
                       const int32_t r = yw_engine_render_planar_f32(rawEngine, tmpL, tmpR, chunk);
                       for (int32_t i = 0; i < r; ++i) {
                           out[offset + i] = 0.5f * (tmpL[i] + tmpR[i]);
                       }
                       if (r < chunk) {
                           std::memset(out + offset + r, 0, static_cast<size_t>(chunk - r) * sizeof(float));
                       }
                       totalRendered += r;
                       offset += chunk;
                   }
                   if (isSilence) {
                       *isSilence = (totalRendered == 0);
                   }
                   return noErr;
               }

               if (buf.mDataByteSize > 0) {
                   std::memset(buf.mData, 0, buf.mDataByteSize);
               }
               if (isSilence) {
                   *isSilence = YES;
               }
               return noErr;
           }];

    AVAudioEngine *audioEngine = [[AVAudioEngine alloc] init];
    [audioEngine attachNode:sourceNode];
    [audioEngine connect:sourceNode to:audioEngine.mainMixerNode format:format];
    [audioEngine prepare];

    _audioEngine = audioEngine;
    _sourceNode = sourceNode;
    _configuredSampleRate = sampleRate;
}

- (void)startAudioGraphLocked {
    if (!_audioEngine) {
        return;
    }
    if (!_audioEngine.isRunning) {
        NSError *error = nil;
        if (![_audioEngine startAndReturnError:&error]) {
            NSLog(@"[YWNativeAudioEngine] AVAudioEngine start failed: %@", error.localizedDescription);
        }
    }
}

#pragma mark - Track Loading, Crossfade & Sync Dual-Deck

- (void)loadURL:(NSString *)url
      userAgent:(NSString *)userAgent
       autoPlay:(BOOL)autoPlay
     expectFlac:(BOOL)expectFlac
normalizationDb:(float)normalizationDb
startPositionSec:(float)startPositionSec
          genId:(int64_t)genId
retireFadeOutMs:(float)retireFadeOutMs {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_load(
        eng,
        url.UTF8String ?: "",
        userAgent.UTF8String ?: "",
        autoPlay ? true : false,
        expectFlac ? true : false,
        normalizationDb,
        startPositionSec,
        genId,
        retireFadeOutMs
    );
}

- (void)preloadNextURL:(NSString *)url
             userAgent:(NSString *)userAgent
            expectFlac:(BOOL)expectFlac
       normalizationDb:(float)normalizationDb
      startPositionSec:(float)startPositionSec {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_preload_next(
        eng,
        url.UTF8String ?: "",
        userAgent.UTF8String ?: "",
        expectFlac ? true : false,
        normalizationDb,
        startPositionSec
    );
}

- (void)clearPreload {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_clear_preload(_engine);
    }
}

- (void)prepareCrossfadeURL:(NSString *)url
                  userAgent:(NSString *)userAgent
                 expectFlac:(BOOL)expectFlac
            normalizationDb:(float)normalizationDb
           startPositionSec:(float)startPositionSec {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_prepare_crossfade(
        eng,
        url.UTF8String ?: "",
        userAgent.UTF8String ?: "",
        expectFlac ? true : false,
        normalizationDb,
        startPositionSec
    );
}

- (BOOL)commitCrossfadeIfReadyWithNewGenId:(int64_t)newGenId {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return NO;
    }
    return yw_engine_commit_crossfade_if_ready(_engine, newGenId) ? YES : NO;
}

- (void)finishCrossfade {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_finish_crossfade(_engine);
    }
}

- (void)prepareSyncDeckBURL:(NSString *)url
                  userAgent:(NSString *)userAgent
                 expectFlac:(BOOL)expectFlac
            normalizationDb:(float)normalizationDb
                   cueInSec:(float)cueInSec {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_prepare_sync_deck_b(
        eng,
        url.UTF8String ?: "",
        userAgent.UTF8String ?: "",
        expectFlac ? true : false,
        normalizationDb,
        cueInSec
    );
}

- (BOOL)startSyncDeckB {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return NO;
    }
    return yw_engine_start_sync_deck_b(_engine) ? YES : NO;
}

- (BOOL)completeSyncTransitionWithNewGenId:(int64_t)newGenId {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return NO;
    }
    return yw_engine_complete_sync_transition(_engine, newGenId) ? YES : NO;
}

- (void)cancelSyncTransitionKeepingIncoming:(BOOL)keepIncoming
                                      genId:(int64_t)genId {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_cancel_sync_transition(_engine, keepIncoming ? true : false, genId);
    }
}

#pragma mark - Transport & DSP

- (void)play {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_play(_engine);
    }
}

- (void)pause {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_pause(_engine);
    }
}

- (void)stop {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_stop(_engine);
    }
}

- (void)seekToSeconds:(float)positionSec {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (_engine) {
        yw_engine_seek_to(_engine, positionSec);
    }
}

- (void)setVolume:(float)volume {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_volume(eng, volume);
}

- (void)setMuted:(BOOL)muted {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_muted(eng, muted ? true : false);
}

- (void)setDuckGain:(float)duckGain {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_duck_gain(eng, duckGain);
}

- (void)setNormalizeEnabled:(BOOL)enabled {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_normalize_enabled(eng, enabled ? true : false);
}

- (void)setTrackNormalizationDb:(float)gainDb {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_track_normalization_db(eng, gainDb);
}

- (void)setPlaybackRate:(float)rate preservePitch:(BOOL)preservePitch {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_playback_rate(eng, rate, preservePitch ? true : false);
}

- (void)setEqualizerEnabled:(BOOL)enabled
                     preamp:(float)preamp
                    gainsDb:(NSArray<NSNumber *> *)gainsDb {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_eq_settings_t eq{};
    eq.enabled = enabled ? true : false;
    eq.preamp = preamp;
    const NSUInteger count = gainsDb.count;
    for (int i = 0; i < 10; ++i) {
        eq.gains_db[i] = (static_cast<NSUInteger>(i) < count) ? gainsDb[i].floatValue : 0.0f;
    }
    yw_engine_set_equalizer(eng, &eq);
}

- (void)setDeckDspFrameForRoleRaw:(int32_t)roleRaw
                          enabled:(BOOL)enabled
                           volume:(float)volume
                          lowGain:(float)lowGain
                          midGain:(float)midGain
                         highGain:(float)highGain
                       lowCrossHz:(float)lowCrossHz
                      highCrossHz:(float)highCrossHz
                  filterOrder24Db:(BOOL)filterOrder24Db
                    filterModeRaw:(int32_t)filterModeRaw
                   filterCutoffHz:(float)filterCutoffHz
                          filterQ:(float)filterQ
                     playbackRate:(float)playbackRate
                    preservePitch:(BOOL)preservePitch
                          echoWet:(float)echoWet
                     echoFeedback:(float)echoFeedback
                      echoDelayMs:(float)echoDelayMs
                   limiterModeRaw:(int32_t)limiterModeRaw
             limiterCeilingLinear:(float)limiterCeilingLinear {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_deck_role_t role = YW_DECK_ACTIVE;
    if (roleRaw == 1) {
        role = YW_DECK_OUTGOING;
    } else if (roleRaw == 2) {
        role = YW_DECK_PRELOAD;
    }

    if (!enabled) {
        yw_engine_set_deck_dsp_frame(eng, role, nullptr);
        return;
    }

    yw_deck_dsp_frame_t frame{};
    frame.enabled = true;
    frame.volume = volume;
    frame.low_gain = lowGain;
    frame.mid_gain = midGain;
    frame.high_gain = highGain;
    frame.low_cross_hz = lowCrossHz;
    frame.high_cross_hz = highCrossHz;
    frame.filter_order_24db = filterOrder24Db ? true : false;
    frame.filter_mode = static_cast<yw_filter_mode_t>(std::clamp<int32_t>(filterModeRaw, 0, 3));
    frame.filter_cutoff_hz = filterCutoffHz;
    frame.filter_q = filterQ;
    frame.playback_rate = playbackRate;
    frame.preserve_pitch = preservePitch ? true : false;
    frame.echo_wet = echoWet;
    frame.echo_feedback = echoFeedback;
    frame.echo_delay_ms = echoDelayMs;
    frame.limiter_mode = static_cast<yw_limiter_mode_t>(std::clamp<int32_t>(limiterModeRaw, 0, 2));
    frame.limiter_ceiling_linear = limiterCeilingLinear;

    yw_engine_set_deck_dsp_frame(eng, role, &frame);
}

- (void)setPairHeadroom:(float)headroomLinear {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_pair_headroom(eng, headroomLinear);
}

- (void)setBassTapEnabled:(BOOL)enabled {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    yw_engine_set_bass_tap_enabled(eng, enabled ? true : false);
}

#pragma mark - Telemetry & Polling

- (YWNativeSnapshot *)snapshot {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return [[YWNativeSnapshot alloc] initWithStatusRaw:YW_STATUS_IDLE
                                                 buffering:NO
                                          hasAudibleOutput:NO
                                            outgoingActive:NO
                                              preloadReady:NO
                                             preloadFailed:NO
                                               activeGenId:0
                                                positionMs:0
                                                durationMs:0
                                                bufferedMs:0
                                              playbackRate:1.0f
                                                audioCodec:@""
                                              errorMessage:nil
                                              preloadCodec:@""
                                         preloadDurationMs:0
                                              preloadError:nil];
    }

    yw_engine_snapshot_t snap{};
    yw_engine_get_snapshot(_engine, &snap);

    NSString *audioCodec = nsStringFromFixedCString(snap.audio_codec, sizeof(snap.audio_codec));
    NSString *errorMsg = nsStringFromFixedCString(snap.error_message, sizeof(snap.error_message));
    NSString *preloadCodec = nsStringFromFixedCString(snap.preload_codec, sizeof(snap.preload_codec));
    NSString *preloadErr = nsStringFromFixedCString(snap.preload_error, sizeof(snap.preload_error));

    return [[YWNativeSnapshot alloc]
        initWithStatusRaw:static_cast<int32_t>(snap.status)
                buffering:snap.buffering ? YES : NO
         hasAudibleOutput:snap.has_audible_output ? YES : NO
           outgoingActive:snap.outgoing_active ? YES : NO
             preloadReady:snap.preload_ready ? YES : NO
            preloadFailed:snap.preload_failed ? YES : NO
              activeGenId:snap.active_gen_id
               positionMs:snap.position_ms
               durationMs:snap.duration_ms
               bufferedMs:snap.buffered_ms
             playbackRate:snap.playback_rate
               audioCodec:audioCodec
             errorMessage:errorMsg.length > 0 ? errorMsg : nil
             preloadCodec:preloadCodec
        preloadDurationMs:snap.preload_duration_ms
             preloadError:preloadErr.length > 0 ? preloadErr : nil];
}

- (int64_t)exactPositionMs {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return 0;
    }
    return yw_engine_exact_position_ms(_engine);
}

- (NSArray<YWNativeBassSample *> *)drainBassSamplesWithMaxCount:(int32_t)maxCount {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine || maxCount <= 0) {
        return @[];
    }
    const int32_t clamped = std::min<int32_t>(maxCount, 1024);
    std::vector<yw_bass_sample_t> buf(static_cast<size_t>(clamped));
    const int32_t count = yw_engine_drain_bass_samples(_engine, buf.data(), clamped);
    if (count <= 0) {
        return @[];
    }
    NSMutableArray<YWNativeBassSample *> *result =
        [NSMutableArray arrayWithCapacity:static_cast<NSUInteger>(count)];
    for (int32_t i = 0; i < count; ++i) {
        [result addObject:[[YWNativeBassSample alloc] initWithRmsLow:buf[i].rms_low
                                                              rmsMid:buf[i].rms_mid
                                                               dtSec:buf[i].dt_sec]];
    }
    return result;
}

- (int64_t)estimatedOutputLatencyMs {
    return static_cast<int64_t>(std::llround(querySessionOutputLatencyMs()));
}

#pragma mark - Output Lifecycle, Route Changes & Media Services Reset

- (void)ensureOutputStarted {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    yw_engine_t *eng = [self ensureNativeEngineLocked];
    _desiredRunning = YES;

    const double sr = querySessionSampleRate();
    const double latMs = querySessionOutputLatencyMs();
    yw_engine_set_output_format(eng, static_cast<int32_t>(std::llround(sr)), 2);
    yw_engine_set_output_latency_ms(eng, static_cast<float>(latMs));

    if (_audioEngine == nil || _sourceNode == nil || std::fabs(_configuredSampleRate - sr) > 1.0) {
        [self buildAudioGraphLockedWithSampleRate:sr];
    }
    [self startAudioGraphLocked];
}

- (void)allowOutputIdleSleep {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    _desiredRunning = NO;
    if (_audioEngine && _audioEngine.isRunning) {
        [_audioEngine pause];
    }
}

- (void)handleRouteOrSampleRateChange {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return;
    }
    const double sr = querySessionSampleRate();
    const double latMs = querySessionOutputLatencyMs();
    yw_engine_set_output_format(_engine, static_cast<int32_t>(std::llround(sr)), 2);
    yw_engine_set_output_latency_ms(_engine, static_cast<float>(latMs));

    if (_audioEngine != nil && std::fabs(_configuredSampleRate - sr) > 1.0) {
        [self buildAudioGraphLockedWithSampleRate:sr];
        if (_desiredRunning) {
            [self startAudioGraphLocked];
        }
    }
}

- (void)rebuildAudioEngineAfterMediaServicesReset {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    if (!_engine) {
        return;
    }
    [self stopAndDetachAudioEngineLocked];
    const double sr = querySessionSampleRate();
    const double latMs = querySessionOutputLatencyMs();
    yw_engine_set_output_format(_engine, static_cast<int32_t>(std::llround(sr)), 2);
    yw_engine_set_output_latency_ms(_engine, static_cast<float>(latMs));

    if (_desiredRunning) {
        [self buildAudioGraphLockedWithSampleRate:sr];
        [self startAudioGraphLocked];
    }
}

- (void)releaseEngine {
    std::lock_guard<std::mutex> lock(_lifecycleMutex);
    _desiredRunning = NO;
    // Stop AVAudioEngine and detach AVAudioSourceNode BEFORE destroying yw_engine_t
    // so the real-time render callback can never dereference a freed engine pointer.
    [self stopAndDetachAudioEngineLocked];
    if (_httpContext) {
        _httpContext->cancelAll();
    }
    if (_engine) {
        yw_engine_destroy(_engine);
        _engine = nullptr;
    }
}

@end
