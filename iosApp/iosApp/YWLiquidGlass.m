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

@implementation YWLiquidGlassHelper

+ (BOOL)isLiquidGlassAvailable {
    return YWGlassEffectClass() != Nil;
}

+ (UIView *)createGlassViewWithCornerRadius:(CGFloat)cornerRadius
                                  tintColor:(nullable UIColor *)tintColor
                                interactive:(BOOL)interactive {
    UIVisualEffect *effect = YWMakeGlassEffect(tintColor, interactive);
    if (effect) {
        UIVisualEffectView *effectView = [[UIVisualEffectView alloc] initWithEffect:effect];
        effectView.userInteractionEnabled = NO;
        effectView.clipsToBounds = YES;
        effectView.layer.cornerRadius = cornerRadius;
        effectView.layer.cornerCurve = kCACornerCurveContinuous;
        return effectView;
    }

    UIView *fallback = [[UIView alloc] initWithFrame:CGRectZero];
    fallback.userInteractionEnabled = NO;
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
