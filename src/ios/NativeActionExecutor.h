//
//  NativeActionExecutor.h
//  cordova-plugin-push
//
//  Fires a background notification action button's configured HTTP request directly from
//  native code, without requiring the JS bridge/WebView to be alive. See docs/PAYLOAD.md,
//  "Native-Only Background Actions".
//

#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

typedef void (^NativeActionExecutorCompletion)(BOOL success, NSInteger statusCode);

@interface NativeActionExecutor : NSObject <NSURLSessionDelegate, NSURLSessionDownloadDelegate>

+ (instancetype)sharedInstance;

/**
 * Performs the HTTP request described by config (`{url, method, token, tokenHeader}`, the
 * per-action `nativeActions` entry from the push payload) using a background NSURLSession, so
 * the request can complete even if the app is suspended shortly after. completion may be nil
 * for fire-and-forget use.
 */
- (void)executeWithConfig:(NSDictionary *)config completion:(nullable NativeActionExecutorCompletion)completion;

/**
 * Reconnects to the shared background session and stores the system's completion handler, to be
 * called once that session's pending tasks finish delivering their events. Call this from
 * application:handleEventsForBackgroundURLSession:completionHandler: in the app delegate.
 */
- (void)handleEventsForBackgroundURLSession:(NSString *)identifier completionHandler:(void (^)(void))completionHandler;

@end

NS_ASSUME_NONNULL_END
