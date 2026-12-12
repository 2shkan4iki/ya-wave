#import <Foundation/Foundation.h>
#import <UIKit/UIKit.h>

NS_ASSUME_NONNULL_BEGIN

@interface YWAnimatedArtworkManager : NSObject

+ (instancetype)shared;

@property (nonatomic, copy, nullable) void (^onRequestRefresh)(void);

- (NSDictionary<NSString *, id> *)nowPlayingInfoWithAnimatedArtwork:(NSDictionary<NSString *, id> *)nowPlayingInfo
                                                            trackId:(NSString *)trackId
                                                           videoURL:(nullable NSString *)videoURL
                                                      videoResolved:(BOOL)videoResolved
                                                   staticCoverImage:(nullable UIImage *)staticCoverImage
    NS_SWIFT_NAME(nowPlayingInfo(withAnimatedArtwork:trackId:videoURL:videoResolved:staticCover:));

- (void)clearActiveState;
- (NSUInteger)clearCache;

@end

NS_ASSUME_NONNULL_END
