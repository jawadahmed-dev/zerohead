#import <Cocoa/Cocoa.h>
#include "loader.h"

static NSColor *colour(int rgb, double alpha) {
    return [NSColor colorWithSRGBRed:(rgb >> 16 & 255) / 255.0 green:(rgb >> 8 & 255) / 255.0 blue:(rgb & 255) / 255.0 alpha:alpha];
}

@interface Loader : NSView
@property NSImage *icon;
@property NSDate *begun;
@property BOOL still;
@end
@implementation Loader
- (BOOL)isFlipped { return YES; }
- (void)drawRect:(NSRect)part {
    [colour(LOADER_PAGE, 1) setFill];
    [[NSBezierPath bezierPathWithRoundedRect:self.bounds xRadius:LOADER_ROUND yRadius:LOADER_ROUND] fill];
    [self.icon drawInRect:NSMakeRect((LOADER_SIDE - LOADER_ICON) / 2.0, LOADER_ICON_TOP, LOADER_ICON, LOADER_ICON)
                 fromRect:NSZeroRect operation:NSCompositingOperationSourceOver fraction:1 respectFlipped:YES hints:nil];
    NSDictionary *style = @{NSFontAttributeName: [NSFont systemFontOfSize:15], NSForegroundColorAttributeName: colour(LOADER_TEXT, 1)};
    NSString *words = @LOADER_WORDS;
    [words drawAtPoint:NSMakePoint((LOADER_SIDE - [words sizeWithAttributes:style].width) / 2, LOADER_WORDS_TOP) withAttributes:style];
    double seconds = -self.begun.timeIntervalSinceNow;
    for (int dot = 0; dot < LOADER_DOTS; dot++) {
        [colour(LOADER_WATER, loader_dot(dot, seconds, self.still)) setFill];
        NSRectFillUsingOperation(NSMakeRect(loader_dot_left(dot), LOADER_DOTS_TOP, LOADER_DOT, LOADER_DOT), NSCompositingOperationSourceOver);
    }
}
@end

void loader(const unsigned char *png, int length) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        /* No icon of its own in the Dock. */
        [NSApp setActivationPolicy:NSApplicationActivationPolicyAccessory];
        NSRect frame = NSMakeRect(0, 0, LOADER_SIDE, LOADER_SIDE);
        NSWindow *window = [[NSWindow alloc] initWithContentRect:frame styleMask:NSWindowStyleMaskBorderless backing:NSBackingStoreBuffered defer:NO];
        Loader *view = [[Loader alloc] initWithFrame:frame];
        view.icon = [[NSImage alloc] initWithData:[NSData dataWithBytes:png length:length]];
        view.begun = [NSDate date];
        view.still = NSWorkspace.sharedWorkspace.accessibilityDisplayShouldReduceMotion;
        window.title = @LOADER_WORDS;
        window.releasedWhenClosed = NO;
        window.opaque = NO;
        window.backgroundColor = NSColor.clearColor;
        window.hasShadow = YES;
        window.contentView = view;
        [window center];
        [window orderFrontRegardless];
        if (!view.still) [NSTimer scheduledTimerWithTimeInterval:1.0 / 30 repeats:YES block:^(NSTimer *timer) { view.needsDisplay = YES; }];
        [NSApp run];
    }
}
