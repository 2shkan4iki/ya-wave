#import "YWVariableBlurView.h"
#import <QuartzCore/QuartzCore.h>

@interface YWVariableBlurView ()
@property (nonatomic, strong) UIVisualEffectView *blurView;
@property (nonatomic, strong) CAGradientLayer *maskLayer;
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

    UIBlurEffect *effect = [UIBlurEffect effectWithStyle:UIBlurEffectStyleSystemChromeMaterial];
    UIVisualEffectView *effectView = [[UIVisualEffectView alloc] initWithEffect:effect];
    effectView.userInteractionEnabled = NO;

    CAGradientLayer *maskLayer = [CAGradientLayer layer];
    maskLayer.colors = @[
        (id)[UIColor colorWithWhite:1.0 alpha:1.0].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.94].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.45].CGColor,
        (id)[UIColor colorWithWhite:1.0 alpha:0.0].CGColor
    ];
    maskLayer.locations = @[@0.0, @0.48, @0.80, @1.0];
    maskLayer.startPoint = CGPointMake(0.5, 0.0);
    maskLayer.endPoint = CGPointMake(0.5, 1.0);
    effectView.layer.mask = maskLayer;

    [self addSubview:effectView];
    self.blurView = effectView;
    self.maskLayer = maskLayer;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    self.blurView.frame = self.bounds;
    [CATransaction begin];
    [CATransaction setDisableActions:YES];
    self.maskLayer.frame = self.bounds;
    [CATransaction commit];
}

@end
