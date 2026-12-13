#import "YWAnimatedArtworkManager.h"
#import <AVFoundation/AVFoundation.h>
#import <CoreMedia/CoreMedia.h>
#import <CoreVideo/CoreVideo.h>
#import <MediaPlayer/MediaPlayer.h>
#import <QuartzCore/QuartzCore.h>
#import <UIKit/UIKit.h>
#import <dlfcn.h>

// Forward protocol for iOS 26+ MPMediaItemAnimatedArtwork so this compiles cleanly on older SDKs
// with proper ARC init-family ownership semantics and zero link-time symbol references.
@protocol YWMediaItemAnimatedArtworkProto <NSObject>
- (nullable instancetype)initWithArtworkID:(NSString *)artworkID
                previewImageRequestHandler:(void (^)(CGSize size, void (^completion)(UIImage * _Nullable image)))previewImageRequestHandler
           videoAssetFileURLRequestHandler:(void (^)(CGSize size, void (^completion)(NSURL * _Nullable url)))videoAssetFileURLRequestHandler;
@end

#pragma mark - Runtime iOS 26+ MediaPlayer Symbol Resolution

static Class gAnimatedArtworkClass = Nil;
static NSString *gKey3x4AnimatedArtwork = nil;
static NSString *gKey1x1AnimatedArtwork = nil;
static BOOL gAnimatedArtworkSupported = NO;

static NSString * _Nullable YWResolveMediaPlayerStringSymbol(const char *symbolName) {
    void *sym = dlsym(RTLD_DEFAULT, symbolName);
    if (!sym) return nil;
    NSString *__unsafe_unretained val = *(NSString *__unsafe_unretained *)sym;
    return [val isKindOfClass:[NSString class]] ? val : nil;
}

static BOOL YWEnsureAnimatedArtworkRuntime(void) {
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        gAnimatedArtworkClass = NSClassFromString(@"MPMediaItemAnimatedArtwork");
        gKey3x4AnimatedArtwork = YWResolveMediaPlayerStringSymbol("MPNowPlayingInfoProperty3x4AnimatedArtwork");
        gKey1x1AnimatedArtwork = YWResolveMediaPlayerStringSymbol("MPNowPlayingInfoProperty1x1AnimatedArtwork");

        SEL initSel = @selector(initWithArtworkID:previewImageRequestHandler:videoAssetFileURLRequestHandler:);
        gAnimatedArtworkSupported = (gAnimatedArtworkClass != Nil &&
                                     [gAnimatedArtworkClass instancesRespondToSelector:initSel] &&
                                     (gKey3x4AnimatedArtwork.length > 0 || gKey1x1AnimatedArtwork.length > 0));
    });
    return gAnimatedArtworkSupported;
}

#pragma mark - Helpers

