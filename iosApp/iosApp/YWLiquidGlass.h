#import <UIKit/UIKit.h>

NS_ASSUME_NONNULL_BEGIN

@interface YWLiquidGlassHelper : NSObject

+ (BOOL)isLiquidGlassAvailable;
+ (UIView *)createGlassViewWithCornerRadius:(CGFloat)cornerRadius
                                  tintColor:(nullable UIColor *)tintColor
                                interactive:(BOOL)interactive;
+ (void)updateGlassView:(UIView *)view
           cornerRadius:(CGFloat)cornerRadius
              tintColor:(nullable UIColor *)tintColor
            interactive:(BOOL)interactive;

@end

NS_ASSUME_NONNULL_END
