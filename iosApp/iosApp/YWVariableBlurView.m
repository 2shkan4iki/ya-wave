#import "YWVariableBlurView.h"
#import <QuartzCore/QuartzCore.h>

@interface YWVariableBlurView ()
@property (nonatomic, strong, nullable) CALayer *backdropLayer;
@property (nonatomic, strong, nullable) id variableBlurFilter;
@property (nonatomic, strong, nullable) UIVisualEffectView *fallbackBlurView;
@property (nonatomic, strong, nullable) CAGradientLayer *fallbackMaskLayer;
@property (nonatomic, assign) CGSize lastMaskSize;
@property (nonatomic, assign) CGFloat lastMaskRadius;
@end

@implementation YWVariableBlurView

- (instancetype)initWithFrame:(CGRect)frame {
    self = [super initWithFrame:frame];
    if (self) {
        _blurRadius = 20.0;
        _normalizeEdges = YES;
        [self commonInit];
    }
    return self;
}

- (instancetype)initWithCoder:(NSCoder *)coder {
    self = [super initWithCoder:coder];
    if (self) {
        _blurRadius = 20.0;
        _normalizeEdges = YES;
        [self commonInit];
    }
    return self;
}

- (void)commonInit {
    self.userInteractionEnabled = NO;
    self.backgroundColor = [UIColor clearColor];
    self.clipsToBounds = NO;

    Class backdropClass = NSClassFromString(@"CABackdropLayer");
    Class filterClass = NSClassFromString(@"CAFilter");
    SEL filterWithTypeSel = NSSelectorFromString(@"filterWithType:");

    if (backdropClass != Nil && filterClass != Nil && [filterClass respondsToSelector:filterWithTypeSel]) {
#pragma clang diagnostic push
#pragma clang diagnostic ignored "-Warc-performSelector-leaks"
        id filter = [filterClass performSelector:filterWithTypeSel withObject:@"variableBlur"];
#pragma clang diagnostic pop
        if (filter != nil) {
            CALayer *backdrop = [[backdropClass alloc] init];
            backdrop.masksToBounds = YES;
            if ([backdrop respondsToSelector:NSSelectorFromString(@"setAllowsInPlaceFiltering:")]) {
                @try {
                    [backdrop setValue:@(NO) forKey:@"allowsInPlaceFiltering"];
                } @catch (NSException *ignored) {}
            }
            @try {
                [backdrop setValue:@(0.5) forKey:@"scale"];
            } @catch (NSException *ignored) {}
            @try {
                [filter setValue:@"default" forKey:@"inputQuality"];
                [filter setValue:@(_blurRadius) forKey:@"inputRadius"];
                [filter setValue:@(_normalizeEdges) forKey:@"inputNormalizeEdges"];
            } @catch (NSException *ignored) {}

            backdrop.filters = @[filter];
            [self.layer addSublayer:backdrop];
            self.backdropLayer = backdrop;
            self.variableBlurFilter = filter;
            return;
        }
    }

    // Fallback when private variableBlur filter is unavailable
    UIBlurEffect *effect = [UIBlurEffect effectWithStyle:UIBlurEffectStyleSystemChromeMaterial];
    UIVisualEffectView *effectView = [[UIVisualEffectView alloc] initWithEffect:effect];
    effectView.userInteractionEnabled = NO;
    CAGradientLayer *maskLayer = [CAGradientLayer layer];
    maskLayer.colors = @[
        (id)[UIColor colorWithWhite:1.0 alpha:1.0].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.92].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.35].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.0].CGColor
    ];
    maskLayer.locations = @[@0.0, @0.45, @0.78, @1.0];
    maskLayer.startPoint = CGPointMake(0.5, 0.0);
    maskLayer.endPoint = CGPointMake(0.5, 1.0);
    effectView.layer.mask = maskLayer;
    [self addSubview:effectView];
    self.fallbackBlurView = effectView;
    self.fallbackMaskLayer = maskLayer;
}

- (void)setBlurRadius:(CGFloat)blurRadius {
    if (fabs(_blurRadius - blurRadius) < 0.01) {
        return;
    }
    _blurRadius = blurRadius;
    if (self.variableBlurFilter != nil) {
        @try {
            [self.variableBlurFilter setValue:@(blurRadius) forKey:@"inputRadius"];
        } @catch (NSException *ignored) {}
        [self updateMaskIfNeeded];
    }
}