static NSString * _Nullable YWNormalizeTrackId(NSString * _Nullable raw) {
    if (raw.length == 0) return nil;
    NSString *trimmed = [raw stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    NSRange colon = [trimmed rangeOfString:@":"];
    if (colon.location != NSNotFound) {
        trimmed = [trimmed substringToIndex:colon.location];
    }
    return trimmed.length > 0 ? trimmed : nil;
}

static NSString *YWSanitizeFileComponent(NSString *raw) {
    if (raw.length == 0) return @"unknown";
    NSCharacterSet *allowed = [NSCharacterSet characterSetWithCharactersInString:@"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789._-"];
    NSString *safe = [[raw componentsSeparatedByCharactersInSet:allowed.invertedSet] componentsJoinedByString:@"_"];
    return safe.length > 0 ? safe : @"unknown";
}

static uint64_t YWFNV1a64String(NSString * _Nullable s) {
    if (s.length == 0) return 0;
    NSData *utf8 = [s dataUsingEncoding:NSUTF8StringEncoding];
    const uint8_t *bytes = (const uint8_t *)utf8.bytes;
    uint64_t hash = 14695981039346656037ULL;
    for (NSUInteger i = 0; i < utf8.length; i++) {
        hash ^= bytes[i];
        hash *= 1099511628211ULL;
    }
    return hash ? hash : 1;
}

static NSString * _Nullable YWNormalizeHTTPURL(NSString * _Nullable raw) {
    if (raw.length == 0) return nil;
    NSString *trimmed = [raw stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];
    if (trimmed.length == 0) return nil;
    if ([trimmed hasPrefix:@"//"]) {
        trimmed = [@"https:" stringByAppendingString:trimmed];
    } else if (![trimmed hasPrefix:@"http://"] && ![trimmed hasPrefix:@"https://"]) {
        trimmed = [@"https://" stringByAppendingString:trimmed];
    }
    NSURL *u = [NSURL URLWithString:trimmed];
    return (u && u.host.length > 0) ? trimmed : nil;
}

static BOOL YWSampleImageRGB8x8(UIImage * _Nullable image, uint8_t outRGB[8 * 8 * 3]) {
    if (!image) return NO;
    enum { dim = 8 };
    uint8_t rgba[dim * dim * 4];
    memset(rgba, 0, sizeof(rgba));
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGContextRef ctx = CGBitmapContextCreate(rgba, dim, dim, 8, dim * 4, cs,
                                             (CGBitmapInfo)kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big);
    CGColorSpaceRelease(cs);
    if (!ctx) return NO;

    CGContextSetInterpolationQuality(ctx, kCGInterpolationLow);
    if (image.CGImage) {
        CGContextDrawImage(ctx, CGRectMake(0, 0, (CGFloat)dim, (CGFloat)dim), image.CGImage);
    } else {
        UIGraphicsPushContext(ctx);
        [image drawInRect:CGRectMake(0, 0, (CGFloat)dim, (CGFloat)dim)];
        UIGraphicsPopContext();
    }
    CGContextRelease(ctx);

    for (size_t i = 0; i < dim * dim; i++) {
        outRGB[i * 3 + 0] = rgba[i * 4 + 0];
        outRGB[i * 3 + 1] = rgba[i * 4 + 1];
        outRGB[i * 3 + 2] = rgba[i * 4 + 2];
    }
    return YES;
}

static uint64_t YWImageFingerprint(UIImage * _Nullable image) {
    uint8_t rgb[8 * 8 * 3];
    if (!YWSampleImageRGB8x8(image, rgb)) return 0;
    uint64_t hash = 14695981039346656037ULL;
    for (size_t i = 0; i < sizeof(rgb); i++) {
        hash ^= (uint8_t)(rgb[i] >> 3);
        hash *= 1099511628211ULL;
    }
    return hash ? hash : 1;
}

static BOOL YWImagesVisuallyMatch(UIImage * _Nullable imgA, UIImage * _Nullable imgB) {
    uint8_t rgbA[8 * 8 * 3];
    uint8_t rgbB[8 * 8 * 3];
    if (!YWSampleImageRGB8x8(imgA, rgbA) || !YWSampleImageRGB8x8(imgB, rgbB)) {
        return NO;
    }
    unsigned long long totalDiff = 0;
    for (size_t i = 0; i < sizeof(rgbA); i++) {
        int d = (int)rgbA[i] - (int)rgbB[i];
        totalDiff += (unsigned long long)(d < 0 ? -d : d);
    }
    double mad = (double)totalDiff / (double)sizeof(rgbA);
    return (mad <= 26.0);
}

static BOOL YWVerifyVideoMP4Playable(NSURL *mp4URL) {
    if (!mp4URL) return NO;
    NSDictionary *attrs = [[NSFileManager defaultManager] attributesOfItemAtPath:mp4URL.path error:nil];
    if (!attrs || [attrs fileSize] == 0) return NO;
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:mp4URL options:nil];
    if (!asset.isPlayable) return NO;
    AVAssetTrack *vTrack = [[asset tracksWithMediaType:AVMediaTypeVideo] firstObject];
    return (vTrack != nil && vTrack.naturalSize.width > 0 && vTrack.naturalSize.height > 0);
}

static BOOL YWVerifyStaticMP4MatchesImage(NSURL *mp4URL, UIImage *expected3x4) {
    if (!mp4URL || !expected3x4) return NO;
    if (!YWVerifyVideoMP4Playable(mp4URL)) return NO;
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:mp4URL options:nil];
    AVAssetImageGenerator *gen = [AVAssetImageGenerator assetImageGeneratorWithAsset:asset];
    gen.appliesPreferredTrackTransform = YES;
    gen.maximumSize = CGSizeMake(120.0, 160.0);
    NSError *err = nil;
    CGImageRef cgFrame = [gen copyCGImageAtTime:kCMTimeZero actualTime:NULL error:&err];
    if (!cgFrame) return NO;
    UIImage *frameImg = [UIImage imageWithCGImage:cgFrame];
    CGImageRelease(cgFrame);
    return YWImagesVisuallyMatch(frameImg, expected3x4);
}

static UIImage * _Nullable YWCropImageTo3x4(UIImage * _Nullable raw) {
    if (!raw || raw.size.width <= 0 || raw.size.height <= 0) return nil;
    CGSize outSize = CGSizeMake(720.0, 960.0);
    UIGraphicsImageRendererFormat *fmt = [UIGraphicsImageRendererFormat defaultFormat];
    fmt.scale = 1.0;
    fmt.opaque = YES;
    return [[[UIGraphicsImageRenderer alloc] initWithSize:outSize format:fmt] imageWithActions:^(UIGraphicsImageRendererContext *ctx) {
        (void)ctx;
        CGFloat s = MAX(outSize.width / raw.size.width, outSize.height / raw.size.height);
        CGFloat dw = raw.size.width * s;
        CGFloat dh = raw.size.height * s;
        [raw drawInRect:CGRectMake((outSize.width - dw) * 0.5, (outSize.height - dh) * 0.5, dw, dh)];
    }];
}

