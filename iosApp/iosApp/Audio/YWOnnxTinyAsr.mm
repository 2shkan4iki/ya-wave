#import "YWOnnxTinyAsr.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>
#include <mutex>
#include <string>
#include <vector>

#if __has_include(<onnxruntime/onnxruntime_c_api.h>)
#include <onnxruntime/onnxruntime_c_api.h>
#define YW_HAS_ONNXRUNTIME 1
#elif __has_include("onnxruntime_c_api.h")
#include "onnxruntime_c_api.h"
#define YW_HAS_ONNXRUNTIME 1
#else
#define YW_HAS_ONNXRUNTIME 0
#endif

@implementation YWOnnxEncodedChunk
- (instancetype)initWithFloatData:(NSData *)floatData numFrames:(int32_t)numFrames dim:(int32_t)dim {
    self = [super init];
    if (self) {
        _floatData = floatData;
        _numFrames = numFrames;
        _dim = dim;
    }
    return self;
}
@end

@implementation YWOnnxTinyAsr {
    std::mutex _mutex;
#if YW_HAS_ONNXRUNTIME
    const OrtApi* _api;
    OrtEnv* _env;
    OrtSession* _encoder;
    OrtSession* _decoder;
    OrtSession* _joiner;
    OrtMemoryInfo* _memInfo;
    std::string _loadedDir;
#endif
}

+ (BOOL)isRuntimeSupported {
#if YW_HAS_ONNXRUNTIME
    return YES;
#else
    return NO;
#endif
}

- (instancetype)init {
    self = [super init];
    if (self) {
#if YW_HAS_ONNXRUNTIME
        _api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
        _env = nullptr;
        _encoder = nullptr;
        _decoder = nullptr;
        _joiner = nullptr;
        _memInfo = nullptr;
#endif
    }
    return self;
}

- (void)dealloc {
    [self releaseSessions];
#if YW_HAS_ONNXRUNTIME
    if (_api) {
        if (_memInfo) _api->ReleaseMemoryInfo(_memInfo);
        if (_env) _api->ReleaseEnv(_env);
    }
#endif
}

- (void)releaseSessions {
    std::lock_guard<std::mutex> lock(_mutex);
#if YW_HAS_ONNXRUNTIME
    if (_api) {
        if (_encoder) { _api->ReleaseSession(_encoder); _encoder = nullptr; }
        if (_decoder) { _api->ReleaseSession(_decoder); _decoder = nullptr; }
        if (_joiner) { _api->ReleaseSession(_joiner); _joiner = nullptr; }
    }
    _loadedDir.clear();
#endif
}

#if YW_HAS_ONNXRUNTIME
static bool yw_ort_ok(const OrtApi* api, OrtStatus* status) {
    if (!status) return true;
    api->ReleaseStatus(status);
    return false;
}

- (BOOL)ensureLoadedLocked:(const std::string&)dir {
    @autoreleasepool {
        if (!_api) return NO;
        if (_loadedDir == dir && _encoder && _decoder && _joiner) return YES;

        if (_encoder) { _api->ReleaseSession(_encoder); _encoder = nullptr; }
        if (_decoder) { _api->ReleaseSession(_decoder); _decoder = nullptr; }
        if (_joiner) { _api->ReleaseSession(_joiner); _joiner = nullptr; }
        _loadedDir.clear();

        if (!_env) {
            if (!yw_ort_ok(_api, _api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "YaWaveTinyAsr", &_env)) || !_env) {
                return NO;
            }
        }
        if (!_memInfo) {
            if (!yw_ort_ok(_api, _api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &_memInfo)) || !_memInfo) {
                return NO;
            }
        }

        OrtSessionOptions* opts = nullptr;
        if (!yw_ort_ok(_api, _api->CreateSessionOptions(&opts)) || !opts) return NO;
        yw_ort_ok(_api, _api->SetIntraOpNumThreads(opts, 2));
        yw_ort_ok(_api, _api->SetInterOpNumThreads(opts, 1));
        yw_ort_ok(_api, _api->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL));
        yw_ort_ok(_api, _api->DisableCpuMemArena(opts));
        yw_ort_ok(_api, _api->DisableMemPattern(opts));

        std::string encPath = dir + "/encoder.int8.onnx";
        std::string decPath = dir + "/decoder.int8.onnx";
        std::string joinPath = dir + "/joiner.int8.onnx";

        bool ok = yw_ort_ok(_api, _api->CreateSession(_env, encPath.c_str(), opts, &_encoder)) && _encoder &&
                  yw_ort_ok(_api, _api->CreateSession(_env, decPath.c_str(), opts, &_decoder)) && _decoder &&
                  yw_ort_ok(_api, _api->CreateSession(_env, joinPath.c_str(), opts, &_joiner)) && _joiner;
        _api->ReleaseSessionOptions(opts);

        if (!ok) {
            if (_encoder) { _api->ReleaseSession(_encoder); _encoder = nullptr; }
            if (_decoder) { _api->ReleaseSession(_decoder); _decoder = nullptr; }
            if (_joiner) { _api->ReleaseSession(_joiner); _joiner = nullptr; }
            return NO;
        }

        _loadedDir = dir;
        return YES;
    }
}

