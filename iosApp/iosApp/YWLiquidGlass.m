#import "YWLiquidGlass.h"
#import <QuartzCore/QuartzCore.h>

// Forward protocol for iOS 26+ UIGlassEffect so this compiles cleanly with iOS 16.0 deployment
// target and older Xcode SDKs, with zero link-time references.
@protocol YWUIGlassEffectProto <NSObject>
@optional
+ (nullable instancetype)effectWithStyle:(NSInteger)style;
@property (nonatomic, strong, nullable) UIColor *tintColor;
@property (nonatomic, assign, getter=isInteractive) BOOL interactive;
@end

static Class gGlassEffectClass = Nil;

static Class _Nullable YWGlassEffectClass(void) {
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        gGlassEffectClass = NSClassFromString(@"UIGlassEffect");
    });
    return gGlassEffectClass;
}

static UIVisualEffect * _Nullable YWMakeGlassEffect(UIColor * _Nullable tintColor, BOOL interactive) {
    Class cls = YWGlassEffectClass();
    if (!cls) return nil;

    id<YWUIGlassEffectProto> effect = nil;
    if ([cls respondsToSelector:@selector(effectWithStyle:)]) {
        effect = [(id)cls effectWithStyle:0];
    }
    if (!effect) {
        effect = [[cls alloc] init];
    }
    if (!effect || ![effect isKindOfClass:[UIVisualEffect class]]) {
        return nil;
    }
    if ([effect respondsToSelector:@selector(setTintColor:)]) {
        effect.tintColor = tintColor;
    }
    if ([effect respondsToSelector:@selector(setInteractive:)]) {
        effect.interactive = interactive;
    }
    return (UIVisualEffect *)effect;
}

static BOOL YWColorsEqual(UIColor * _Nullable a, UIColor * _Nullable b) {
    if (a == b) return YES;
    if (!a || !b) return NO;
    return [a isEqual:b];
}

@interface YWGlassEffectView : UIVisualEffectView
@property (nonatomic, assign) CGFloat requestedCornerRadius;
@property (nonatomic, strong, nullable) UIColor *lastTintColor;
@property (nonatomic, assign) BOOL lastInteractive;
- (void)applyCornerRadius:(CGFloat)cornerRadius
                tintColor:(nullable UIColor *)tintColor
              interactive:(BOOL)interactive;
@end

@implementation YWGlassEffectView

- (instancetype)initWithCornerRadius:(CGFloat)cornerRadius
                           tintColor:(nullable UIColor *)tintColor
                         interactive:(BOOL)interactive {
    UIVisualEffect *effect = YWMakeGlassEffect(tintColor, interactive);
    self = [super initWithEffect:effect];
    if (self) {
        _requestedCornerRadius = cornerRadius;
        _lastTintColor = tintColor;
        _lastInteractive = interactive;
        self.userInteractionEnabled = NO;
        self.isAccessibilityElement = NO;
        self.accessibilityElementsHidden = YES;
        self.clipsToBounds = YES;
        self.layer.cornerCurve = kCACornerCurveContinuous;
        self.layer.cornerRadius = cornerRadius;
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    CGFloat minDim = MIN(self.bounds.size.width, self.bounds.size.height);
    CGFloat effectiveRadius = (minDim > 0.0)
        ? MIN(self.requestedCornerRadius, minDim * 0.5)
        : self.requestedCornerRadius;
    if (fabs(self.layer.cornerRadius - effectiveRadius) > 0.25) {
        self.layer.cornerRadius = effectiveRadius;
    }
}

- (void)applyCornerRadius:(CGFloat)cornerRadius
                tintColor:(nullable UIColor *)tintColor
              interactive:(BOOL)interactive {
    if (fabs(self.requestedCornerRadius - cornerRadius) > 0.25) {
        self.requestedCornerRadius = cornerRadius;
        [self setNeedsLayout];
    }
    if (!YWColorsEqual(self.lastTintColor, tintColor) || self.lastInteractive != interactive) {
        self.lastTintColor = tintColor;
        self.lastInteractive = interactive;
        UIVisualEffect *effect = YWMakeGlassEffect(tintColor, interactive);
        if (effect) {
            self.effect = effect;
        }
    }
}

- (UIView *)hitTest:(CGPoint)point withEvent:(UIEvent *)event {
    (void)point;
    (void)event;
    return nil;
}

- (BOOL)pointInside:(CGPoint)point withEvent:(UIEvent *)event {
    (void)point;
    (void)event;
    return NO;
}

@end

@implementation YWLiquidGlassHelper

+ (BOOL)isLiquidGlassAvailable {
    return YWGlassEffectClass() != Nil;
}

+ (UIView *)createGlassViewWithCornerRadius:(CGFloat)cornerRadius
                                  tintColor:(nullable UIColor *)tintColor
                                interactive:(BOOL)interactive {
    if (YWGlassEffectClass() != Nil) {
        return [[YWGlassEffectView alloc] initWithCornerRadius:cornerRadius
                                                     tintColor:tintColor
                                                   interactive:interactive];
    }

    UIView *fallback = [[UIView alloc] initWithFrame:CGRectZero];
    fallback.userInteractionEnabled = NO;
    fallback.isAccessibilityElement = NO;
    fallback.accessibilityElementsHidden = YES;
    fallback.clipsToBounds = YES;
    fallback.backgroundColor = tintColor ?: [UIColor colorWithWhite:0.08 alpha:0.72];
    fallback.layer.cornerRadius = cornerRadius;
    fallback.layer.cornerCurve = kCACornerCurveContinuous;
    return fallback;
}

+ (void)updateGlassView:(UIView *)view
           cornerRadius:(CGFloat)cornerRadius
              tintColor:(nullable UIColor *)tintColor
            interactive:(BOOL)interactive {
    if ([view isKindOfClass:[YWGlassEffectView class]]) {
        [(YWGlassEffectView *)view applyCornerRadius:cornerRadius
                                           tintColor:tintColor
                                         interactive:interactive];
        return;
    }

    view.layer.cornerRadius = cornerRadius;
    view.layer.cornerCurve = kCACornerCurveContinuous;
    if ([view isKindOfClass:[UIVisualEffectView class]]) {
        UIVisualEffect *effect = YWMakeGlassEffect(tintColor, interactive);
        if (effect) {
            ((UIVisualEffectView *)view).effect = effect;
        }
    } else {
        view.backgroundColor = tintColor ?: [UIColor colorWithWhite:0.08 alpha:0.72];
    }
}

@end