static void YWBuildStatic3x4MP4(UIImage *img, NSURL *dstURL, void (^completion)(NSURL * _Nullable)) {
    if (!img.CGImage) {
        completion(nil);
        return;
    }
    [[NSFileManager defaultManager] removeItemAtURL:dstURL error:nil];

    NSError *err = nil;
    AVAssetWriter *writer = [AVAssetWriter assetWriterWithURL:dstURL fileType:AVFileTypeMPEG4 error:&err];
    if (!writer || err) {
        completion(nil);
        return;
    }

    AVAssetWriterInput *input = [AVAssetWriterInput assetWriterInputWithMediaType:AVMediaTypeVideo outputSettings:@{
        AVVideoCodecKey: AVVideoCodecTypeH264,
        AVVideoWidthKey: @720,
        AVVideoHeightKey: @960
    }];
    AVAssetWriterInputPixelBufferAdaptor *adaptor =
        [AVAssetWriterInputPixelBufferAdaptor assetWriterInputPixelBufferAdaptorWithAssetWriterInput:input
                                                                         sourcePixelBufferAttributes:@{
            (id)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_32BGRA),
            (id)kCVPixelBufferWidthKey: @720,
            (id)kCVPixelBufferHeightKey: @960
        }];
    [writer addInput:input];
    if (![writer startWriting]) {
        completion(nil);
        return;
    }
    [writer startSessionAtSourceTime:kCMTimeZero];

    CVPixelBufferRef pb = NULL;
    CVPixelBufferPoolCreatePixelBuffer(NULL, adaptor.pixelBufferPool, &pb);
    if (!pb) {
        [writer cancelWriting];
        completion(nil);
        return;
    }

    CVPixelBufferLockBaseAddress(pb, 0);
    CGColorSpaceRef cs = CGColorSpaceCreateDeviceRGB();
    CGContextRef cg = CGBitmapContextCreate(
        CVPixelBufferGetBaseAddress(pb),
        720,
        960,
        8,
        CVPixelBufferGetBytesPerRow(pb),
        cs,
        kCGBitmapByteOrder32Little | (CGBitmapInfo)kCGImageAlphaPremultipliedFirst
    );
    if (!cg) {
        CGColorSpaceRelease(cs);
        CVPixelBufferUnlockBaseAddress(pb, 0);
        CVPixelBufferRelease(pb);
        [writer cancelWriting];
        completion(nil);
        return;
    }
    CGContextDrawImage(cg, CGRectMake(0, 0, 720, 960), img.CGImage);
    CGContextRelease(cg);
    CGColorSpaceRelease(cs);
    CVPixelBufferUnlockBaseAddress(pb, 0);

    [adaptor appendPixelBuffer:pb withPresentationTime:kCMTimeZero];
    for (int i = 0; i < 100 && !input.isReadyForMoreMediaData && writer.status == AVAssetWriterStatusWriting; i++) {
        [NSThread sleepForTimeInterval:0.005];
    }
    [adaptor appendPixelBuffer:pb withPresentationTime:CMTimeMake(1, 1)];
    CVPixelBufferRelease(pb);

    [input markAsFinished];
    [writer finishWritingWithCompletionHandler:^{
        completion(writer.status == AVAssetWriterStatusCompleted ? dstURL : nil);
    }];
}

