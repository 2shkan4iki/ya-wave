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
    if (!_api) return NO;
    if (_loadedDir == dir && _encoder && _decoder && _joiner) return YES;

    if (_encoder) { _api->ReleaseSession(_encoder); _encoder = nullptr; }
    if (_decoder) { _api->ReleaseSession(_decoder); _decoder = nullptr; }
    if (_joiner) { _api->ReleaseSession(_joiner); _joiner = nullptr; }
    _loadedDir.clear();

    if (!_env) {
        if (!yw_ort_ok(_api, _api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "YaWaveTinyAsr", &_env))) {
            return NO;
        }
    }
    if (!_memInfo) {
        if (!yw_ort_ok(_api, _api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &_memInfo))) {
            return NO;
        }
    }

    OrtSessionOptions* opts = nullptr;
    if (!yw_ort_ok(_api, _api->CreateSessionOptions(&opts))) return NO;
    _api->SetIntraOpNumThreads(opts, 4);
    _api->SetInterOpNumThreads(opts, 1);
    _api->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL);

    std::string encPath = dir + "/encoder.int8.onnx";
    std::string decPath = dir + "/decoder.int8.onnx";
    std::string joinPath = dir + "/joiner.int8.onnx";

    bool ok = yw_ort_ok(_api, _api->CreateSession(_env, encPath.c_str(), opts, &_encoder)) &&
              yw_ort_ok(_api, _api->CreateSession(_env, decPath.c_str(), opts, &_decoder)) &&
              yw_ort_ok(_api, _api->CreateSession(_env, joinPath.c_str(), opts, &_joiner));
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
#endif

