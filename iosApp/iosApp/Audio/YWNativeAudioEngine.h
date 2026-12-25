#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@interface YWNativeSnapshot : NSObject

@property (nonatomic, readonly) int32_t statusRaw;
@property (nonatomic, readonly) BOOL buffering;
@property (nonatomic, readonly) BOOL hasAudibleOutput;
@property (nonatomic, readonly) BOOL outgoingActive;
@property (nonatomic, readonly) BOOL preloadReady;
@property (nonatomic, readonly) BOOL preloadFailed;
@property (nonatomic, readonly) int64_t activeGenId;
@property (nonatomic, readonly) int64_t positionMs;
@property (nonatomic, readonly) int64_t durationMs;
@property (nonatomic, readonly) int64_t bufferedMs;
@property (nonatomic, readonly) float playbackRate;
@property (nonatomic, copy, readonly) NSString *audioCodec;
@property (nonatomic, copy, readonly, nullable) NSString *errorMessage;
@property (nonatomic, copy, readonly) NSString *preloadCodec;
@property (nonatomic, readonly) int64_t preloadDurationMs;
@property (nonatomic, copy, readonly, nullable) NSString *preloadError;

- (instancetype)initWithStatusRaw:(int32_t)statusRaw
                        buffering:(BOOL)buffering
                 hasAudibleOutput:(BOOL)hasAudibleOutput
                   outgoingActive:(BOOL)outgoingActive
                     preloadReady:(BOOL)preloadReady
                    preloadFailed:(BOOL)preloadFailed
                      activeGenId:(int64_t)activeGenId
                       positionMs:(int64_t)positionMs
                       durationMs:(int64_t)durationMs
                       bufferedMs:(int64_t)bufferedMs
                     playbackRate:(float)playbackRate
                       audioCodec:(NSString *)audioCodec
                     errorMessage:(nullable NSString *)errorMessage
                     preloadCodec:(NSString *)preloadCodec
                preloadDurationMs:(int64_t)preloadDurationMs
                     preloadError:(nullable NSString *)preloadError;

@end

@interface YWNativeBassSample : NSObject

@property (nonatomic, readonly) float rmsLow;
@property (nonatomic, readonly) float rmsMid;
@property (nonatomic, readonly) float dtSec;

- (instancetype)initWithRmsLow:(float)rmsLow
                        rmsMid:(float)rmsMid
                         dtSec:(float)dtSec;

@end

@interface YWNativeAudioEngine : NSObject

- (instancetype)init;

- (void)loadURL:(NSString *)url
      userAgent:(NSString *)userAgent
       autoPlay:(BOOL)autoPlay
     expectFlac:(BOOL)expectFlac
normalizationDb:(float)normalizationDb
startPositionSec:(float)startPositionSec
          genId:(int64_t)genId
retireFadeOutMs:(float)retireFadeOutMs
    NS_SWIFT_NAME(loadURL(_:userAgent:autoPlay:expectFlac:normalizationDb:startPositionSec:genId:retireFadeOutMs:));

- (void)preloadNextURL:(NSString *)url
             userAgent:(NSString *)userAgent
            expectFlac:(BOOL)expectFlac
       normalizationDb:(float)normalizationDb
      startPositionSec:(float)startPositionSec
    NS_SWIFT_NAME(preloadNextURL(_:userAgent:expectFlac:normalizationDb:startPositionSec:));

- (void)clearPreload;

- (void)prepareCrossfadeURL:(NSString *)url
                  userAgent:(NSString *)userAgent
                 expectFlac:(BOOL)expectFlac
            normalizationDb:(float)normalizationDb
           startPositionSec:(float)startPositionSec
    NS_SWIFT_NAME(prepareCrossfadeURL(_:userAgent:expectFlac:normalizationDb:startPositionSec:));

- (BOOL)commitCrossfadeIfReadyWithNewGenId:(int64_t)newGenId
    NS_SWIFT_NAME(commitCrossfadeIfReady(withNewGenId:));