static void YWExportTo3x4MP4(NSURL *srcURL, NSURL *dstURL, void (^completion)(NSURL * _Nullable)) {
    AVURLAsset *asset = [AVURLAsset URLAssetWithURL:srcURL options:nil];
    AVAssetTrack *vTrack = [[asset tracksWithMediaType:AVMediaTypeVideo] firstObject];
    if (!vTrack) {
        [[NSFileManager defaultManager] removeItemAtURL:srcURL error:nil];
        completion(nil);
        return;
    }

    AVMutableComposition *comp = [AVMutableComposition composition];
    AVMutableCompositionTrack *compTrack = [comp addMutableTrackWithMediaType:AVMediaTypeVideo
                                                             preferredTrackID:kCMPersistentTrackID_Invalid];
    CMTimeRange range = CMTimeRangeMake(kCMTimeZero, asset.duration);
    if (![compTrack insertTimeRange:range ofTrack:vTrack atTime:kCMTimeZero error:nil]) {
        [[NSFileManager defaultManager] removeItemAtURL:srcURL error:nil];
        completion(nil);
        return;
    }

    CGSize target = CGSizeMake(720.0, 960.0);
    CGRect tRect = CGRectApplyAffineTransform(CGRectMake(0, 0, vTrack.naturalSize.width, vTrack.naturalSize.height),
                                              vTrack.preferredTransform);
    CGFloat w = fabs(tRect.size.width);
    CGFloat h = fabs(tRect.size.height);
    if (w <= 0.0 || h <= 0.0) {
        [[NSFileManager defaultManager] removeItemAtURL:srcURL error:nil];
        completion(nil);
        return;
    }
    CGFloat scale = MAX(target.width / w, target.height / h);

    CGAffineTransform xform = vTrack.preferredTransform;
    xform = CGAffineTransformConcat(xform, CGAffineTransformMakeTranslation(-tRect.origin.x, -tRect.origin.y));
    xform = CGAffineTransformConcat(xform, CGAffineTransformMakeScale(scale, scale));
    xform = CGAffineTransformConcat(xform, CGAffineTransformMakeTranslation((target.width - w * scale) * 0.5,
                                                                            (target.height - h * scale) * 0.5));

    AVMutableVideoCompositionLayerInstruction *layerInstr =
        [AVMutableVideoCompositionLayerInstruction videoCompositionLayerInstructionWithAssetTrack:compTrack];
    [layerInstr setTransform:xform atTime:kCMTimeZero];

    AVMutableVideoCompositionInstruction *instr = [AVMutableVideoCompositionInstruction videoCompositionInstruction];
    instr.timeRange = range;
    instr.layerInstructions = @[layerInstr];

    AVMutableVideoComposition *vComp = [AVMutableVideoComposition videoComposition];
    vComp.renderSize = target;
    vComp.frameDuration = CMTimeMake(1, 30);
    vComp.instructions = @[instr];

    [[NSFileManager defaultManager] removeItemAtURL:dstURL error:nil];
    AVAssetExportSession *exporter = [[AVAssetExportSession alloc] initWithAsset:comp
                                                                      presetName:AVAssetExportPresetHighestQuality];
    exporter.outputURL = dstURL;
    exporter.outputFileType = AVFileTypeMPEG4;
    exporter.videoComposition = vComp;
    exporter.shouldOptimizeForNetworkUse = YES;

    [exporter exportAsynchronouslyWithCompletionHandler:^{
        [[NSFileManager defaultManager] removeItemAtURL:srcURL error:nil];
        if (exporter.status == AVAssetExportSessionStatusCompleted) {
            completion(dstURL);
        } else {
            completion(nil);
        }
    }];
}

#pragma mark - YWAnimatedArtworkManager

@interface YWAnimatedArtworkManager ()
@property (nonatomic, strong) NSLock *lock;
@property (nonatomic, strong) NSURLSession *downloadSession;

@property (nonatomic, copy, nullable) NSString *activeTrackId;
@property (nonatomic, copy, nullable) NSString *activeTitle;
@property (nonatomic, copy, nullable) NSString *activeVideoURL;
@property (nonatomic, strong, nullable) UIImage *activeStaticImage;

@property (nonatomic, copy, nullable) NSString *cachedAnimatedKey;
@property (nonatomic, strong, nullable) id cachedAnimatedArtwork;
@property (nonatomic, assign) NSUInteger artworkGeneration;
@property (nonatomic, assign) uint64_t activeArtworkFingerprint;
@property (nonatomic, assign) uint64_t previousTrackArtworkFingerprint;
@property (nonatomic, assign) CFTimeInterval activeTrackChangedAt;
@property (nonatomic, assign) BOOL staleCoverRefreshScheduled;
@end

@implementation YWAnimatedArtworkManager

+ (instancetype)shared {
    static YWAnimatedArtworkManager *instance = nil;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        instance = [[self alloc] init];
    });
    return instance;
}

- (instancetype)init {
    self = [super init];
    if (self) {
        _lock = [[NSLock alloc] init];

        // Keep under iOS's 30-second videoAssetFileURLRequestHandler timeout
        NSURLSessionConfiguration *dlCfg = [NSURLSessionConfiguration defaultSessionConfiguration];
        dlCfg.timeoutIntervalForRequest = 20.0;
        dlCfg.timeoutIntervalForResource = 25.0;
        _downloadSession = [NSURLSession sessionWithConfiguration:dlCfg];
    }
    return self;
}

- (void)requestRefreshOnMainThread {
    dispatch_async(dispatch_get_main_queue(), ^{
        void (^cb)(void) = self.onRequestRefresh;
        if (cb) {
            cb();
        }
    });
}

