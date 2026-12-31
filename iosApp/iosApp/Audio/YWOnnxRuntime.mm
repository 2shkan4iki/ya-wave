#import "YWOnnxRuntime.h"

#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#if __has_include(<onnxruntime/onnxruntime_c_api.h>)
#include <onnxruntime/onnxruntime_c_api.h>
#define YW_ORT_GENERIC_AVAILABLE 1
#elif __has_include("onnxruntime_c_api.h")
#include "onnxruntime_c_api.h"
#define YW_ORT_GENERIC_AVAILABLE 1
#else
#define YW_ORT_GENERIC_AVAILABLE 0
#endif

@implementation YWOnnxTensorPayload
@end

@implementation YWOnnxRuntime {
    std::mutex _mutex;
#if YW_ORT_GENERIC_AVAILABLE
    const OrtApi *_api;
    OrtEnv *_env;
    OrtMemoryInfo *_memInfo;
    struct SessionEntry {
        std::string path;
        OrtSession *session;
    };
    std::unordered_map<std::string, SessionEntry> _sessions;
#endif
}

+ (BOOL)isRuntimeSupported {
#if YW_ORT_GENERIC_AVAILABLE
    return YES;
#else
    return NO;
#endif
}

- (instancetype)init {
    self = [super init];
    if (self) {
#if YW_ORT_GENERIC_AVAILABLE
        _api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
        _env = nullptr;
        _memInfo = nullptr;
#endif
    }
    return self;
}

- (void)dealloc {
    [self releaseAllSessions];
#if YW_ORT_GENERIC_AVAILABLE
    if (_memInfo) {
        _api->ReleaseMemoryInfo(_memInfo);
        _memInfo = nullptr;
    }
    if (_env) {
        _api->ReleaseEnv(_env);
        _env = nullptr;
    }
#endif
}

#if YW_ORT_GENERIC_AVAILABLE
- (BOOL)ensureEnvLocked {
    if (_env && _memInfo) return YES;
    if (!_api) return NO;
    OrtStatus *st = _api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "YaWaveOnnxRuntime", &_env);
    if (st) {
        _api->ReleaseStatus(st);
        return NO;
    }
    st = _api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &_memInfo);
    if (st) {
        _api->ReleaseStatus(st);
        return NO;
    }
    return YES;
}
#endif

- (BOOL)loadSessionWithId:(NSString *)sessionId
                modelPath:(NSString *)modelPath
           intraOpThreads:(int32_t)intraOpThreads {
#if !YW_ORT_GENERIC_AVAILABLE
    (void)sessionId;
    (void)modelPath;
    (void)intraOpThreads;
    return NO;
#else
    if (!sessionId.length || !modelPath.length) return NO;
    std::lock_guard<std::mutex> lock(_mutex);
    if (![self ensureEnvLocked]) return NO;

    std::string sid(sessionId.UTF8String);
    std::string mpath(modelPath.UTF8String);
    auto it = _sessions.find(sid);
    if (it != _sessions.end() && it->second.path == mpath && it->second.session != nullptr) {
        return YES;
    }
    if (it != _sessions.end()) {
        if (it->second.session) _api->ReleaseSession(it->second.session);
        _sessions.erase(it);
    }

    OrtSessionOptions *opts = nullptr;
    OrtStatus *st = _api->CreateSessionOptions(&opts);
    if (st) {
        _api->ReleaseStatus(st);
        return NO;
    }
    int32_t threads = intraOpThreads > 0 ? intraOpThreads : 4;
    if (threads > 4) threads = 4;
    st = _api->SetIntraOpNumThreads(opts, threads);
    if (st) _api->ReleaseStatus(st);
    st = _api->SetInterOpNumThreads(opts, 1);
    if (st) _api->ReleaseStatus(st);
    st = _api->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL);
    if (st) _api->ReleaseStatus(st);

    OrtSession *session = nullptr;
    st = _api->CreateSession(_env, mpath.c_str(), opts, &session);
    _api->ReleaseSessionOptions(opts);
    if (st || !session) {
        if (st) _api->ReleaseStatus(st);
        return NO;
    }
    _sessions[sid] = SessionEntry{mpath, session};
    return YES;
#endif
}

