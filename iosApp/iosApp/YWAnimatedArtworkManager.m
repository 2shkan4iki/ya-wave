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

static NSString * const YWCacheDirectoryName = @"ya-wave-animated-artwork";
static NSString * const YWVideoURLMapFilename = @"video_url_map.plist";
static NSString * const YWCacheVersionPrefix = @"v1_";
static const NSUInteger YWVideoURLMapMaxEntries = 200;
static const uint64_t YWMaxCacheBytes = 100ULL * 1024ULL * 1024ULL;
static const uint64_t YWPruneTargetBytes = 80ULL * 1024ULL * 1024ULL;
static const NSTimeInterval YWStaleTempFileAgeSec = 5.0 * 60.0;

static NSURL *YWAnimatedArtworkCacheDirectoryURL(void) {
    static NSURL *cachedDirURL = nil;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        NSArray<NSURL *> *dirs = [[NSFileManager defaultManager] URLsForDirectory:NSCachesDirectory
                                                                      inDomains:NSUserDomainMask];
        NSURL *cachesRoot = dirs.firstObject;
        if (!cachesRoot) {
            cachesRoot = [NSURL fileURLWithPath:NSTemporaryDirectory() isDirectory:YES];
        }
        cachedDirURL = [cachesRoot URLByAppendingPathComponent:YWCacheDirectoryName isDirectory:YES];
    });
    return cachedDirURL;
}

static BOOL YWEnsureCacheDirectoryExists(NSURL *dirURL) {
    if (!dirURL) return NO;
    NSFileManager *fm = [NSFileManager defaultManager];
    BOOL isDir = NO;
    if ([fm fileExistsAtPath:dirURL.path isDirectory:&isDir] && isDir) {
        return YES;
    }
    NSError *err = nil;
    if (![fm createDirectoryAtURL:dirURL withIntermediateDirectories:YES attributes:nil error:&err]) {
        return NO;
    }
    [dirURL setResourceValue:@YES forKey:NSURLIsExcludedFromBackupKey error:nil];
    return YES;
}

static BOOL YWFileExistsNonEmpty(NSURL * _Nullable fileURL) {
    if (!fileURL || !fileURL.isFileURL) return NO;
    NSDictionary<NSFileAttributeKey, id> *attrs =
        [[NSFileManager defaultManager] attributesOfItemAtPath:fileURL.path error:nil];
    return (attrs != nil && [attrs fileSize] > 0);
}

static BOOL YWAtomicCommitFile(NSURL *srcURL, NSURL *dstURL, NSURL *cacheDirURL) {
    if (!srcURL || !dstURL || !cacheDirURL) return NO;
    if (!YWEnsureCacheDirectoryExists(cacheDirURL)) return NO;
    NSFileManager *fm = [NSFileManager defaultManager];
    if ([fm fileExistsAtPath:dstURL.path]) {
        NSError *replaceErr = nil;
        NSURL *resultingURL = nil;
        if ([fm replaceItemAtURL:dstURL
                   withItemAtURL:srcURL
                  backupItemName:nil
                         options:NSFileManagerItemReplacementUsingNewMetadataOnly
                resultingItemURL:&resultingURL
                           error:&replaceErr]) {
            return YES;
        }
        [fm removeItemAtURL:dstURL error:nil];
    }
    NSError *moveErr = nil;
    return [fm moveItemAtURL:srcURL toURL:dstURL error:&moveErr];
}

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

static NSString * _Nullable YWCanonicalVideoURLString(NSString * _Nullable urlString) {
    NSString *normalized = YWNormalizeHTTPURL(urlString);
    if (normalized.length == 0) return nil;
    NSURLComponents *components = [NSURLComponents componentsWithString:normalized];
    if (!components || components.host.length == 0) return normalized;
    components.scheme = components.scheme.lowercaseString;
    components.host = components.host.lowercaseString;
    components.query = nil;
    components.fragment = nil;
    NSString *result = components.string;
    return result.length > 0 ? result : normalized;
}

static NSString *YWVideoCacheFilename(NSString *normalizedTrackId, uint64_t trackHash, uint64_t urlHash) {
    return [NSString stringWithFormat:@"%@vid_%@_%llx_%llx.mp4",
            YWCacheVersionPrefix,
            YWSanitizeFileComponent(normalizedTrackId),
            (unsigned long long)trackHash,
            (unsigned long long)urlHash];
}

static NSString *YWStaticCacheFilename(NSString *normalizedTrackId, uint64_t trackHash, uint64_t artHash) {
    return [NSString stringWithFormat:@"%@static_%@_%llx_%llx.mp4",
            YWCacheVersionPrefix,
            YWSanitizeFileComponent(normalizedTrackId),
            (unsigned long long)trackHash,
            (unsigned long long)artHash];
}