- (void)downloadVideoFromURLString:(NSString *)urlString
                           cacheId:(NSString *)cacheId
                        completion:(void (^)(NSURL * _Nullable localFileURL))completion {
    if (!completion) return;
    NSURL *remoteURL = [NSURL URLWithString:urlString];
    if (!remoteURL) {
        completion(nil);
        return;
    }

    NSString *fileName = [NSString stringWithFormat:@"yw_anim_%@.mp4", YWSanitizeFileComponent(cacheId)];
    NSString *localPath = [NSTemporaryDirectory() stringByAppendingPathComponent:fileName];
    NSURL *localURL = [NSURL fileURLWithPath:localPath];

    NSFileManager *fm = [NSFileManager defaultManager];
    NSDictionary *attrs = [fm attributesOfItemAtPath:localPath error:nil];
    if (attrs && [attrs fileSize] > 0) {
        if (YWVerifyVideoMP4Playable(localURL)) {
            completion(localURL);
            return;
        }
        [fm removeItemAtPath:localPath error:nil];
    }

    NSMutableURLRequest *req = [NSMutableURLRequest requestWithURL:remoteURL];
    req.HTTPMethod = @"GET";
    req.timeoutInterval = 25.0;

    NSURLSessionDownloadTask *task = [self.downloadSession downloadTaskWithRequest:req
                                                                 completionHandler:^(NSURL *location, NSURLResponse *response, NSError *error) {
        if (error || !location) {
            completion(nil);
            return;
        }
        if ([response isKindOfClass:[NSHTTPURLResponse class]]) {
            NSInteger code = [(NSHTTPURLResponse *)response statusCode];
            if (code < 200 || code >= 300) {
                completion(nil);
                return;
            }
        }

        NSFileManager *fileMgr = [NSFileManager defaultManager];
        NSDictionary *existingAttrs = [fileMgr attributesOfItemAtPath:localPath error:nil];
        if (existingAttrs && [existingAttrs fileSize] > 0 && YWVerifyVideoMP4Playable(localURL)) {
            completion(localURL);
            return;
        }

        NSError *moveErr = nil;
        NSString *uniqueTag = [NSUUID UUID].UUIDString;
        NSString *rawPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                             [NSString stringWithFormat:@"yw_anim_%@_raw_%@.mp4", YWSanitizeFileComponent(cacheId), uniqueTag]];
        NSURL *rawURL = [NSURL fileURLWithPath:rawPath];
        [fileMgr removeItemAtURL:rawURL error:nil];
        if (![fileMgr moveItemAtURL:location toURL:rawURL error:&moveErr]) {
            NSDictionary *raceAttrs = [fileMgr attributesOfItemAtPath:localPath error:nil];
            if (raceAttrs && [raceAttrs fileSize] > 0 && YWVerifyVideoMP4Playable(localURL)) {
                completion(localURL);
            } else {
                completion(nil);
            }
            return;
        }

        NSString *tmpExportPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                   [NSString stringWithFormat:@"yw_anim_%@_tmp_%@.mp4", YWSanitizeFileComponent(cacheId), uniqueTag]];
        NSURL *tmpExportURL = [NSURL fileURLWithPath:tmpExportPath];
        YWExportTo3x4MP4(rawURL, tmpExportURL, ^(NSURL * _Nullable exportedURL) {
            NSFileManager *mgr = [NSFileManager defaultManager];
            if (!exportedURL || !YWVerifyVideoMP4Playable(exportedURL)) {
                if (exportedURL) {
                    [mgr removeItemAtURL:exportedURL error:nil];
                }
                completion(nil);
                return;
            }
            [mgr removeItemAtURL:localURL error:nil];
            NSError *replaceErr = nil;
            if ([mgr moveItemAtURL:exportedURL toURL:localURL error:&replaceErr]) {
                completion(localURL);
            } else {
                [mgr removeItemAtURL:exportedURL error:nil];
                NSDictionary *raceAttrs = [mgr attributesOfItemAtPath:localPath error:nil];
                if (raceAttrs && [raceAttrs fileSize] > 0 && YWVerifyVideoMP4Playable(localURL)) {
                    completion(localURL);
                } else {
                    completion(nil);
                }
            }
        });
    }];
    [task resume];
}

