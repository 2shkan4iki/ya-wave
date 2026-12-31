#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/**
 * Raw tensor payload exchanged with [YWOnnxRuntime].
 * typeCode: 0 = Float32, 1 = Int64, 2 = Bool (1 byte per element).
 */
@interface YWOnnxTensorPayload : NSObject
@property(nonatomic, copy) NSString *name;
@property(nonatomic, assign) int32_t typeCode;
@property(nonatomic, copy) NSArray<NSNumber *> *shape;
@property(nonatomic, strong) NSData *rawData;
@end

/**
 * Unified ONNX Runtime 1.32.0 session host for iOS, shared across Translation, DJ Mix AI,
 * Karaoke Vocal Separation, and any future on-device ONNX models.
 */
@interface YWOnnxRuntime : NSObject

+ (BOOL)isRuntimeSupported;

- (BOOL)loadSessionWithId:(NSString *)sessionId
                modelPath:(NSString *)modelPath
           intraOpThreads:(int32_t)intraOpThreads;

- (nullable NSArray<YWOnnxTensorPayload *> *)runSessionWithId:(NSString *)sessionId
                                                       inputs:(NSArray<YWOnnxTensorPayload *> *)inputs
                                                  outputNames:(NSArray<NSString *> *)outputNames;

- (void)releaseSessionWithId:(NSString *)sessionId;
- (void)releaseAllSessions;

@end

NS_ASSUME_NONNULL_END