- (void)setNormalizeEdges:(BOOL)normalizeEdges {
    _normalizeEdges = normalizeEdges;
    if (self.variableBlurFilter != nil) {
        @try {
            [self.variableBlurFilter setValue:@(normalizeEdges) forKey:@"inputNormalizeEdges"];
        } @catch (NSException *ignored) {}
    }
}

- (void)layoutSubviews {
    [super layoutSubviews];
    if (self.backdropLayer != nil) {
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        self.backdropLayer.frame = self.bounds;
        [CATransaction commit];
        [self updateMaskIfNeeded];
    }
    if (self.fallbackBlurView != nil) {
        self.fallbackBlurView.frame = self.bounds;
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        self.fallbackMaskLayer.frame = self.bounds;
        [CATransaction commit];
    }
}

- (void)updateMaskIfNeeded {
    if (self.backdropLayer == nil || self.variableBlurFilter == nil) {
        return;
    }
    CGSize size = self.bounds.size;
    if (size.width <= 1.0 || size.height <= 1.0) {
        return;
    }
    if (fabs(size.width - self.lastMaskSize.width) < 0.5 &&
        fabs(size.height - self.lastMaskSize.height) < 0.5 &&
        fabs(self.blurRadius - self.lastMaskRadius) < 0.1) {
        return;
    }
    self.lastMaskSize = size;
    self.lastMaskRadius = self.blurRadius;

    CGImageRef maskCG = [self newGradientMaskImageForSize:size];
    if (maskCG != NULL) {
        @try {
            [self.variableBlurFilter setValue:(__bridge id)maskCG forKey:@"inputMaskImage"];
            self.backdropLayer.filters = @[self.variableBlurFilter];
        } @catch (NSException *ignored) {}
        CGImageRelease(maskCG);
    }
}

- (nullable CGImageRef)newGradientMaskImageForSize:(CGSize)size {
    NSInteger width = MAX(1, (NSInteger)ceil(size.width));
    NSInteger height = MAX(2, (NSInteger)ceil(size.height));
    CGColorSpaceRef colorSpace = CGColorSpaceCreateDeviceRGB();
    if (colorSpace == NULL) {
        return NULL;
    }
    CGContextRef ctx = CGBitmapContextCreate(
        NULL,
        (size_t)width,
        (size_t)height,
        8,
        (size_t)width * 4,
        colorSpace,
        (CGBitmapInfo)kCGImageAlphaPremultipliedLast | kCGBitmapByteOrder32Big
    );
    if (ctx == NULL) {
        CGColorSpaceRelease(colorSpace);
        return NULL;
    }

    CGFloat components[] = {
        1.0, 1.0, 1.0, 1.0,
        1.0, 1.0, 1.0, 0.90,
        1.0, 1.0, 1.0, 0.36,
        1.0, 1.0, 1.0, 0.0
    };
    CGFloat locations[] = {0.0, 0.45, 0.78, 1.0};
    CGGradientRef gradient = CGGradientCreateWithColorComponents(colorSpace, components, locations, 4);
    if (gradient != NULL) {
        // In CGBitmapContext, y=height is TOP and y=0 is BOTTOM (Wait: CGImage top-to-bottom flips in CAFilter vs UIKit!).
        // Let's draw top-down using UIKit coordinate flip so y=0 in CoreAnimation layer space (TOP of view) is 100% opaque!
        CGContextTranslateCTM(ctx, 0, (CGFloat)height);
        CGContextScaleCTM(ctx, 1.0, -1.0);
        CGContextDrawLinearGradient(
            ctx,
            gradient,
            CGPointMake(0, 0),
            CGPointMake(0, (CGFloat)height),
            kCGGradientDrawsBeforeStartLocation | kCGGradientDrawsAfterEndLocation
        );
        CGGradientRelease(gradient);
    }
    CGImageRef image = CGBitmapContextCreateImage(ctx);
    CGContextRelease(ctx);
    CGColorSpaceRelease(colorSpace);
    return image;
}

@end
