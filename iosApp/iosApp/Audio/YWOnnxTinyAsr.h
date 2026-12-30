#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@interface YWOnnxTinyAsr : NSObject

+ (BOOL)isRuntimeSupported;

- (NSArray<NSNumber *> *)transcribeChunkWithModelDir:(NSString *)modelDir
                                            features:(const float *)features
                                           numFrames:(int32_t)numFrames
                                              langId:(int32_t)langId
                                           vocabMask:(const uint8_t *)vocabMask
                                           vocabSize:(int32_t)vocabSize
                                            blankIdx:(int32_t)blankIdx
                                              eouIdx:(int32_t)eouIdx
                                         contextSize:(int32_t)contextSize
                                    maxTokensPerStep:(int32_t)maxTokensPerStep;

- (void)releaseSessions;

@end

NS_ASSUME_NONNULL_END