static BOOL YWIsSafeCachedVideoFilename(NSString * _Nullable filename) {
    if (filename.length == 0) return NO;
    if (![filename hasPrefix:[YWCacheVersionPrefix stringByAppendingString:@"vid_"]] ||
        ![filename hasSuffix:@".mp4"]) {
        return NO;
    }
    if ([filename containsString:@"/"] || [filename containsString:@"\\"] || [filename containsString:@".."]) {
        return NO;
    }
    return YES;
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
@property (nonatomic, strong) dispatch_queue_t cacheQueue;
@property (nonatomic, strong) NSURLSession *downloadSession;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSMutableArray<void (^)(NSURL * _Nullable)> *> *inFlightCompletions;
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSString *> *videoURLMap;
@property (nonatomic, assign) BOOL videoURLMapLoaded;

@property (nonatomic, copy, nullable) NSString *activeTrackId;
@property (nonatomic, copy, nullable) NSString *activeTitle;
@property (nonatomic, copy, nullable) NSString *activeVideoURL;
@property (nonatomic, copy, nullable) NSString *activeCacheFilename;
@property (nonatomic, strong, nullable) UIImage *activeStaticImage;

@property (nonatomic, copy, nullable) NSString *cachedAnimatedKey;
@property (nonatomic, strong, nullable) id cachedAnimatedArtwork;
@property (nonatomic, assign) NSUInteger artworkGeneration;
@property (nonatomic, assign) uint64_t activeArtworkFingerprint;
@property (nonatomic, assign) uint64_t previousTrackArtworkFingerprint;
@property (nonatomic, assign) CFTimeInterval activeTrackChangedAt;
@property (nonatomic, assign) BOOL staleCoverRefreshScheduled;

@property (nonatomic, assign) NSUInteger resolveRequestGen;
@property (nonatomic, copy, nullable) NSString *resolvedTrackId;
@property (nonatomic, copy, nullable) NSString *resolvedTitle;
@property (nonatomic, copy, nullable) NSString *resolvedNormalizedVideoURL;
@property (nonatomic, assign) BOOL resolvedVideoResolved;
@property (nonatomic, weak, nullable) UIImage *resolvedStaticImage;
@property (nonatomic, assign) BOOL resolvedHasStaticImage;
@property (nonatomic, strong, nullable) id resolvedAnimatedArtwork;
@property (nonatomic, assign) NSUInteger resolvedArtworkGeneration;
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
        _cacheQueue = dispatch_queue_create("com.yawave.animated-artwork.cache", DISPATCH_QUEUE_SERIAL);
        _inFlightCompletions = [NSMutableDictionary dictionary];
        _videoURLMap = [NSMutableDictionary dictionary];

        // Keep under iOS's 30-second videoAssetFileURLRequestHandler timeout
        NSURLSessionConfiguration *dlCfg = [NSURLSessionConfiguration defaultSessionConfiguration];
        dlCfg.timeoutIntervalForRequest = 20.0;
        dlCfg.timeoutIntervalForResource = 25.0;
        _downloadSession = [NSURLSession sessionWithConfiguration:dlCfg];

        __weak YWAnimatedArtworkManager *weakSelf = self;
        dispatch_async(_cacheQueue, ^{
            __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
            if (!strongSelf) return;
            [strongSelf sweepStaleTempFilesOnCacheQueue];
            [strongSelf evictCacheIfNeededOnCacheQueue];
        });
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

- (void)ensureVideoURLMapLoadedLocked {
    if (self.videoURLMapLoaded) return;
    self.videoURLMapLoaded = YES;
    NSURL *mapURL = [YWAnimatedArtworkCacheDirectoryURL() URLByAppendingPathComponent:YWVideoURLMapFilename];
    NSDictionary *raw = [NSDictionary dictionaryWithContentsOfURL:mapURL];
    if ([raw isKindOfClass:[NSDictionary class]]) {
        [raw enumerateKeysAndObjectsUsingBlock:^(id key, id obj, BOOL *stop) {
            (void)stop;
            if ([key isKindOfClass:[NSString class]] &&
                [obj isKindOfClass:[NSString class]] &&
                YWIsSafeCachedVideoFilename((NSString *)obj)) {
                self.videoURLMap[(NSString *)key] = (NSString *)obj;
            }
        }];
    }
}

- (nullable NSString *)cachedVideoFilenameForTrackIdLocked:(NSString *)trackId {
    if (trackId.length == 0) return nil;
    [self ensureVideoURLMapLoadedLocked];
    NSString *fname = self.videoURLMap[trackId];
    return YWIsSafeCachedVideoFilename(fname) ? fname : nil;
}

- (void)writeVideoURLMapSnapshotOnCacheQueue:(NSDictionary<NSString *, NSString *> *)snapshot {
    NSURL *dirURL = YWAnimatedArtworkCacheDirectoryURL();
    if (!YWEnsureCacheDirectoryExists(dirURL)) return;
    NSURL *mapURL = [dirURL URLByAppendingPathComponent:YWVideoURLMapFilename];
    [snapshot writeToURL:mapURL atomically:YES];
}

- (void)recordVideoMappingForTrackId:(NSString *)trackId filename:(NSString *)filename {
    if (trackId.length == 0 || !YWIsSafeCachedVideoFilename(filename)) return;
    NSDictionary<NSString *, NSString *> *snapshot = nil;
    [self.lock lock];
    [self ensureVideoURLMapLoadedLocked];
    if (![self.videoURLMap[trackId] isEqualToString:filename]) {
        self.videoURLMap[trackId] = filename;
        snapshot = [self.videoURLMap copy];
    }
    [self.lock unlock];
    if (snapshot) {
        dispatch_async(self.cacheQueue, ^{
            [self writeVideoURLMapSnapshotOnCacheQueue:snapshot];
        });
    }
}

- (void)touchCacheFileAsync:(NSURL *)fileURL {
    if (!fileURL) return;
    dispatch_async(self.cacheQueue, ^{
        [[NSFileManager defaultManager] setAttributes:@{NSFileModificationDate: [NSDate date]}
                                         ofItemAtPath:fileURL.path
                                                error:nil];
    });
}

- (void)sweepStaleTempFilesOnCacheQueue {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSURL *tmpDirURL = [NSURL fileURLWithPath:NSTemporaryDirectory() isDirectory:YES];
    NSArray<NSURLResourceKey> *keys = @[NSURLContentModificationDateKey, NSURLIsRegularFileKey];
    NSArray<NSURL *> *urls = [fm contentsOfDirectoryAtURL:tmpDirURL
                               includingPropertiesForKeys:keys
                                                  options:NSDirectoryEnumerationSkipsHiddenFiles
                                                    error:nil];
    NSDate *cutoff = [NSDate dateWithTimeIntervalSinceNow:-YWStaleTempFileAgeSec];
    for (NSURL *url in urls) {
        NSString *name = url.lastPathComponent;
        if (![name hasPrefix:@"yw_anim_"]) continue;
        NSNumber *isReg = nil;
        [url getResourceValue:&isReg forKey:NSURLIsRegularFileKey error:nil];
        if (!isReg.boolValue) continue;
        NSDate *modDate = nil;
        [url getResourceValue:&modDate forKey:NSURLContentModificationDateKey error:nil];
        if (!modDate || [modDate compare:cutoff] == NSOrderedAscending) {
            [fm removeItemAtURL:url error:nil];
        }
    }
}

- (void)evictCacheIfNeededOnCacheQueue {
    NSURL *dirURL = YWAnimatedArtworkCacheDirectoryURL();
    NSFileManager *fm = [NSFileManager defaultManager];
    NSArray<NSURLResourceKey> *keys = @[
        NSURLIsRegularFileKey,
        NSURLFileSizeKey,
        NSURLContentModificationDateKey,
    ];
    NSArray<NSURL *> *urls = [fm contentsOfDirectoryAtURL:dirURL
                               includingPropertiesForKeys:keys
                                                  options:NSDirectoryEnumerationSkipsHiddenFiles
                                                    error:nil];
    if (urls.count == 0) return;

    NSString *protectedFilename = nil;
    NSString *activeTrackId = nil;
    [self.lock lock];
    protectedFilename = self.activeCacheFilename;
    activeTrackId = self.activeTrackId;
    [self.lock unlock];

    NSMutableArray<NSDictionary *> *entries = [NSMutableArray array];
    NSMutableSet<NSString *> *presentFiles = [NSMutableSet set];
    uint64_t totalBytes = 0;

    for (NSURL *url in urls) {
        NSString *name = url.lastPathComponent;
        if (![name hasSuffix:@".mp4"]) continue;
        NSNumber *isReg = nil;
        [url getResourceValue:&isReg forKey:NSURLIsRegularFileKey error:nil];
        if (!isReg.boolValue) continue;

        NSNumber *sizeNum = nil;
        NSDate *modDate = nil;
        [url getResourceValue:&sizeNum forKey:NSURLFileSizeKey error:nil];
        [url getResourceValue:&modDate forKey:NSURLContentModificationDateKey error:nil];
        uint64_t fileSize = sizeNum.unsignedLongLongValue;
        totalBytes += fileSize;
        [presentFiles addObject:name];
        [entries addObject:@{
            @"url": url,
            @"name": name,
            @"size": @(fileSize),
            @"date": modDate ?: [NSDate distantPast],
        }];
    }

    BOOL removedAny = NO;
    if (totalBytes > YWMaxCacheBytes) {
        [entries sortUsingComparator:^NSComparisonResult(NSDictionary *a, NSDictionary *b) {
            return [a[@"date"] compare:b[@"date"]];
        }];
        for (NSDictionary *entry in entries) {
            if (totalBytes <= YWPruneTargetBytes) break;
            NSString *name = entry[@"name"];
            if (protectedFilename.length > 0 && [name isEqualToString:protectedFilename]) {
                continue;
            }
            NSURL *url = entry[@"url"];
            uint64_t fileSize = [entry[@"size"] unsignedLongLongValue];
            if ([fm removeItemAtURL:url error:nil]) {
                [presentFiles removeObject:name];
                totalBytes = (fileSize <= totalBytes) ? (totalBytes - fileSize) : 0;
                removedAny = YES;
            }
        }
    }

    BOOL mapDirty = NO;
    NSDictionary<NSString *, NSString *> *mapSnapshot = nil;
    [self.lock lock];
    [self ensureVideoURLMapLoadedLocked];
    if (self.videoURLMap.count > 0) {
        NSMutableArray<NSString *> *staleKeys = [NSMutableArray array];
        [self.videoURLMap enumerateKeysAndObjectsUsingBlock:^(NSString *tid, NSString *fname, BOOL *stop) {
            (void)stop;
            if (![presentFiles containsObject:fname]) {
                [staleKeys addObject:tid];
            }
        }];
        if (staleKeys.count > 0) {
            [self.videoURLMap removeObjectsForKeys:staleKeys];
            mapDirty = YES;
        }
        if (self.videoURLMap.count > YWVideoURLMapMaxEntries) {
            NSMutableDictionary<NSString *, NSDate *> *dateByName = [NSMutableDictionary dictionaryWithCapacity:entries.count];
            for (NSDictionary *entry in entries) {
                dateByName[entry[@"name"]] = entry[@"date"];
            }
            NSMutableArray<NSString *> *keysSorted = [[self.videoURLMap allKeys] mutableCopy];
            [keysSorted sortUsingComparator:^NSComparisonResult(NSString *t1, NSString *t2) {
                NSDate *d1 = dateByName[self.videoURLMap[t1]] ?: [NSDate distantPast];
                NSDate *d2 = dateByName[self.videoURLMap[t2]] ?: [NSDate distantPast];
                return [d1 compare:d2];
            }];
            NSUInteger excess = self.videoURLMap.count - YWVideoURLMapMaxEntries;
            for (NSString *tid in keysSorted) {
                if (excess == 0) break;
                if (activeTrackId.length > 0 && [tid isEqualToString:activeTrackId]) continue;
                [self.videoURLMap removeObjectForKey:tid];
                excess--;
                mapDirty = YES;
            }
        }
        if (mapDirty || removedAny) {
            mapSnapshot = [self.videoURLMap copy];
        }
    }
    [self.lock unlock];

    if (mapDirty && mapSnapshot) {
        [self writeVideoURLMapSnapshotOnCacheQueue:mapSnapshot];
    }
}

- (BOOL)registerInFlightKeyOnCacheQueue:(NSString *)key
                             completion:(void (^)(NSURL * _Nullable))completion {
    NSMutableArray<void (^)(NSURL * _Nullable)> *waiters = self.inFlightCompletions[key];
    if (waiters) {
        [waiters addObject:[completion copy]];
        return NO;
    }
    self.inFlightCompletions[key] = [NSMutableArray arrayWithObject:[completion copy]];
    return YES;
}

- (void)finishInFlightKeyOnCacheQueue:(NSString *)key resultURL:(NSURL * _Nullable)resultURL {
    NSArray<void (^)(NSURL * _Nullable)> *waiters = [self.inFlightCompletions[key] copy];
    [self.inFlightCompletions removeObjectForKey:key];
    if (waiters.count == 0) return;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
        for (void (^cb)(NSURL * _Nullable) in waiters) {
            cb(resultURL);
        }
    });
}