- (NSDictionary<NSString *, id> *)nowPlayingInfoWithAnimatedArtwork:(NSDictionary<NSString *, id> *)nowPlayingInfo
                                                            trackId:(NSString *)trackId
                                                           videoURL:(nullable NSString *)videoURL
                                                      videoResolved:(BOOL)videoResolved
                                                   staticCoverImage:(nullable UIImage *)staticCoverImage {
    if (!YWEnsureAnimatedArtworkRuntime()) {
        return nowPlayingInfo;
    }

    NSMutableDictionary<NSString *, id> *mutableInfo = [nowPlayingInfo mutableCopy];
    if (gKey3x4AnimatedArtwork.length > 0) {
        [mutableInfo removeObjectForKey:gKey3x4AnimatedArtwork];
    }
    if (gKey1x1AnimatedArtwork.length > 0) {
        [mutableInfo removeObjectForKey:gKey1x1AnimatedArtwork];
    }

    NSString *normalizedTrackId = YWNormalizeTrackId(trackId);
    if (normalizedTrackId.length == 0 || gKey3x4AnimatedArtwork.length == 0) {
        return mutableInfo;
    }

    NSString *title = [nowPlayingInfo[MPMediaItemPropertyTitle] isKindOfClass:[NSString class]]
        ? nowPlayingInfo[MPMediaItemPropertyTitle] : nil;

    uint64_t currentArtHash = YWImageFingerprint(staticCoverImage);
    NSString *normalizedVideo = YWNormalizeHTTPURL(videoURL);
    NSString *effectiveVideoURL = normalizedVideo.length > 0 ? normalizedVideo : @"static://";

    uint64_t prevArtHash = 0;
    CFTimeInterval trackChangedAt = 0.0;

    [self.lock lock];
    BOOL idChanged = ![normalizedTrackId isEqualToString:self.activeTrackId ?: @""];
    BOOL titleChanged = (title.length > 0 && self.activeTitle.length > 0 && ![title isEqualToString:self.activeTitle]);
    BOOL trackChanged = idChanged || titleChanged;
    if (trackChanged) {
        if (self.activeArtworkFingerprint != 0) {
            self.previousTrackArtworkFingerprint = self.activeArtworkFingerprint;
        }
        self.activeTrackChangedAt = CACurrentMediaTime();
        self.staleCoverRefreshScheduled = NO;
        self.activeTrackId = normalizedTrackId;
        self.activeTitle = title;
        self.activeStaticImage = staticCoverImage;
        self.activeArtworkFingerprint = currentArtHash;
        self.activeVideoURL = videoResolved ? effectiveVideoURL : nil;
        self.cachedAnimatedKey = nil;
        self.cachedAnimatedArtwork = nil;
    } else {
        if (title.length > 0 && self.activeTitle.length == 0) {
            self.activeTitle = title;
        }
        if (staticCoverImage) {
            self.activeStaticImage = staticCoverImage;
            if (currentArtHash != 0 && currentArtHash != self.activeArtworkFingerprint) {
                self.activeArtworkFingerprint = currentArtHash;
                self.cachedAnimatedKey = nil;
                self.cachedAnimatedArtwork = nil;
            }
        }
        if (videoResolved) {
            if (![effectiveVideoURL isEqualToString:self.activeVideoURL ?: @""]) {
                self.activeVideoURL = effectiveVideoURL;
                self.cachedAnimatedKey = nil;
                self.cachedAnimatedArtwork = nil;
            }
        }
    }
    prevArtHash = self.previousTrackArtworkFingerprint;
    trackChangedAt = self.activeTrackChangedAt;
    [self.lock unlock];

    if (!videoResolved) {
        return mutableInfo;
    }

    BOOL isStaticEntry = [effectiveVideoURL isEqualToString:@"static://"];
    if (isStaticEntry) {
        if (currentArtHash == 0) {
            return mutableInfo;
        }
        if (prevArtHash != 0 && currentArtHash == prevArtHash) {
            CFTimeInterval elapsed = CACurrentMediaTime() - trackChangedAt;
            if (elapsed < 1.2) {
                BOOL shouldSchedule = NO;
                [self.lock lock];
                if ([self.activeTrackId isEqualToString:normalizedTrackId] && !self.staleCoverRefreshScheduled) {
                    self.staleCoverRefreshScheduled = YES;
                    shouldSchedule = YES;
                }
                [self.lock unlock];
                if (shouldSchedule) {
                    __weak YWAnimatedArtworkManager *weakSelf = self;
                    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(1.3 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
                        [weakSelf requestRefreshOnMainThread];
                    });
                }
                return mutableInfo;
            }
        }
    }

    uint64_t keyHash = YWFNV1a64String(normalizedTrackId);
    uint64_t urlHash = YWFNV1a64String(effectiveVideoURL);
    NSString *cacheId = isStaticEntry
        ? [NSString stringWithFormat:@"%@_%llx_%llx", YWSanitizeFileComponent(normalizedTrackId), keyHash, currentArtHash]
        : [NSString stringWithFormat:@"%@_%llx_%llx", YWSanitizeFileComponent(normalizedTrackId), keyHash, urlHash];

    id animatedArtwork = nil;
    NSString *artworkID = nil;
    [self.lock lock];
    NSUInteger gen = self.artworkGeneration;
    artworkID = gen > 0
        ? [NSString stringWithFormat:@"yw-%@-g%lu", cacheId, (unsigned long)gen]
        : [NSString stringWithFormat:@"yw-%@", cacheId];
    if ([self.cachedAnimatedKey isEqualToString:artworkID] && self.cachedAnimatedArtwork) {
        animatedArtwork = self.cachedAnimatedArtwork;
    }
    [self.lock unlock];

    if (!animatedArtwork) {
        __weak YWAnimatedArtworkManager *weakSelf = self;
        NSString *capturedTrackId = [normalizedTrackId copy];
        NSString *capturedTitle = [title copy];
        NSString *capturedVideoURL = [effectiveVideoURL copy];
        UIImage *capturedStaticImage = staticCoverImage;
        uint64_t capturedArtHash = currentArtHash;

        BOOL (^isTrackStillActiveLocked)(YWAnimatedArtworkManager *) = ^BOOL(YWAnimatedArtworkManager *mgr) {
            if (![mgr.activeTrackId isEqualToString:capturedTrackId]) {
                return NO;
            }
            if (capturedTitle.length > 0 && mgr.activeTitle.length > 0 &&
                ![mgr.activeTitle isEqualToString:capturedTitle]) {
                return NO;
            }
            return YES;
        };

        void (^previewHandler)(CGSize, void (^)(UIImage * _Nullable)) = ^(CGSize size, void (^completion)(UIImage * _Nullable)) {
            (void)size;
            if (!completion) return;
            __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
            UIImage *raw = capturedStaticImage;
            if (strongSelf) {
                [strongSelf.lock lock];
                BOOL stillActive = isTrackStillActiveLocked(strongSelf) &&
                    (!isStaticEntry ||
                     strongSelf.activeArtworkFingerprint == 0 ||
                     strongSelf.activeArtworkFingerprint == capturedArtHash);
                if (stillActive && strongSelf.activeStaticImage) {
                    raw = strongSelf.activeStaticImage;
                }
                [strongSelf.lock unlock];
                if (!stillActive) {
                    [strongSelf requestRefreshOnMainThread];
                    completion(nil);
                    return;
                }
            }
            if (isStaticEntry && capturedArtHash != 0 && YWImageFingerprint(raw) != capturedArtHash) {
                if (strongSelf) {
                    [strongSelf requestRefreshOnMainThread];
                }
                completion(nil);
                return;
            }
            completion(YWCropImageTo3x4(raw));
        };

        void (^videoHandler)(CGSize, void (^)(NSURL * _Nullable)) = ^(CGSize size, void (^completion)(NSURL * _Nullable)) {
            (void)size;
            if (!completion) return;
            if (isStaticEntry) {
                NSString *path = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                  [NSString stringWithFormat:@"yw_anim_%@.mp4", YWSanitizeFileComponent(cacheId)]];
                NSURL *localURL = [NSURL fileURLWithPath:path];
                dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                    __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
                    UIImage *raw = capturedStaticImage;
                    if (strongSelf) {
                        [strongSelf.lock lock];
                        BOOL stillMatches = isTrackStillActiveLocked(strongSelf) &&
                            [strongSelf.activeVideoURL isEqualToString:@"static://"] &&
                            (strongSelf.activeArtworkFingerprint == 0 || strongSelf.activeArtworkFingerprint == capturedArtHash);
                        if (stillMatches && strongSelf.activeStaticImage) {
                            raw = strongSelf.activeStaticImage;
                        }
                        [strongSelf.lock unlock];
                        if (!stillMatches) {
                            [strongSelf requestRefreshOnMainThread];
                            completion(nil);
                            return;
                        }
                    }
                    if (capturedArtHash != 0 && YWImageFingerprint(raw) != capturedArtHash) {
                        if (strongSelf) {
                            [strongSelf requestRefreshOnMainThread];
                        }
                        completion(nil);
                        return;
                    }
                    UIImage *cropped = YWCropImageTo3x4(raw);
                    if (!cropped) {
                        completion(nil);
                        return;
                    }
                    if ([[NSFileManager defaultManager] fileExistsAtPath:path]) {
                        if (YWVerifyStaticMP4MatchesImage(localURL, cropped)) {
                            if (strongSelf) {
                                [strongSelf.lock lock];
                                BOOL stillMatchesCached = isTrackStillActiveLocked(strongSelf) &&
                                    [strongSelf.activeVideoURL isEqualToString:@"static://"] &&
                                    (strongSelf.activeArtworkFingerprint == 0 || strongSelf.activeArtworkFingerprint == capturedArtHash);
                                [strongSelf.lock unlock];
                                if (!stillMatchesCached) {
                                    [strongSelf requestRefreshOnMainThread];
                                    completion(nil);
                                    return;
                                }
                            }
                            completion(localURL);
                            return;
                        }
                        [[NSFileManager defaultManager] removeItemAtPath:path error:nil];
                    }
                    NSString *tmpPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                         [NSString stringWithFormat:@"yw_anim_%@_tmp_%@.mp4", YWSanitizeFileComponent(cacheId), [NSUUID UUID].UUIDString]];
                    NSURL *tmpURL = [NSURL fileURLWithPath:tmpPath];
                    YWBuildStatic3x4MP4(cropped, tmpURL, ^(NSURL * _Nullable builtURL) {
                        NSFileManager *mgr = [NSFileManager defaultManager];
                        if (!builtURL || !YWVerifyStaticMP4MatchesImage(builtURL, cropped)) {
                            if (builtURL) {
                                [mgr removeItemAtURL:builtURL error:nil];
                            }
                            completion(nil);
                            return;
                        }
                        if (strongSelf) {
                            [strongSelf.lock lock];
                            BOOL stillMatchesAfterBuild = isTrackStillActiveLocked(strongSelf) &&
                                [strongSelf.activeVideoURL isEqualToString:@"static://"] &&
                                (strongSelf.activeArtworkFingerprint == 0 || strongSelf.activeArtworkFingerprint == capturedArtHash);
                            [strongSelf.lock unlock];
                            if (!stillMatchesAfterBuild) {
                                [mgr removeItemAtURL:builtURL error:nil];
                                [strongSelf requestRefreshOnMainThread];
                                completion(nil);
                                return;
                            }
                        }
                        [mgr removeItemAtURL:localURL error:nil];
                        NSError *moveErr = nil;
                        if ([mgr moveItemAtURL:builtURL toURL:localURL error:&moveErr]) {
                            completion(localURL);
                        } else {
                            [mgr removeItemAtURL:builtURL error:nil];
                            if ([mgr fileExistsAtPath:path] && YWVerifyStaticMP4MatchesImage(localURL, cropped)) {
                                completion(localURL);
                            } else {
                                completion(nil);
                            }
                        }
                    });
                });
                return;
            }

            __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
            if (!strongSelf) {
                completion(nil);
                return;
            }
            [strongSelf.lock lock];
            BOOL stillMatchesBeforeDownload = isTrackStillActiveLocked(strongSelf) &&
                [strongSelf.activeVideoURL isEqualToString:capturedVideoURL];
            [strongSelf.lock unlock];
            if (!stillMatchesBeforeDownload) {
                [strongSelf requestRefreshOnMainThread];
                completion(nil);
                return;
            }
            [strongSelf downloadVideoFromURLString:capturedVideoURL cacheId:cacheId completion:^(NSURL * _Nullable localURL) {
                if (!localURL || !YWVerifyVideoMP4Playable(localURL)) {
                    if (localURL) {
                        [[NSFileManager defaultManager] removeItemAtURL:localURL error:nil];
                    }
                    completion(nil);
                    return;
                }
                [strongSelf.lock lock];
                BOOL stillMatches = isTrackStillActiveLocked(strongSelf) &&
                    [strongSelf.activeVideoURL isEqualToString:capturedVideoURL];
                [strongSelf.lock unlock];
                if (!stillMatches) {
                    [strongSelf requestRefreshOnMainThread];
                    completion(nil);
                    return;
                }
                completion(localURL);
            }];
        };

        animatedArtwork = [(id<YWMediaItemAnimatedArtworkProto>)[gAnimatedArtworkClass alloc]
                           initWithArtworkID:artworkID
                           previewImageRequestHandler:previewHandler
                           videoAssetFileURLRequestHandler:videoHandler];

        if (animatedArtwork) {
            [self.lock lock];
            if ([self.activeTrackId isEqualToString:normalizedTrackId]) {
                self.cachedAnimatedKey = artworkID;
                self.cachedAnimatedArtwork = animatedArtwork;
            }
            [self.lock unlock];
        }
    }

    if (animatedArtwork && gKey3x4AnimatedArtwork.length > 0) {
        mutableInfo[gKey3x4AnimatedArtwork] = animatedArtwork;
    }
    return mutableInfo;
}

