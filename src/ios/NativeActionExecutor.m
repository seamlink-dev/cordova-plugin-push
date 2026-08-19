//
//  NativeActionExecutor.m
//  cordova-plugin-push
//

#import "NativeActionExecutor.h"

static NSString * const kNativeActionBackgroundSessionIdentifier = @"com.adobe.phonegap.push.nativeAction";

@interface NativeActionExecutor ()

@property (nonatomic, strong) NSURLSession *session;
@property (nonatomic, copy, nullable) void (^backgroundSessionCompletionHandler)(void);
@property (nonatomic, strong) NSMutableDictionary<NSNumber *, NativeActionExecutorCompletion> *completionsByTaskId;

@end

@implementation NativeActionExecutor

+ (instancetype)sharedInstance {
    static NativeActionExecutor *sharedInstance = nil;
    static dispatch_once_t onceToken;
    dispatch_once(&onceToken, ^{
        sharedInstance = [[self alloc] init];
    });
    return sharedInstance;
}

- (instancetype)init {
    self = [super init];
    if (self) {
        _completionsByTaskId = [NSMutableDictionary dictionary];

        NSURLSessionConfiguration *configuration =
            [NSURLSessionConfiguration backgroundSessionConfigurationWithIdentifier:kNativeActionBackgroundSessionIdentifier];
        configuration.sessionSendsLaunchEvents = YES;

        _session = [NSURLSession sessionWithConfiguration:configuration delegate:self delegateQueue:nil];
    }
    return self;
}

- (void)executeWithConfig:(NSDictionary *)config completion:(NativeActionExecutorCompletion)completion {
    NSString *urlString = config[@"url"];
    if (![urlString isKindOfClass:[NSString class]] || urlString.length == 0) {
        NSLog(@"[PushPlugin] nativeAction missing url, skipping native execution");
        if (completion) {
            completion(NO, -1);
        }
        return;
    }

    NSURL *url = [NSURL URLWithString:urlString];
    if (!url) {
        NSLog(@"[PushPlugin] nativeAction has an invalid url, skipping native execution");
        if (completion) {
            completion(NO, -1);
        }
        return;
    }

    NSMutableURLRequest *request = [NSMutableURLRequest requestWithURL:url];

    NSString *method = config[@"method"];
    request.HTTPMethod = ([method isKindOfClass:[NSString class]] && method.length > 0) ? method : @"POST";

    NSString *token = config[@"token"];
    if ([token isKindOfClass:[NSString class]] && token.length > 0) {
        NSString *tokenHeader = config[@"tokenHeader"];
        if (![tokenHeader isKindOfClass:[NSString class]] || tokenHeader.length == 0) {
            tokenHeader = @"Authorization";
        }
        [request setValue:token forHTTPHeaderField:tokenHeader];
    }

    // Background sessions don't support data tasks; a download task is used since these actions
    // (e.g. "mark as read") don't need the response body — only the resulting status code.
    NSURLSessionDownloadTask *task = [self.session downloadTaskWithRequest:request];

    if (completion) {
        @synchronized (self.completionsByTaskId) {
            self.completionsByTaskId[@(task.taskIdentifier)] = [completion copy];
        }
    }

    [task resume];
}

#pragma mark - NSURLSessionDownloadDelegate

- (void)URLSession:(NSURLSession *)session
      downloadTask:(NSURLSessionDownloadTask *)downloadTask
didFinishDownloadingToURL:(NSURL *)location {
    // Response body is unused — outcome is read from the status code in didCompleteWithError:.
}

#pragma mark - NSURLSessionTaskDelegate

- (void)URLSession:(NSURLSession *)session task:(NSURLSessionTask *)task didCompleteWithError:(NSError *)error {
    NSInteger statusCode = -1;
    if ([task.response isKindOfClass:[NSHTTPURLResponse class]]) {
        statusCode = ((NSHTTPURLResponse *)task.response).statusCode;
    }

    BOOL success = (error == nil) && statusCode >= 200 && statusCode < 300;

    if (error) {
        NSLog(@"[PushPlugin] Native action request failed: %@", error.localizedDescription);
    }

    NativeActionExecutorCompletion completion;
    @synchronized (self.completionsByTaskId) {
        completion = self.completionsByTaskId[@(task.taskIdentifier)];
        [self.completionsByTaskId removeObjectForKey:@(task.taskIdentifier)];
    }

    if (completion) {
        completion(success, statusCode);
    }
}

#pragma mark - NSURLSessionDelegate

- (void)URLSessionDidFinishEventsForBackgroundURLSession:(NSURLSession *)session {
    dispatch_async(dispatch_get_main_queue(), ^{
        if (self.backgroundSessionCompletionHandler) {
            void (^handler)(void) = self.backgroundSessionCompletionHandler;
            self.backgroundSessionCompletionHandler = nil;
            handler();
        }
    });
}

#pragma mark - App relaunch handling

- (void)handleEventsForBackgroundURLSession:(NSString *)identifier completionHandler:(void (^)(void))completionHandler {
    if (![identifier isEqualToString:kNativeActionBackgroundSessionIdentifier]) {
        return;
    }

    self.backgroundSessionCompletionHandler = completionHandler;
    // Touching self.session (created lazily in init) reconnects this process to the existing
    // background session so its delegate callbacks, including the one above, fire.
    __unused NSURLSession *session = self.session;
}

@end