- (void)downloadVideoFromURLString:(NSString *)urlString
                     cacheFilename:(NSString *)cacheFilename
                           trackId:(NSString *)trackId
                        generation:(NSUInteger)startGeneration
                        completion:(void (^)(NSURL * _Nullable localFileURL))completion {
    if (!completion) return;
    NSURL *remoteURL = [NSURL URLWithString:urlString];
    if (!remoteURL) {
        completion(nil);
        return;
    }

    NSURL *cacheDirURL = YWAnimatedArtworkCacheDirectoryURL();
    NSURL *localURL = [cacheDirURL URLByAppendingPathComponent:cacheFilename];
    NSString *safeTrack = YWSanitizeFileComponent(trackId);

    dispatch_async(self.cacheQueue, ^{
        if (YWFileExistsNonEmpty(localURL)) {
            [[NSFileManager defaultManager] setAttributes:@{NSFileModificationDate: [NSDate date]}
                                             ofItemAtPath:localURL.path
                                                    error:nil];
            [self recordVideoMappingForTrackId:trackId filename:cacheFilename];
            dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                completion(localURL);
            });
            return;
        }

        if (![self registerInFlightKeyOnCacheQueue:cacheFilename completion:completion]) {
            return;
        }

        NSMutableURLRequest *req = [NSMutableURLRequest requestWithURL:remoteURL];
        req.HTTPMethod = @"GET";
        req.timeoutInterval = 25.0;

        NSURLSessionDownloadTask *task = [self.downloadSession downloadTaskWithRequest:req
                                                                     completionHandler:^(NSURL *location, NSURLResponse *response, NSError *error) {
            if (error || !location) {
                dispatch_async(self.cacheQueue, ^{
                    [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:nil];
                });
                return;
            }
            if ([response isKindOfClass:[NSHTTPURLResponse class]]) {
                NSInteger code = [(NSHTTPURLResponse *)response statusCode];
                if (code < 200 || code >= 300) {
                    dispatch_async(self.cacheQueue, ^{
                        [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:nil];
                    });
                    return;
                }
            }

            NSFileManager *fileMgr = [NSFileManager defaultManager];
            NSString *uniqueTag = [NSUUID UUID].UUIDString;
            NSString *rawPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                 [NSString stringWithFormat:@"yw_anim_%@_raw_%@.mp4", safeTrack, uniqueTag]];
            NSURL *rawURL = [NSURL fileURLWithPath:rawPath];
            [fileMgr removeItemAtURL:rawURL error:nil];
            NSError *moveErr = nil;
            if (![fileMgr moveItemAtURL:location toURL:rawURL error:&moveErr]) {
                dispatch_async(self.cacheQueue, ^{
                    NSURL *result = YWFileExistsNonEmpty(localURL) ? localURL : nil;
                    [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:result];
                });
                return;
            }

            NSString *tmpExportPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                       [NSString stringWithFormat:@"yw_anim_%@_tmp_%@.mp4", safeTrack, uniqueTag]];
            NSURL *tmpExportURL = [NSURL fileURLWithPath:tmpExportPath];
            YWExportTo3x4MP4(rawURL, tmpExportURL, ^(NSURL * _Nullable exportedURL) {
                if (!exportedURL || !YWVerifyVideoMP4Playable(exportedURL)) {
                    if (exportedURL) {
                        [[NSFileManager defaultManager] removeItemAtURL:exportedURL error:nil];
                    }
                    dispatch_async(self.cacheQueue, ^{
                        [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:nil];
                    });
                    return;
                }
                dispatch_async(self.cacheQueue, ^{
                    [self.lock lock];
                    NSUInteger currentGen = self.artworkGeneration;
                    [self.lock unlock];
                    if (currentGen != startGeneration) {
                        [[NSFileManager defaultManager] removeItemAtURL:exportedURL error:nil];
                        [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:nil];
                        return;
                    }

                    BOOL committed = YWAtomicCommitFile(exportedURL, localURL, cacheDirURL);
                    if (!committed) {
                        [[NSFileManager defaultManager] removeItemAtURL:exportedURL error:nil];
                        committed = YWFileExistsNonEmpty(localURL);
                    }
                    if (!committed) {
                        [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:nil];
                        return;
                    }

                    [self.lock lock];
                    [self ensureVideoURLMapLoadedLocked];
                    self.videoURLMap[trackId] = cacheFilename;
                    NSDictionary<NSString *, NSString *> *mapSnapshot = [self.videoURLMap copy];
                    [self.lock unlock];
                    [self writeVideoURLMapSnapshotOnCacheQueue:mapSnapshot];

                    [self evictCacheIfNeededOnCacheQueue];
                    [self finishInFlightKeyOnCacheQueue:cacheFilename resultURL:localURL];
                });
            });
        }];
        [task resume];
    });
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
    NSString *normalizedVideo = YWNormalizeHTTPURL(videoURL);

    id cachedReadyArtwork = nil;
    BOOL hasMatchingResolvedEntry = NO;
    NSUInteger requestGen = 0;

    [self.lock lock];
    BOOL sameTrack = [normalizedTrackId isEqualToString:self.resolvedTrackId ?: @""];
    BOOL sameTitle = (title == self.resolvedTitle) || (title != nil && [title isEqualToString:self.resolvedTitle]);
    BOOL sameVideo = (normalizedVideo == self.resolvedNormalizedVideoURL) ||
        (normalizedVideo != nil && [normalizedVideo isEqualToString:self.resolvedNormalizedVideoURL]);
    BOOL sameResolved = (self.resolvedVideoResolved == videoResolved);
    BOOL sameImage = (self.resolvedHasStaticImage == (staticCoverImage != nil)) &&
        (self.resolvedStaticImage == staticCoverImage);
    BOOL sameGen = (self.resolvedArtworkGeneration == self.artworkGeneration);
    if (sameTrack && sameTitle && sameVideo && sameResolved && sameImage && sameGen) {
        hasMatchingResolvedEntry = YES;
        cachedReadyArtwork = self.resolvedAnimatedArtwork;
    } else {
        requestGen = ++self.resolveRequestGen;
    }
    [self.lock unlock];

    if (hasMatchingResolvedEntry) {
        if (cachedReadyArtwork && gKey3x4AnimatedArtwork.length > 0) {
            mutableInfo[gKey3x4AnimatedArtwork] = cachedReadyArtwork;
        }
        return mutableInfo;
    }

    __weak YWAnimatedArtworkManager *weakSelf = self;
    NSString *capturedTrackId = [normalizedTrackId copy];
    NSString *capturedTitle = [title copy];
    NSString *capturedVideo = [normalizedVideo copy];
    UIImage *capturedImage = staticCoverImage;
    dispatch_async(self.cacheQueue, ^{
        __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
        if (!strongSelf) return;
        [strongSelf resolveAnimatedArtworkOnCacheQueueForTrackId:capturedTrackId
                                                           title:capturedTitle
                                                 normalizedVideo:capturedVideo
                                                   videoResolved:videoResolved
                                                staticCoverImage:capturedImage
                                                      requestGen:requestGen];
    });
    return mutableInfo;
}