- (void)clearActiveState {
    [self.lock lock];
    self.activeTrackId = nil;
    self.activeTitle = nil;
    self.activeVideoURL = nil;
    self.activeStaticImage = nil;
    self.cachedAnimatedKey = nil;
    self.cachedAnimatedArtwork = nil;
    self.activeArtworkFingerprint = 0;
    self.staleCoverRefreshScheduled = NO;
    [self.lock unlock];
}

- (NSUInteger)clearCache {
    [self.lock lock];
    self.cachedAnimatedKey = nil;
    self.cachedAnimatedArtwork = nil;
    self.previousTrackArtworkFingerprint = 0;
    self.artworkGeneration++;
    [self.lock unlock];

    NSUInteger removed = 0;
    NSString *tmpDir = NSTemporaryDirectory();
    NSFileManager *fm = [NSFileManager defaultManager];
    NSArray<NSString *> *files = [fm contentsOfDirectoryAtPath:tmpDir error:nil];
    for (NSString *fname in files) {
        if ([fname hasPrefix:@"yw_anim_"] && [fname hasSuffix:@".mp4"]) {
            NSString *full = [tmpDir stringByAppendingPathComponent:fname];
            if ([fm removeItemAtPath:full error:nil]) {
                removed++;
            }
        }
    }
    [self requestRefreshOnMainThread];
    return removed;
}

@end
