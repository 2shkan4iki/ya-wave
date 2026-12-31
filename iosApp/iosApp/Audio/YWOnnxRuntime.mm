#import "YWOnnxRuntime.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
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
        std::shared_ptr<OrtSession> session;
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
    if (_api) {
        if (_memInfo) {
            _api->ReleaseMemoryInfo(_memInfo);
            _memInfo = nullptr;
        }
        if (_env) {
            _api->ReleaseEnv(_env);
            _env = nullptr;
        }
    }
#endif
}

#if YW_ORT_GENERIC_AVAILABLE
- (BOOL)ensureEnvLocked {
    if (_env && _memInfo) return YES;
    if (!_api) return NO;
    OrtStatus *st = _api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "YaWaveOnnxRuntime", &_env);
    if (st || !_env) {
        if (st) _api->ReleaseStatus(st);
        return NO;
    }
    st = _api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &_memInfo);
    if (st || !_memInfo) {
        if (st) _api->ReleaseStatus(st);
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
    @autoreleasepool {
        if (!sessionId.length || !modelPath.length) return NO;
        const char *sidUtf8 = sessionId.UTF8String;
        const char *mpathUtf8 = modelPath.UTF8String;
        if (!sidUtf8 || !mpathUtf8) return NO;

        std::lock_guard<std::mutex> lock(_mutex);
        if (![self ensureEnvLocked]) return NO;

        std::string sid(sidUtf8);
        std::string mpath(mpathUtf8);
        auto it = _sessions.find(sid);
        if (it != _sessions.end() && it->second.path == mpath && it->second.session != nullptr) {
            return YES;
        }
        if (it != _sessions.end()) {
            _sessions.erase(it);
        }

        OrtSessionOptions *opts = nullptr;
        OrtStatus *st = _api->CreateSessionOptions(&opts);
        if (st || !opts) {
            if (st) _api->ReleaseStatus(st);
            return NO;
        }
        int32_t threads = std::min(std::max<int32_t>(intraOpThreads, 1), 2);
        st = _api->SetIntraOpNumThreads(opts, threads);
        if (st) _api->ReleaseStatus(st);
        st = _api->SetInterOpNumThreads(opts, 1);
        if (st) _api->ReleaseStatus(st);
        st = _api->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL);
        if (st) _api->ReleaseStatus(st);
        st = _api->DisableCpuMemArena(opts);
        if (st) _api->ReleaseStatus(st);
        st = _api->DisableMemPattern(opts);
        if (st) _api->ReleaseStatus(st);

        OrtSession *rawSession = nullptr;
        st = _api->CreateSession(_env, mpath.c_str(), opts, &rawSession);
        _api->ReleaseSessionOptions(opts);
        if (st || !rawSession) {
            if (st) _api->ReleaseStatus(st);
            return NO;
        }
        const OrtApi *api = _api;
        std::shared_ptr<OrtSession> sharedSession(rawSession, [api](OrtSession *s) {
            if (s && api) api->ReleaseSession(s);
        });
        _sessions[sid] = SessionEntry{mpath, std::move(sharedSession)};
        return YES;
    }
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
    @autoreleasepool {
        if (!sessionId.length) return nil;
        const char *sidUtf8 = sessionId.UTF8String;
        if (!sidUtf8) return nil;

        std::shared_ptr<OrtSession> session;
        OrtMemoryInfo *memInfo = nullptr;
        const OrtApi *api = nullptr;
        {
            std::lock_guard<std::mutex> lock(_mutex);
            api = _api;
            memInfo = _memInfo;
            auto it = _sessions.find(std::string(sidUtf8));
            if (it == _sessions.end() || !it->second.session || !api || !memInfo) {
                return nil;
            }
            session = it->second.session;
        }

        if (outputNames.count == 0) {
            return @[];
        }

        std::vector<std::string> inNameStrs;
        std::vector<const char *> inNames;
        std::vector<OrtValue *> inValues;
        // Retain NSData instances for the entire duration of Run (zero-copy input tensors).
        NSMutableArray<NSData *> *retainedInputs = [NSMutableArray arrayWithCapacity:inputs.count];
        uint64_t emptyDummy = 0;

        inNameStrs.reserve(inputs.count);
        inNames.reserve(inputs.count);
        inValues.reserve(inputs.count);

        auto cleanupInputs = [&]() {
            for (OrtValue *v : inValues) {
                if (v) api->ReleaseValue(v);
            }
            inValues.clear();
        };

        for (YWOnnxTensorPayload *payload in inputs) {
            const char *inNameUtf8 = payload.name.UTF8String;
            if (!inNameUtf8) {
                cleanupInputs();
                return nil;
            }

            std::vector<int64_t> shape;
            shape.reserve(payload.shape.count);
            for (NSNumber *dim in payload.shape) {
                shape.push_back(dim.longLongValue);
            }
            ONNXTensorElementDataType dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
            if (payload.typeCode == 1) dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64;
            else if (payload.typeCode == 2) dtype = ONNX_TENSOR_ELEMENT_DATA_TYPE_BOOL;

            NSData *rawData = payload.rawData;
            const size_t byteLen = rawData ? rawData.length : 0;
            void *dataPtr = &emptyDummy;
            if (byteLen > 0) {
                if (!rawData.bytes) {
                    cleanupInputs();
                    return nil;
                }
                [retainedInputs addObject:rawData];
                dataPtr = const_cast<void *>(rawData.bytes);
            }

            OrtValue *tensor = nullptr;
            OrtStatus *st = api->CreateTensorWithDataAsOrtValue(
                memInfo,
                dataPtr,
                byteLen,
                shape.data(),
                shape.size(),
                dtype,
                &tensor
            );
            if (st || !tensor) {
                if (st) api->ReleaseStatus(st);
                cleanupInputs();
                return nil;
            }
            inNameStrs.emplace_back(inNameUtf8);
            inNames.push_back(inNameStrs.back().c_str());
            inValues.push_back(tensor);
        }

        std::vector<std::string> outNameStrs;
        std::vector<const char *> outNames;
        outNameStrs.reserve(outputNames.count);
        outNames.reserve(outputNames.count);
        for (NSString *n in outputNames) {
            const char *outNameUtf8 = n.UTF8String;
            if (!outNameUtf8) {
                cleanupInputs();
                return nil;
            }
            outNameStrs.emplace_back(outNameUtf8);
            outNames.push_back(outNameStrs.back().c_str());
        }

        std::vector<OrtValue *> outValues(outNames.size(), nullptr);
        OrtStatus *st = api->Run(
            session.get(),
            nullptr,
            inNames.data(),
            inValues.data(),
            inValues.size(),
            outNames.data(),
            outNames.size(),
            outValues.data()
        );
        cleanupInputs();
        [retainedInputs removeAllObjects];

        auto cleanupOutputs = [&]() {
            for (OrtValue *v : outValues) {
                if (v) api->ReleaseValue(v);
            }
            outValues.clear();
        };

        if (st) {
            api->ReleaseStatus(st);
            cleanupOutputs();
            return nil;
        }

        NSMutableArray<YWOnnxTensorPayload *> *result = [NSMutableArray arrayWithCapacity:outValues.size()];
        for (size_t i = 0; i < outValues.size(); ++i) {
            OrtValue *v = outValues[i];
            if (!v) continue;
            OrtTensorTypeAndShapeInfo *info = nullptr;
            st = api->GetTensorTypeAndShape(v, &info);
            if (st || !info) {
                if (st) api->ReleaseStatus(st);
                continue;
            }
            ONNXTensorElementDataType elemType = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
            st = api->GetTensorElementType(info, &elemType);
            if (st) {
                api->ReleaseStatus(st);
                api->ReleaseTensorTypeAndShapeInfo(info);
                continue;
            }
            size_t dimCount = 0;
            st = api->GetDimensionsCount(info, &dimCount);
            if (st) {
                api->ReleaseStatus(st);
                api->ReleaseTensorTypeAndShapeInfo(info);
                continue;
            }
            std::vector<int64_t> dims(dimCount);
            if (dimCount > 0) {
                st = api->GetDimensions(info, dims.data(), dimCount);
                if (st) {
                    api->ReleaseStatus(st);
                    api->ReleaseTensorTypeAndShapeInfo(info);
                    continue;
                }
            }
            size_t elemCount = 0;
            st = api->GetTensorShapeElementCount(info, &elemCount);
            api->ReleaseTensorTypeAndShapeInfo(info);
            if (st) {
                api->ReleaseStatus(st);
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
            st = api->GetTensorMutableData(v, &rawPtr);
            if (st) {
                api->ReleaseStatus(st);
                continue;
            }
            if (elemCount > 0 && !rawPtr) {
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

        cleanupOutputs();
        return result;
    }
#endif
}

- (void)releaseSessionWithId:(NSString *)sessionId {
#if YW_ORT_GENERIC_AVAILABLE
    if (!sessionId.length) return;
    const char *sidUtf8 = sessionId.UTF8String;
    if (!sidUtf8) return;
    std::shared_ptr<OrtSession> dropped;
    {
        std::lock_guard<std::mutex> lock(_mutex);
        auto it = _sessions.find(std::string(sidUtf8));
        if (it != _sessions.end()) {
            dropped = std::move(it->second.session);
            _sessions.erase(it);
        }
    }
    // `dropped` releases the OrtSession outside the lock (or when the last in-flight Run completes).
#else
    (void)sessionId;
#endif
}

- (void)releaseAllSessions {
#if YW_ORT_GENERIC_AVAILABLE
    std::unordered_map<std::string, SessionEntry> dropped;
    {
        std::lock_guard<std::mutex> lock(_mutex);
        dropped.swap(_sessions);
    }
    // `dropped` releases sessions outside the lock (or when any in-flight Run completes).
#endif
}

@end