- (void)resolveAnimatedArtworkOnCacheQueueForTrackId:(NSString *)normalizedTrackId
                                               title:(nullable NSString *)title
                                     normalizedVideo:(nullable NSString *)normalizedVideo
                                       videoResolved:(BOOL)videoResolved
                                    staticCoverImage:(nullable UIImage *)staticCoverImage
                                          requestGen:(NSUInteger)requestGen {
    [self.lock lock];
    BOOL staleRequest = (self.resolveRequestGen != requestGen);
    [self.lock unlock];
    if (staleRequest) {
        return;
    }

    uint64_t currentArtHash = YWImageFingerprint(staticCoverImage);
    uint64_t trackHash = YWFNV1a64String(normalizedTrackId);
    NSString *canonicalVideo = normalizedVideo.length > 0 ? YWCanonicalVideoURLString(normalizedVideo) : nil;

    uint64_t prevArtHash = 0;
    CFTimeInterval trackChangedAt = 0.0;
    NSString *mappedFilename = nil;

    [self.lock lock];
    if (self.resolveRequestGen != requestGen) {
        [self.lock unlock];
        return;
    }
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
        self.activeVideoURL = nil;
        self.activeCacheFilename = nil;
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
            }
        }
    }
    mappedFilename = [self cachedVideoFilenameForTrackIdLocked:normalizedTrackId];
    prevArtHash = self.previousTrackArtworkFingerprint;
    trackChangedAt = self.activeTrackChangedAt;
    [self.lock unlock];

    NSURL *cacheDirURL = YWAnimatedArtworkCacheDirectoryURL();
    BOOL mappedFileExists = (mappedFilename.length > 0 &&
                             YWFileExistsNonEmpty([cacheDirURL URLByAppendingPathComponent:mappedFilename]));

    BOOL isStaticEntry = NO;
    BOOL isCachedVideoHit = NO;
    NSString *effectiveVideoURL = nil;
    NSString *cacheFilename = nil;

    if (normalizedVideo.length > 0) {
        effectiveVideoURL = normalizedVideo;
        uint64_t urlHash = YWFNV1a64String(canonicalVideo ?: normalizedVideo);
        cacheFilename = YWVideoCacheFilename(normalizedTrackId, trackHash, urlHash);
        isCachedVideoHit = YWFileExistsNonEmpty([cacheDirURL URLByAppendingPathComponent:cacheFilename]);
        if (isCachedVideoHit) {
            [self recordVideoMappingForTrackId:normalizedTrackId filename:cacheFilename];
        }
    } else if (mappedFileExists) {
        // Serve cached animated video immediately on cold start (before videoResolved)
        // and when offline/transient resolution returns nil.
        effectiveVideoURL = @"cached://video";
        cacheFilename = mappedFilename;
        isCachedVideoHit = YES;
    } else if (!videoResolved) {
        [self.lock lock];
        if (self.resolveRequestGen == requestGen) {
            self.resolvedTrackId = normalizedTrackId;
            self.resolvedTitle = title;
            self.resolvedNormalizedVideoURL = normalizedVideo;
            self.resolvedVideoResolved = videoResolved;
            self.resolvedStaticImage = staticCoverImage;
            self.resolvedHasStaticImage = (staticCoverImage != nil);
            self.resolvedAnimatedArtwork = nil;
            self.resolvedArtworkGeneration = self.artworkGeneration;
        }
        [self.lock unlock];
        return;
    } else {
        isStaticEntry = YES;
        effectiveVideoURL = @"static://";
        if (currentArtHash == 0) {
            [self.lock lock];
            if (self.resolveRequestGen == requestGen) {
                self.resolvedTrackId = normalizedTrackId;
                self.resolvedTitle = title;
                self.resolvedNormalizedVideoURL = normalizedVideo;
                self.resolvedVideoResolved = videoResolved;
                self.resolvedStaticImage = staticCoverImage;
                self.resolvedHasStaticImage = (staticCoverImage != nil);
                self.resolvedAnimatedArtwork = nil;
                self.resolvedArtworkGeneration = self.artworkGeneration;
            }
            [self.lock unlock];
            return;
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
                return;
            }
        }
        cacheFilename = YWStaticCacheFilename(normalizedTrackId, trackHash, currentArtHash);
    }

    NSString *cacheId = [cacheFilename stringByDeletingPathExtension];
    id animatedArtwork = nil;
    NSString *artworkID = nil;
    NSUInteger startGeneration = 0;

    [self.lock lock];
    if (self.resolveRequestGen != requestGen) {
        [self.lock unlock];
        return;
    }
    if (![cacheFilename isEqualToString:self.activeCacheFilename ?: @""]) {
        self.activeCacheFilename = cacheFilename;
        self.cachedAnimatedKey = nil;
        self.cachedAnimatedArtwork = nil;
    }
    self.activeVideoURL = effectiveVideoURL;
    startGeneration = self.artworkGeneration;
    artworkID = startGeneration > 0
        ? [NSString stringWithFormat:@"yw-%@-g%lu", cacheId, (unsigned long)startGeneration]
        : [NSString stringWithFormat:@"yw-%@", cacheId];
    if ([self.cachedAnimatedKey isEqualToString:artworkID] && self.cachedAnimatedArtwork) {
        animatedArtwork = self.cachedAnimatedArtwork;
    }
    [self.lock unlock];

    if (!animatedArtwork) {
        __weak YWAnimatedArtworkManager *weakSelf = self;
        NSString *capturedTrackId = [normalizedTrackId copy];
        NSString *capturedTitle = [title copy];
        NSString *capturedVideoURL = [normalizedVideo copy];
        NSString *capturedFilename = [cacheFilename copy];
        BOOL capturedIsStatic = isStaticEntry;
        BOOL capturedIsCachedVideoHit = isCachedVideoHit;
        UIImage *capturedStaticImage = staticCoverImage;
        uint64_t capturedArtHash = currentArtHash;
        NSUInteger capturedGeneration = startGeneration;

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
                    (!capturedIsStatic ||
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
            if (capturedIsStatic && capturedArtHash != 0 && YWImageFingerprint(raw) != capturedArtHash) {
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
            __strong YWAnimatedArtworkManager *strongSelf = weakSelf;
            if (!strongSelf) {
                completion(nil);
                return;
            }

            NSURL *localURL = [YWAnimatedArtworkCacheDirectoryURL() URLByAppendingPathComponent:capturedFilename];

            if (capturedIsStatic) {
                dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                    [strongSelf.lock lock];
                    BOOL stillMatches = isTrackStillActiveLocked(strongSelf) &&
                        [strongSelf.activeVideoURL isEqualToString:@"static://"] &&
                        [strongSelf.activeCacheFilename isEqualToString:capturedFilename] &&
                        (strongSelf.activeArtworkFingerprint == 0 || strongSelf.activeArtworkFingerprint == capturedArtHash);
                    UIImage *raw = (stillMatches && strongSelf.activeStaticImage)
                        ? strongSelf.activeStaticImage
                        : capturedStaticImage;
                    [strongSelf.lock unlock];
                    if (!stillMatches) {
                        [strongSelf requestRefreshOnMainThread];
                        completion(nil);
                        return;
                    }

                    // Fast cache hit: file was verified once before atomic commit.
                    if (YWFileExistsNonEmpty(localURL)) {
                        [strongSelf touchCacheFileAsync:localURL];
                        completion(localURL);
                        return;
                    }

                    if (capturedArtHash != 0 && YWImageFingerprint(raw) != capturedArtHash) {
                        [strongSelf requestRefreshOnMainThread];
                        completion(nil);
                        return;
                    }
                    UIImage *cropped = YWCropImageTo3x4(raw);
                    if (!cropped) {
                        completion(nil);
                        return;
                    }

                    void (^waiter)(NSURL * _Nullable) = ^(NSURL * _Nullable committedURL) {
                        if (!committedURL) {
                            completion(nil);
                            return;
                        }
                        [strongSelf.lock lock];
                        BOOL stillMatchesAfter = isTrackStillActiveLocked(strongSelf) &&
                            [strongSelf.activeVideoURL isEqualToString:@"static://"] &&
                            [strongSelf.activeCacheFilename isEqualToString:capturedFilename] &&
                            (strongSelf.activeArtworkFingerprint == 0 || strongSelf.activeArtworkFingerprint == capturedArtHash);
                        [strongSelf.lock unlock];
                        if (!stillMatchesAfter) {
                            [strongSelf requestRefreshOnMainThread];
                            completion(nil);
                            return;
                        }
                        completion(committedURL);
                    };

                    dispatch_async(strongSelf.cacheQueue, ^{
                        if (YWFileExistsNonEmpty(localURL)) {
                            [[NSFileManager defaultManager] setAttributes:@{NSFileModificationDate: [NSDate date]}
                                                             ofItemAtPath:localURL.path
                                                                    error:nil];
                            dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                                waiter(localURL);
                            });
                            return;
                        }
                        if (![strongSelf registerInFlightKeyOnCacheQueue:capturedFilename completion:waiter]) {
                            return;
                        }

                        dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{
                            NSString *tmpPath = [NSTemporaryDirectory() stringByAppendingPathComponent:
                                                 [NSString stringWithFormat:@"yw_anim_%@_tmp_%@.mp4",
                                                  YWSanitizeFileComponent(capturedTrackId),
                                                  [NSUUID UUID].UUIDString]];
                            NSURL *tmpURL = [NSURL fileURLWithPath:tmpPath];
                            YWBuildStatic3x4MP4(cropped, tmpURL, ^(NSURL * _Nullable builtURL) {
                                if (!builtURL || !YWVerifyStaticMP4MatchesImage(builtURL, cropped)) {
                                    if (builtURL) {
                                        [[NSFileManager defaultManager] removeItemAtURL:builtURL error:nil];
                                    }
                                    dispatch_async(strongSelf.cacheQueue, ^{
                                        [strongSelf finishInFlightKeyOnCacheQueue:capturedFilename resultURL:nil];
                                    });
                                    return;
                                }
                                dispatch_async(strongSelf.cacheQueue, ^{
                                    [strongSelf.lock lock];
                                    NSUInteger currentGen = strongSelf.artworkGeneration;
                                    [strongSelf.lock unlock];
                                    if (currentGen != capturedGeneration) {
                                        [[NSFileManager defaultManager] removeItemAtURL:builtURL error:nil];
                                        [strongSelf finishInFlightKeyOnCacheQueue:capturedFilename resultURL:nil];
                                        return;
                                    }
                                    NSURL *dirURL = YWAnimatedArtworkCacheDirectoryURL();
                                    BOOL committed = YWAtomicCommitFile(builtURL, localURL, dirURL);
                                    if (!committed) {
                                        [[NSFileManager defaultManager] removeItemAtURL:builtURL error:nil];
                                        committed = YWFileExistsNonEmpty(localURL);
                                    }
                                    if (!committed) {
                                        [strongSelf finishInFlightKeyOnCacheQueue:capturedFilename resultURL:nil];
                                        return;
                                    }
                                    [strongSelf evictCacheIfNeededOnCacheQueue];
                                    [strongSelf finishInFlightKeyOnCacheQueue:capturedFilename resultURL:localURL];
                                });
                            });
                        });
                    });
                });
                return;
            }

            // Video entry (either pre-verified cache hit or HTTP download)
            [strongSelf.lock lock];
            BOOL stillMatchesBefore = isTrackStillActiveLocked(strongSelf) &&
                [strongSelf.activeCacheFilename isEqualToString:capturedFilename];
            [strongSelf.lock unlock];
            if (!stillMatchesBefore) {
                [strongSelf requestRefreshOnMainThread];
                completion(nil);
                return;
            }

            // Fast cache hit: skip AVAssetImageGenerator / synchronous isPlayable.
            if (YWFileExistsNonEmpty(localURL)) {
                [strongSelf touchCacheFileAsync:localURL];
                completion(localURL);
                return;
            }

            if (capturedVideoURL.length == 0) {
                if (capturedIsCachedVideoHit) {
                    [strongSelf requestRefreshOnMainThread];
                }
                completion(nil);
                return;
            }

            [strongSelf downloadVideoFromURLString:capturedVideoURL
                                     cacheFilename:capturedFilename
                                           trackId:capturedTrackId
                                        generation:capturedGeneration
                                        completion:^(NSURL * _Nullable committedURL) {
                if (!committedURL) {
                    completion(nil);
                    return;
                }
                [strongSelf.lock lock];
                BOOL stillMatches = isTrackStillActiveLocked(strongSelf) &&
                    [strongSelf.activeCacheFilename isEqualToString:capturedFilename];
                [strongSelf.lock unlock];
                if (!stillMatches) {
                    [strongSelf requestRefreshOnMainThread];
                    completion(nil);
                    return;
                }
                completion(committedURL);
            }];
        };

        animatedArtwork = [(id<YWMediaItemAnimatedArtworkProto>)[gAnimatedArtworkClass alloc]
                           initWithArtworkID:artworkID
                           previewImageRequestHandler:previewHandler
                           videoAssetFileURLRequestHandler:videoHandler];

        if (animatedArtwork) {
            [self.lock lock];
            if (self.resolveRequestGen == requestGen &&
                [self.activeTrackId isEqualToString:normalizedTrackId] &&
                [self.activeCacheFilename isEqualToString:cacheFilename]) {
                self.cachedAnimatedKey = artworkID;
                self.cachedAnimatedArtwork = animatedArtwork;
            }
            [self.lock unlock];
        }
    }

    BOOL shouldRefreshMain = NO;
    [self.lock lock];
    if (self.resolveRequestGen == requestGen && self.artworkGeneration == startGeneration) {
        self.resolvedTrackId = normalizedTrackId;
        self.resolvedTitle = title;
        self.resolvedNormalizedVideoURL = normalizedVideo;
        self.resolvedVideoResolved = videoResolved;
        self.resolvedStaticImage = staticCoverImage;
        self.resolvedHasStaticImage = (staticCoverImage != nil);
        self.resolvedAnimatedArtwork = animatedArtwork;
        self.resolvedArtworkGeneration = startGeneration;
        shouldRefreshMain = (animatedArtwork != nil);
    }
    [self.lock unlock];

    if (shouldRefreshMain) {
        [self requestRefreshOnMainThread];
    }
}