- (nullable NSArray<YWOnnxTensorPayload *> *)runSessionWithId:(NSString *)sessionId
                                                       inputs:(NSArray<YWOnnxTensorPayload *> *)inputs
                                                  outputNames:(NSArray<NSString *> *)outputNames {
#if !YW_ORT_GENERIC_AVAILABLE
    (void)sessionId;
    (void)inputs;
    (void)outputNames;
    return nil;
#else
    if (!sessionId.length) return nil;
    std::lock_guard<std::mutex> lock(_mutex);
    auto it = _sessions.find(std::string(sessionId.UTF8String));
    if (it == _sessions.end() || !it->second.session) return nil;
    OrtSession *session = it->second.session;

    std::vector<std::string> inNameStrs;
    std::vector<const char *> inNames;
    std::vector<OrtValue *> inValues;
    // Retain backing buffers until Run completes
    std::vector<std::vector<uint8_t>> inBuffers;
    inNameStrs.reserve(inputs.count);
    inNames.reserve(inputs.count);
    inValues.reserve(inputs.count);
    inBuffers.reserve(inputs.count);

    auto cleanupInputs = [&]() {
        for (OrtValue *v : inValues) {
            if (v) _api->ReleaseValue(v);
        }
    };

    for (YWOnnxTensorPayload *payload in inputs) {
        std::vector<int64_t> shape;
        shape.reserve(payload.shape.count);
        for (NSNumber *dim in payload.shape) {
            shape.push_back(dim.longLongValue);
        }
        ONNXTensorElementDataType dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
        if (payload.typeCode == 1) dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64;
        else if (payload.typeCode == 2) dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_BOOL;

        const size_t byteLen = payload.rawData.length;
        inBuffers.emplace_back(byteLen > 0 ? byteLen : 8, 0);
        if (byteLen > 0 && payload.rawData.bytes) {
            std::memcpy(inBuffers.back().data(), payload.rawData.bytes, byteLen);
        }

        OrtValue *tensor = nullptr;
        OrtStatus *st = _api->CreateTensorWithDataAsOrtValue(
            _memInfo,
            inBuffers.back().data(),
            byteLen,
            shape.data(),
            shape.size(),
            dtype,
            &tensor
        );
        if (st || !tensor) {
            if (st) _api->ReleaseStatus(st);
            cleanupInputs();
            return nil;
        }
        inNameStrs.emplace_back(payload.name.UTF8String);
        inNames.push_back(inNameStrs.back().c_str());
        inValues.push_back(tensor);
    }

    std::vector<std::string> outNameStrs;
    std::vector<const char *> outNames;
    outNameStrs.reserve(outputNames.count);
    outNames.reserve(outputNames.count);
    for (NSString *n in outputNames) {
        outNameStrs.emplace_back(n.UTF8String);
        outNames.push_back(outNameStrs.back().c_str());
    }

    std::vector<OrtValue *> outValues(outNames.size(), nullptr);
    OrtStatus *st = _api->Run(
        session,
        nullptr,
        inNames.data(),
        inValues.data(),
        inValues.size(),
        outNames.data(),
        outNames.size(),
        outValues.data()
    );
    cleanupInputs();
    if (st) {
        _api->ReleaseStatus(st);
        for (OrtValue *v : outValues) {
            if (v) _api->ReleaseValue(v);
        }
        return nil;
    }

    NSMutableArray<YWOnnxTensorPayload *> *result = [NSMutableArray arrayWithCapacity:outValues.size()];
    for (size_t i = 0; i < outValues.size(); ++i) {
        OrtValue *v = outValues[i];
        if (!v) continue;
        OrtTensorTypeAndShapeInfo *info = nullptr;
        st = _api->GetTensorTypeAndShape(v, &info);
        if (st || !info) {
            if (st) _api->ReleaseStatus(st);
            continue;
        }
        ONNXTensorElementDataType elemType = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
        st = _api->GetTensorElementType(info, &elemType);
        if (st) {
            _api->ReleaseStatus(st);
            _api->ReleaseTensorTypeAndShapeInfo(info);
            continue;
        }
        size_t dimCount = 0;
        st = _api->GetDimensionsCount(info, &dimCount);
        if (st) {
            _api->ReleaseStatus(st);
            _api->ReleaseTensorTypeAndShapeInfo(info);
            continue;
        }
        std::vector<int64_t> dims(dimCount);
        if (dimCount > 0) {
            st = _api->GetDimensions(info, dims.data(), dimCount);
            if (st) {
                _api->ReleaseStatus(st);
                _api->ReleaseTensorTypeAndShapeInfo(info);
                continue;
            }
        }
        size_t elemCount = 0;
        st = _api->GetTensorShapeElementCount(info, &elemCount);
        _api->ReleaseTensorTypeAndShapeInfo(info);
        if (st) {
            _api->ReleaseStatus(st);
            continue;
        }

        int32_t typeCode = 0;
        size_t elemSize = sizeof(float);
        if (elemType == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) {
            typeCode = 0;
            elemSize = sizeof(float);
        } else if (elemType == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64) {
            typeCode = 1;
            elemSize = sizeof(int64_t);
        } else if (elemType == ONNX_TENSOR_ELEMENT_DATA_TYPE_BOOL) {
            typeCode = 2;
            elemSize = sizeof(uint8_t);
        } else {
            continue;
        }

        void *rawPtr = nullptr;
        st = _api->GetTensorMutableData(v, &rawPtr);
        if (st) {
            _api->ReleaseStatus(st);
            continue;
        }

        YWOnnxTensorPayload *outPayload = [[YWOnnxTensorPayload alloc] init];
        outPayload.name = outputNames[i];
        outPayload.typeCode = typeCode;
        NSMutableArray<NSNumber *> *shapeArr = [NSMutableArray arrayWithCapacity:dims.size()];
        for (int64_t d : dims) {
            [shapeArr addObject:@(d)];
        }
        outPayload.shape = shapeArr;
        if (rawPtr && elemCount > 0) {
            outPayload.rawData = [NSData dataWithBytes:rawPtr length:elemCount * elemSize];
        } else {
            outPayload.rawData = [NSData data];
        }
        [result addObject:outPayload];
    }

    for (OrtValue *v : outValues) {
        if (v) _api->ReleaseValue(v);
    }
    return result;
#endif
}

- (void)releaseSessionWithId:(NSString *)sessionId {
#if YW_ORT_GENERIC_AVAILABLE
    if (!sessionId.length) return;
    std::lock_guard<std::mutex> lock(_mutex);
    auto it = _sessions.find(std::string(sessionId.UTF8String));
    if (it != _sessions.end()) {
        if (it->second.session) _api->ReleaseSession(it->second.session);
        _sessions.erase(it);
    }
#else
    (void)sessionId;
#endif
}

- (void)releaseAllSessions {
#if YW_ORT_GENERIC_AVAILABLE
    std::lock_guard<std::mutex> lock(_mutex);
    for (auto &kv : _sessions) {
        if (kv.second.session) _api->ReleaseSession(kv.second.session);
    }
    _sessions.clear();
#endif
}

@end
