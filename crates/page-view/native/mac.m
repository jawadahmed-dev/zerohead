#import <Cocoa/Cocoa.h>
#import <WebKit/WebKit.h>

@interface Page : NSObject <WKNavigationDelegate>
@property int width, pixels;
@end
@implementation Page
- (void)webView:(WKWebView *)view decidePolicyForNavigationAction:(WKNavigationAction *)action decisionHandler:(void (^)(WKNavigationActionPolicy))reply {
    NSString *url = action.request.URL.absoluteString;
    reply(action.targetFrame && ([url isEqual:@"about:blank"] || [url isEqual:@"about:srcdoc"]) ? WKNavigationActionPolicyAllow : WKNavigationActionPolicyCancel);
}
- (void)webViewWebContentProcessDidTerminate:(WKWebView *)view { [NSApp stop:nil]; }
- (void)observeValueForKeyPath:(NSString *)key ofObject:(WKWebView *)view change:(NSDictionary *)change context:(void *)ctx {
    if (![view.title hasPrefix:@"ready:"]) return;
    NSInteger h = [[view.title substringFromIndex:6] integerValue];
    if (h < 1 || h > 4000) { [NSApp stop:nil]; return; }
    NSInteger height = (h*self.pixels+self.width-1)/self.width;
    if (height > 16000 || height*self.pixels > 8388608) { [NSApp stop:nil]; return; }
    [view setFrameSize:NSMakeSize(self.pixels,height)];
    WKSnapshotConfiguration *shot = [WKSnapshotConfiguration new];
    shot.afterScreenUpdates = YES;
    shot.rect = view.bounds;
    [view takeSnapshotWithConfiguration:shot completionHandler:^(NSImage *image, NSError *error) {
        if (image && !error) {
            NSBitmapImageRep *bitmap = [[NSBitmapImageRep alloc] initWithBitmapDataPlanes:NULL pixelsWide:self.pixels pixelsHigh:height bitsPerSample:8 samplesPerPixel:4 hasAlpha:YES isPlanar:NO colorSpaceName:NSDeviceRGBColorSpace bytesPerRow:0 bitsPerPixel:0];
            [NSGraphicsContext saveGraphicsState];
            NSGraphicsContext.currentContext = [NSGraphicsContext graphicsContextWithBitmapImageRep:bitmap];
            [image drawInRect:view.bounds];
            [NSGraphicsContext restoreGraphicsState];
            NSData *png = [bitmap representationUsingType:NSBitmapImageFileTypePNG properties:@{}];
            [[NSFileHandle fileHandleWithStandardOutput] writeData:png];
        }
        [NSApp stop:nil];
    }];
}
@end

void snapshot(const char *html, int width, int pixels) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        [NSApp setActivationPolicy:NSApplicationActivationPolicyProhibited];
        WKWebViewConfiguration *config = [WKWebViewConfiguration new];
        config.websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore;
        config.preferences.javaScriptCanOpenWindowsAutomatically = NO;
        config.upgradeKnownHostsToHTTPS = NO;
        Page *guard = [Page new];
        guard.width = width; guard.pixels = pixels;
        NSURL *folder = [NSURL fileURLWithPath:NSFileManager.defaultManager.currentDirectoryPath isDirectory:YES];
        WKContentRuleListStore *store = [WKContentRuleListStore storeWithURL:folder];
        NSString *rules = @"[{\"trigger\":{\"url-filter\":\".*\"},\"action\":{\"type\":\"block\"}},{\"trigger\":{\"url-filter\":\"^(data|about|blob):\"},\"action\":{\"type\":\"ignore-previous-rules\"}}]";
        __block WKWebView *web;
        [store compileContentRuleListForIdentifier:@"offline" encodedContentRuleList:rules completionHandler:^(WKContentRuleList *list, NSError *error) {
            if (!list) { [NSApp stop:nil]; return; }
            [config.userContentController addContentRuleList:list];
            web = [[WKWebView alloc] initWithFrame:NSMakeRect(0,0,pixels,32) configuration:config];
            web.navigationDelegate = guard;
            if (@available(macOS 12.0,*)) web.underPageBackgroundColor = NSColor.clearColor;
            [web addObserver:guard forKeyPath:@"title" options:NSKeyValueObservingOptionNew context:NULL];
            [web loadHTMLString:[NSString stringWithUTF8String:html] baseURL:nil];
        }];
        [NSApp run];
        [web removeObserver:guard forKeyPath:@"title"];
        [web stopLoading];
    }
}