- (void)clearActiveState {
    [self.lock lock];
    self.activeTrackId = nil;
    self.activeTitle = nil;
    self.activeVideoURL = nil;
    self.activeCacheFilename = nil;
    self.activeStaticImage = nil;
    self.cachedAnimatedKey = nil;
    self.cachedAnimatedArtwork = nil;
    self.activeArtworkFingerprint = 0;
    self.staleCoverRefreshScheduled = NO;
    self.resolveRequestGen++;
    self.resolvedTrackId = nil;
    self.resolvedTitle = nil;
    self.resolvedNormalizedVideoURL = nil;
    self.resolvedVideoResolved = NO;
    self.resolvedStaticImage = nil;
    self.resolvedHasStaticImage = NO;
    self.resolvedAnimatedArtwork = nil;
    [self.lock unlock];
}

- (NSUInteger)clearCache {
    [self.lock lock];
    self.cachedAnimatedKey = nil;
    self.cachedAnimatedArtwork = nil;
    self.activeCacheFilename = nil;
    self.previousTrackArtworkFingerprint = 0;
    self.artworkGeneration++;
    self.resolveRequestGen++;
    self.resolvedTrackId = nil;
    self.resolvedTitle = nil;
    self.resolvedNormalizedVideoURL = nil;
    self.resolvedVideoResolved = NO;
    self.resolvedStaticImage = nil;
    self.resolvedHasStaticImage = NO;
    self.resolvedAnimatedArtwork = nil;
    [self.videoURLMap removeAllObjects];
    self.videoURLMapLoaded = YES;
    [self.lock unlock];

    __block NSUInteger removed = 0;
    dispatch_sync(self.cacheQueue, ^{
        NSFileManager *fm = [NSFileManager defaultManager];

        NSURL *cacheDirURL = YWAnimatedArtworkCacheDirectoryURL();
        NSArray<NSURL *> *cachedFiles = [fm contentsOfDirectoryAtURL:cacheDirURL
                                          includingPropertiesForKeys:@[NSURLIsRegularFileKey]
                                                             options:NSDirectoryEnumerationSkipsHiddenFiles
                                                               error:nil];
        for (NSURL *url in cachedFiles) {
            if ([fm removeItemAtURL:url error:nil]) {
                removed++;
            }
        }
        [fm removeItemAtURL:cacheDirURL error:nil];

        NSString *tmpDir = NSTemporaryDirectory();
        NSArray<NSString *> *tmpFiles = [fm contentsOfDirectoryAtPath:tmpDir error:nil];
        for (NSString *fname in tmpFiles) {
            if ([fname hasPrefix:@"yw_anim_"]) {
                NSString *full = [tmpDir stringByAppendingPathComponent:fname];
                if ([fm removeItemAtPath:full error:nil]) {
                    removed++;
                }
            }
        }
    });

    [self requestRefreshOnMainThread];
    return removed;
}

@end