static bool yw_get_float_tensor_data(const OrtApi* api, OrtValue* val, float** outPtr, size_t* outCount) {
    if (!api || !val || !outPtr || !outCount) return false;
    *outPtr = nullptr;
    *outCount = 0;

    OrtTensorTypeAndShapeInfo* info = nullptr;
    if (!yw_ort_ok(api, api->GetTensorTypeAndShape(val, &info)) || !info) {
        return false;
    }
    size_t count = 0;
    bool countOk = yw_ort_ok(api, api->GetTensorShapeElementCount(info, &count));
    api->ReleaseTensorTypeAndShapeInfo(info);
    if (!countOk) return false;

    float* ptr = nullptr;
    if (!yw_ort_ok(api, api->GetTensorMutableData(val, reinterpret_cast<void**>(&ptr)))) {
        return false;
    }
    if (count > 0 && !ptr) return false;

    *outPtr = ptr;
    *outCount = count;
    return true;
}
#endif

- (nullable YWOnnxEncodedChunk *)encodeChunkWithModelDir:(NSString *)modelDir
                                                features:(const float *)features
                                               numFrames:(int32_t)numFrames
                                                  langId:(int32_t)langId {
#if !YW_HAS_ONNXRUNTIME
    (void)modelDir; (void)features; (void)numFrames; (void)langId;
    return nil;
#else
    @autoreleasepool {
        if (!features || numFrames <= 0 || !modelDir.length) return nil;
        std::lock_guard<std::mutex> lock(_mutex);
        const char* utf8Dir = modelDir.UTF8String;
        if (!utf8Dir) return nil;
        std::string dirStr(utf8Dir);
        if (![self ensureLoadedLocked:dirStr]) return nil;

        constexpr int64_t kMelBins = 80;
        const size_t featBytes = static_cast<size_t>(numFrames) * static_cast<size_t>(kMelBins) * sizeof(float);
        int64_t featShape[3] = {1, numFrames, kMelBins};
        int64_t lenVal = numFrames;
        int64_t langVal = langId;
        int64_t oneShape[1] = {1};

        OrtValue* tFeat = nullptr;
        OrtValue* tLen = nullptr;
        OrtValue* tLang = nullptr;
        if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, const_cast<float*>(features), featBytes, featShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tFeat)) || !tFeat ||
            !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, &lenVal, sizeof(int64_t), oneShape, 1, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tLen)) || !tLen ||
            !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, &langVal, sizeof(int64_t), oneShape, 1, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tLang)) || !tLang) {
            if (tFeat) _api->ReleaseValue(tFeat);
            if (tLen) _api->ReleaseValue(tLen);
            if (tLang) _api->ReleaseValue(tLang);
            return nil;
        }

        const char* encInNames[3] = {"features", "features_lens", "language_id"};
        const OrtValue* encIns[3] = {tFeat, tLen, tLang};
        const char* encOutNames[2] = {"encoder_out", "encoder_out_lens"};
        OrtValue* encOuts[2] = {nullptr, nullptr};

        bool encOk = yw_ort_ok(_api, _api->Run(_encoder, nullptr, encInNames, encIns, 3, encOutNames, 2, encOuts));
        _api->ReleaseValue(tFeat);
        _api->ReleaseValue(tLen);
        _api->ReleaseValue(tLang);

        auto releaseEncOuts = [&]() {
            if (encOuts[0]) { _api->ReleaseValue(encOuts[0]); encOuts[0] = nullptr; }
            if (encOuts[1]) { _api->ReleaseValue(encOuts[1]); encOuts[1] = nullptr; }
        };

        if (!encOk || !encOuts[0] || !encOuts[1]) {
            releaseEncOuts();
            return nil;
        }

        OrtTensorTypeAndShapeInfo* outInfo = nullptr;
        if (!yw_ort_ok(_api, _api->GetTensorTypeAndShape(encOuts[0], &outInfo)) || !outInfo) {
            releaseEncOuts();
            return nil;
        }
        size_t dimCount = 0;
        size_t encElemCount = 0;
        int64_t outDims[3] = {0, 0, 0};
        bool shapeOk = yw_ort_ok(_api, _api->GetDimensionsCount(outInfo, &dimCount)) &&
                       dimCount == 3 &&
                       yw_ort_ok(_api, _api->GetDimensions(outInfo, outDims, 3)) &&
                       yw_ort_ok(_api, _api->GetTensorShapeElementCount(outInfo, &encElemCount));
        _api->ReleaseTensorTypeAndShapeInfo(outInfo);
        if (!shapeOk || outDims[1] <= 0 || outDims[2] <= 0) {
            releaseEncOuts();
            return nil;
        }

        OrtTensorTypeAndShapeInfo* lenInfo = nullptr;
        if (!yw_ort_ok(_api, _api->GetTensorTypeAndShape(encOuts[1], &lenInfo)) || !lenInfo) {
            releaseEncOuts();
            return nil;
        }
        size_t lenElemCount = 0;
        bool lenShapeOk = yw_ort_ok(_api, _api->GetTensorShapeElementCount(lenInfo, &lenElemCount));
        _api->ReleaseTensorTypeAndShapeInfo(lenInfo);
        if (!lenShapeOk || lenElemCount < 1) {
            releaseEncOuts();
            return nil;
        }

        float* encPtr = nullptr;
        int64_t* encLenPtr = nullptr;
        if (!yw_ort_ok(_api, _api->GetTensorMutableData(encOuts[0], reinterpret_cast<void**>(&encPtr))) || !encPtr ||
            !yw_ort_ok(_api, _api->GetTensorMutableData(encOuts[1], reinterpret_cast<void**>(&encLenPtr))) || !encLenPtr) {
            releaseEncOuts();
            return nil;
        }

        const int64_t maxFrames = outDims[1] > 0 ? outDims[1] : 0;
        const int32_t encDim = static_cast<int32_t>(outDims[2]);
        const int32_t encFrames = static_cast<int32_t>(std::clamp<int64_t>(encLenPtr[0], 0, maxFrames));
        const size_t neededElems = static_cast<size_t>(encFrames) * static_cast<size_t>(encDim);
        NSData *data = (encFrames > 0 && encDim > 0 && neededElems <= encElemCount)
            ? [NSData dataWithBytes:encPtr length:static_cast<NSUInteger>(neededElems) * sizeof(float)]
            : nil;
        releaseEncOuts();

        if (!data) return nil;
        return [[YWOnnxEncodedChunk alloc] initWithFloatData:data numFrames:encFrames dim:encDim];
    }