- (void)finishCrossfade;

- (void)prepareSyncDeckBURL:(NSString *)url
                  userAgent:(NSString *)userAgent
                 expectFlac:(BOOL)expectFlac
            normalizationDb:(float)normalizationDb
                   cueInSec:(float)cueInSec
    NS_SWIFT_NAME(prepareSyncDeckBURL(_:userAgent:expectFlac:normalizationDb:cueInSec:));

- (BOOL)startSyncDeckB;

- (BOOL)completeSyncTransitionWithNewGenId:(int64_t)newGenId
    NS_SWIFT_NAME(completeSyncTransition(withNewGenId:));

- (void)cancelSyncTransitionKeepingIncoming:(BOOL)keepIncoming
                                      genId:(int64_t)genId
    NS_SWIFT_NAME(cancelSyncTransitionKeepingIncoming(_:genId:));

- (void)play;
- (void)pause;
- (void)stop;
- (void)seekToSeconds:(float)positionSec
    NS_SWIFT_NAME(seek(toSeconds:));
- (void)setVolume:(float)volume;
- (void)setMuted:(BOOL)muted;
- (void)setDuckGain:(float)duckGain;
- (void)setNormalizeEnabled:(BOOL)enabled;
- (void)setTrackNormalizationDb:(float)gainDb;
- (void)setPlaybackRate:(float)rate preservePitch:(BOOL)preservePitch;

- (void)setEqualizerEnabled:(BOOL)enabled
                     preamp:(float)preamp
                    gainsDb:(NSArray<NSNumber *> *)gainsDb
    NS_SWIFT_NAME(setEqualizerEnabled(_:preamp:gainsDb:));

- (void)setDeckDspFrameForRoleRaw:(int32_t)roleRaw
                          enabled:(BOOL)enabled
                           volume:(float)volume
                          lowGain:(float)lowGain
                          midGain:(float)midGain
                         highGain:(float)highGain
                       lowCrossHz:(float)lowCrossHz
                      highCrossHz:(float)highCrossHz
                  filterOrder24Db:(BOOL)filterOrder24Db
                    filterModeRaw:(int32_t)filterModeRaw
                   filterCutoffHz:(float)filterCutoffHz
                          filterQ:(float)filterQ
                     playbackRate:(float)playbackRate
                    preservePitch:(BOOL)preservePitch
                          echoWet:(float)echoWet
                     echoFeedback:(float)echoFeedback
                      echoDelayMs:(float)echoDelayMs
                   limiterModeRaw:(int32_t)limiterModeRaw
             limiterCeilingLinear:(float)limiterCeilingLinear
    NS_SWIFT_NAME(setDeckDspFrame(forRoleRaw:enabled:volume:lowGain:midGain:highGain:lowCrossHz:highCrossHz:filterOrder24Db:filterModeRaw:filterCutoffHz:filterQ:playbackRate:preservePitch:echoWet:echoFeedback:echoDelayMs:limiterModeRaw:limiterCeilingLinear:));

- (void)setPairHeadroom:(float)headroomLinear;
- (void)setBassTapEnabled:(BOOL)enabled;

- (YWNativeSnapshot *)snapshot;
- (int64_t)exactPositionMs;
- (NSArray<YWNativeBassSample *> *)drainBassSamplesWithMaxCount:(int32_t)maxCount
    NS_SWIFT_NAME(drainBassSamples(withMaxCount:));
- (int64_t)estimatedOutputLatencyMs;

- (void)ensureOutputStarted;
- (void)allowOutputIdleSleep;
- (void)handleRouteOrSampleRateChange;
- (void)rebuildAudioEngineAfterMediaServicesReset
    NS_SWIFT_NAME(rebuildAudioEngineAfterMediaServicesReset());
- (void)releaseEngine
    NS_SWIFT_NAME(releaseEngine());

@end

NS_ASSUME_NONNULL_END
