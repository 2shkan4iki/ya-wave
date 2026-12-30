#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@interface YWOnnxEncodedChunk : NSObject
@property (nonatomic, readonly) NSData *floatData;
@property (nonatomic, readonly) int32_t numFrames;
@property (nonatomic, readonly) int32_t dim;
- (instancetype)initWithFloatData:(NSData *)floatData numFrames:(int32_t)numFrames dim:(int32_t)dim;
@end

@interface YWOnnxTinyAsr : NSObject

+ (BOOL)isRuntimeSupported;

- (nullable YWOnnxEncodedChunk *)encodeChunkWithModelDir:(NSString *)modelDir
                                                features:(const float *)features
                                               numFrames:(int32_t)numFrames
                                                  langId:(int32_t)langId;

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
                                            blankBias:(float)blankBias;

- (void)releaseSessions;

@end

NS_ASSUME_NONNULL_END