- (nullable YWOnnxEncodedChunk *)encodeChunkWithModelDir:(NSString *)modelDir
                                                features:(const float *)features
                                               numFrames:(int32_t)numFrames
                                                  langId:(int32_t)langId {
#if !YW_HAS_ONNXRUNTIME
    (void)modelDir; (void)features; (void)numFrames; (void)langId;
    return nil;
#else
    if (!features || numFrames <= 0) return nil;
    std::lock_guard<std::mutex> lock(_mutex);
    std::string dirStr = modelDir.UTF8String ? std::string(modelDir.UTF8String) : std::string();
    if (![self ensureLoadedLocked:dirStr]) return nil;

    constexpr int64_t kMelBins = 80;
    std::vector<float> featCopy(features, features + static_cast<size_t>(numFrames) * kMelBins);
    int64_t featShape[3] = {1, numFrames, kMelBins};
    int64_t lenVal = numFrames;
    int64_t langVal = langId;
    int64_t oneShape[1] = {1};

    OrtValue* tFeat = nullptr;
    OrtValue* tLen = nullptr;
    OrtValue* tLang = nullptr;
    if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, featCopy.data(), featCopy.size() * sizeof(float), featShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tFeat)) ||
        !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, &lenVal, sizeof(int64_t), oneShape, 1, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tLen)) ||
        !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, &langVal, sizeof(int64_t), oneShape, 1, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tLang))) {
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
    if (!encOk || !encOuts[0] || !encOuts[1]) {
        if (encOuts[0]) _api->ReleaseValue(encOuts[0]);
        if (encOuts[1]) _api->ReleaseValue(encOuts[1]);
        return nil;
    }

    OrtTensorTypeAndShapeInfo* outInfo = nullptr;
    _api->GetTensorTypeAndShape(encOuts[0], &outInfo);
    int64_t outDims[3] = {0, 0, 0};
    _api->GetDimensions(outInfo, outDims, 3);
    _api->ReleaseTensorTypeAndShapeInfo(outInfo);

    float* encPtr = nullptr;
    int64_t* encLenPtr = nullptr;
    _api->GetTensorMutableData(encOuts[0], reinterpret_cast<void**>(&encPtr));
    _api->GetTensorMutableData(encOuts[1], reinterpret_cast<void**>(&encLenPtr));

    const int32_t encDim = static_cast<int32_t>(outDims[2]);
    const int32_t encFrames = std::clamp(static_cast<int32_t>(encLenPtr[0]), 0, static_cast<int32_t>(outDims[1]));
    NSData *data = (encFrames > 0 && encDim > 0)
        ? [NSData dataWithBytes:encPtr length:static_cast<NSUInteger>(encFrames) * static_cast<NSUInteger>(encDim) * sizeof(float)]
        : nil;
    _api->ReleaseValue(encOuts[0]);
    _api->ReleaseValue(encOuts[1]);

    if (!data) return nil;
    return [[YWOnnxEncodedChunk alloc] initWithFloatData:data numFrames:encFrames dim:encDim];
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
    if (!encoderOutFlat || totalFrames <= 0 || encDim <= 0 || contextSize <= 0) return @[];
    std::lock_guard<std::mutex> lock(_mutex);
    std::string dirStr = modelDir.UTF8String ? std::string(modelDir.UTF8String) : std::string();
    if (![self ensureLoadedLocked:dirStr]) return @[];

    std::vector<int64_t> hist(static_cast<size_t>(contextSize), static_cast<int64_t>(blankIdx));
    std::vector<float> curH(static_cast<size_t>(encDim), 0.0f);
    std::vector<float> curC(static_cast<size_t>(encDim), 0.0f);
    std::vector<float> curDec(static_cast<size_t>(encDim), 0.0f);

    auto runDecoder = [&]() -> bool {
        int64_t tokShape[2] = {1, contextSize};
        int64_t hcShape[3] = {1, 1, encDim};
        OrtValue* tTok = nullptr;
        OrtValue* tH = nullptr;
        OrtValue* tC = nullptr;
        if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, hist.data(), hist.size() * sizeof(int64_t), tokShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &tTok)) ||
            !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curH.data(), curH.size() * sizeof(float), hcShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tH)) ||
            !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curC.data(), curC.size() * sizeof(float), hcShape, 3, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tC))) {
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
            float* dPtr = nullptr; float* hPtr = nullptr; float* cPtr = nullptr;
            _api->GetTensorMutableData(outs[0], reinterpret_cast<void**>(&dPtr));
            _api->GetTensorMutableData(outs[1], reinterpret_cast<void**>(&hPtr));
            _api->GetTensorMutableData(outs[2], reinterpret_cast<void**>(&cPtr));
            std::copy(dPtr, dPtr + encDim, curDec.begin());
            std::copy(hPtr, hPtr + encDim, curH.begin());
            std::copy(cPtr, cPtr + encDim, curC.begin());
        }
        for (int i = 0; i < 3; ++i) {
            if (outs[i]) _api->ReleaseValue(outs[i]);
        }
        return ok;
    };

    if (!runDecoder()) return @[];

    NSMutableArray<NSNumber *> *packed = [NSMutableArray arrayWithCapacity:static_cast<NSUInteger>(totalFrames)];
    std::vector<float> frameBuf(static_cast<size_t>(encDim));
    int64_t joinShape[2] = {1, encDim};
    const char* joinInNames[2] = {"encoder_out", "decoder_out"};
    const char* joinOutNames[2] = {"logits", "durations"};

    int32_t t = 0;
    int32_t symOnStep = 0;
    while (t < totalFrames) {
        const float* src = encoderOutFlat + static_cast<size_t>(t) * static_cast<size_t>(encDim);
        std::copy(src, src + encDim, frameBuf.begin());

        OrtValue* tEnc = nullptr;
        OrtValue* tDec = nullptr;
        if (!yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, frameBuf.data(), frameBuf.size() * sizeof(float), joinShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tEnc)) ||
            !yw_ort_ok(_api, _api->CreateTensorWithDataAsOrtValue(_memInfo, curDec.data(), curDec.size() * sizeof(float), joinShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &tDec))) {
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

        OrtTensorTypeAndShapeInfo* lInfo = nullptr;
        OrtTensorTypeAndShapeInfo* dInfo = nullptr;
        _api->GetTensorTypeAndShape(joinOuts[0], &lInfo);
        _api->GetTensorTypeAndShape(joinOuts[1], &dInfo);
        size_t lCount = 0;
        size_t dCount = 0;
        _api->GetTensorShapeElementCount(lInfo, &lCount);
        _api->GetTensorShapeElementCount(dInfo, &dCount);
        _api->ReleaseTensorTypeAndShapeInfo(lInfo);
        _api->ReleaseTensorTypeAndShapeInfo(dInfo);

        float* lPtr = nullptr;
        float* dPtr = nullptr;
        _api->GetTensorMutableData(joinOuts[0], reinterpret_cast<void**>(&lPtr));
        _api->GetTensorMutableData(joinOuts[1], reinterpret_cast<void**>(&dPtr));

        float maxLogit = -std::numeric_limits<float>::infinity();
        int32_t bestTok = blankIdx;
        for (size_t v = 0; v < lCount; ++v) {
            if (vocabMask && static_cast<int32_t>(v) < vocabSize && vocabMask[v]) continue;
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
#endif
}

@end