#endif
}

- (NSArray<NSNumber *> *)decodeContinuousWithModelDir:(NSString *)modelDir
                                       encoderOutFlat:(const float *)encoderOutFlat
                                          totalFrames:(int32_t)totalFrames
                                               encDim:(int32_t)encDim
                                            vocabMask:(const uint8_t *)vocabMask
                                            vocabSize:(int32_t)vocabSize
                                             blankIdx:(int32_t)blankIdx
                                               eouIdx:(int32_t)eouIdx
                                          contextSize:(int32_t)contextSize
                                     maxTokensPerStep:(int32_t)maxTokensPerStep
                                            blankBias:(float)blankBias {
#if !YW_HAS_ONNXRUNTIME
    (void)modelDir; (void)encoderOutFlat; (void)totalFrames; (void)encDim;
    (void)vocabMask; (void)vocabSize; (void)blankIdx; (void)eouIdx;
    (void)contextSize; (void)maxTokensPerStep; (void)blankBias;
    return @[];
#else
    @autoreleasepool {
        if (!encoderOutFlat || totalFrames <= 0 || encDim <= 0 || contextSize <= 0 || !modelDir.length) return @[];
        std::lock_guard<std::mutex> lock(_mutex);
        const char* utf8Dir = modelDir.UTF8String;
        if (!utf8Dir) return @[];
        std::string dirStr(utf8Dir);
        if (![self ensureLoadedLocked:dirStr]) return @[];

        const size_t encDimSz = static_cast<size_t>(encDim);
        std::vector<int64_t> hist(static_cast<size_t>(contextSize), static_cast<int64_t>(blankIdx));
        std::vector<float> curH(encDimSz, 0.0f);
        std::vector<float> curC(encDimSz, 0.0f);
        std::vector<float> curDec(encDimSz, 0.0f);

        auto runDecoder = [&]() -> bool {
            int64_t tokShape[2] = {1, contextSize};
            int64_t hcShape[3] = {1, 1, encDim};
            OrtValue* tTok = nullptr;
            OrtValue* tH = nullptr;
            OrtValue* tC = nullptr;
            if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, hist.data(), hist.size() * sizeof(int64_t), tokShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tTok)) || !tTok ||
                !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curH.data(), curH.size() * sizeof(float), hcShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tH)) || !tH ||
                !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curC.data(), curC.size() * sizeof(float), hcShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tC)) || !tC) {
                if (tTok) _api->ReleaseValue(tTok);
                if (tH) _api->ReleaseValue(tH);
                if (tC) _api->ReleaseValue(tC);
                return false;
            }
            const char* inNames[3] = {"tokens", "h", "c"};
            const OrtValue* ins[3] = {tTok, tH, tC};
            const char* outNames[3] = {"decoder_out", "h_out", "c_out"};
            OrtValue* outs[3] = {nullptr, nullptr, nullptr};
            bool ok = yw_ort_ok(_api, _api->Run(_decoder, nullptr, inNames, ins, 3, outNames, 3, outs));
            _api->ReleaseValue(tTok);
            _api->ReleaseValue(tH);
            _api->ReleaseValue(tC);

            if (ok && outs[0] && outs[1] && outs[2]) {
                float* dPtr = nullptr; size_t dCount = 0;
                float* hPtr = nullptr; size_t hCount = 0;
                float* cPtr = nullptr; size_t cCount = 0;
                if (yw_get_float_tensor_data(_api, outs[0], &dPtr, &dCount) &&
                    yw_get_float_tensor_data(_api, outs[1], &hPtr, &hCount) &&
                    yw_get_float_tensor_data(_api, outs[2], &cPtr, &cCount) &&
                    dPtr && hPtr && cPtr &&
                    dCount >= encDimSz && hCount >= encDimSz && cCount >= encDimSz) {
                    std::copy(dPtr, dPtr + encDimSz, curDec.begin());
                    std::copy(hPtr, hPtr + encDimSz, curH.begin());
                    std::copy(cPtr, cPtr + encDimSz, curC.begin());
                } else {
                    ok = false;
                }
            } else {
                ok = false;
            }
            for (int i = 0; i < 3; ++i) {
                if (outs[i]) _api->ReleaseValue(outs[i]);
            }
            return ok;
        };

        if (!runDecoder()) return @[];

        NSMutableArray<NSNumber *> *packed = [NSMutableArray arrayWithCapacity:static_cast<NSUInteger>(totalFrames)];
        std::vector<float> frameBuf(encDimSz);
        int64_t joinShape[2] = {1, encDim};
        const char* joinInNames[2] = {"encoder_out", "decoder_out"};
        const char* joinOutNames[2] = {"logits", "durations"};

        int32_t t = 0;
        int32_t symOnStep = 0;
        while (t < totalFrames) {
            const float* src = encoderOutFlat + static_cast<size_t>(t) * encDimSz;
            std::copy(src, src + encDimSz, frameBuf.begin());

            OrtValue* tEnc = nullptr;
            OrtValue* tDec = nullptr;
            if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, frameBuf.data(), frameBuf.size() * sizeof(float), joinShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tEnc)) || !tEnc ||
                !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curDec.data(), curDec.size() * sizeof(float), joinShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tDec)) || !tDec) {
                if (tEnc) _api->ReleaseValue(tEnc);
                if (tDec) _api->ReleaseValue(tDec);
                break;
            }
            const OrtValue* joinIns[2] = {tEnc, tDec};
            OrtValue* joinOuts[2] = {nullptr, nullptr};
            bool ok = yw_ort_ok(_api, _api->Run(_joiner, nullptr, joinInNames, joinIns, 2, joinOutNames, 2, joinOuts));
            _api->ReleaseValue(tEnc);
            _api->ReleaseValue(tDec);
            if (!ok || !joinOuts[0] || !joinOuts[1]) {
                if (joinOuts[0]) _api->ReleaseValue(joinOuts[0]);
                if (joinOuts[1]) _api->ReleaseValue(joinOuts[1]);
                break;
            }

            float* lPtr = nullptr; size_t lCount = 0;
            float* dPtr = nullptr; size_t dCount = 0;
            bool joinDataOk = yw_get_float_tensor_data(_api, joinOuts[0], &lPtr, &lCount) &&
                              yw_get_float_tensor_data(_api, joinOuts[1], &dPtr, &dCount) &&
                              lPtr && dPtr && lCount > 0 && dCount > 0;
            if (!joinDataOk) {
                _api->ReleaseValue(joinOuts[0]);
                _api->ReleaseValue(joinOuts[1]);
                break;
            }

            float maxLogit = -std::numeric_limits<float>::infinity();
            int32_t bestTok = blankIdx;
            for (size_t v = 0; v < lCount; ++v) {
                if (vocabMask && vocabSize > 0 && static_cast<int32_t>(v) < vocabSize && vocabMask[v]) continue;
                float lv = lPtr[v];
                if (static_cast<int32_t>(v) == blankIdx && blankBias != 0.0f) {
                    lv -= blankBias;
                }
                if (lv > maxLogit) {
                    maxLogit = lv;
                    bestTok = static_cast<int32_t>(v);
                }
            }

            size_t startDur = (bestTok == blankIdx) ? 1 : 0;
            float maxDur = -std::numeric_limits<float>::infinity();
            int32_t bestStep = 1;
            for (size_t d = startDur; d < dCount; ++d) {
                if (dPtr[d] > maxDur) {
                    maxDur = dPtr[d];
                    bestStep = static_cast<int32_t>(d);
                }
            }

            _api->ReleaseValue(joinOuts[0]);
            _api->ReleaseValue(joinOuts[1]);

            if (bestTok != blankIdx) {
                if (bestTok != eouIdx) {
                    int32_t endFrame = t + std::max<int32_t>(bestStep, 1);
                    [packed addObject:@(bestTok)];
                    [packed addObject:@(t)];
                    [packed addObject:@(endFrame)];
                }
                for (int32_t i = 0; i < contextSize - 1; ++i) {
                    hist[i] = hist[i + 1];
                }
                hist[contextSize - 1] = bestTok;
                if (!runDecoder()) break;
                symOnStep++;
                if (bestStep == 0 && symOnStep >= maxTokensPerStep) {
                    bestStep = 1;
                }
            }
            if (bestStep > 0) {
                t += bestStep;
                symOnStep = 0;
            }
        }

        return packed;
    }
#endif
}

@end
