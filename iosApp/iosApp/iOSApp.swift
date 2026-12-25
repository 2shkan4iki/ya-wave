import SwiftUI
import UIKit
import BackgroundTasks
import Shared

private final class AnimatedArtworkBridgeAdapter: NSObject, IosAnimatedArtworkHandler {
    private let manager = YWAnimatedArtworkManager.shared()

    override init() {
        super.init()
        manager.onRequestRefresh = {
            IosAnimatedArtworkBridge.shared.requestRefresh()
        }
    }

    func applyAnimatedArtwork(
        nowPlayingInfo: [AnyHashable: Any],
        trackId: String,
        videoUrl: String?,
        videoResolved: Bool,
        staticCoverImage: UIImage?
    ) -> [AnyHashable: Any] {
        var stringKeyed: [String: Any] = [:]
        for (key, value) in nowPlayingInfo {
            if let stringKey = key as? String {
                stringKeyed[stringKey] = value
            }
        }
        let enriched = manager.nowPlayingInfo(
            withAnimatedArtwork: stringKeyed,
            trackId: trackId,
            videoURL: videoUrl,
            videoResolved: videoResolved,
            staticCover: staticCoverImage
        )
        return enriched as [AnyHashable: Any]
    }

    func clearState() {
        manager.clearActiveState()
    }

    func clearCache() -> Int32 {
        Int32(clamping: manager.clearCache())
    }
}

private final class OfflineReserveBackgroundRun: NSObject, IosOfflineReserveCompletionHandler {
    private let task: BGProcessingTask
    private let onCompletion: () -> Void
    private var run: IosOfflineReserveRun?
    private var cancellationRequested = false
    private var finished = false

    init(task: BGProcessingTask, onCompletion: @escaping () -> Void) {
        self.task = task
        self.onCompletion = onCompletion
        super.init()
    }

    func start() {
        guard !finished else { return }
        task.expirationHandler = { [weak self] in
            DispatchQueue.main.async { self?.cancel() }
        }
        let started = IosOfflineReserveBackgroundBridge.shared.start(completion: self)
        if finished {
            started.cancel()
        } else {
            run = started
        }
    }

    func completed(success: Bool) {
        finish(success: success && !cancellationRequested)
    }

    func cancel() {
        guard !finished else { return }
        cancellationRequested = true
        if let run = run {
            // Kotlin completes only after cancellation and staged-file cleanup have finished.
            run.cancel()
        } else {
            finish(success: false)
        }
    }

    private func finish(success: Bool) {
        guard !finished else { return }
        finished = true
        run = nil
        task.expirationHandler = nil
        task.setTaskCompleted(success: success)
        onCompletion()
    }
}

private final class OfflineReserveBackgroundManager: NSObject, IosOfflineReserveBackgroundHandler {
    static let shared = OfflineReserveBackgroundManager()
    private let taskIdentifier = "com.yawave.app.ya-wave.offline-download"
    private var registered = false
    private var activeRun: OfflineReserveBackgroundRun?
    private var runGeneration = 0

    func register() {
        guard !registered else { return }
        registered = BGTaskScheduler.shared.register(forTaskWithIdentifier: taskIdentifier, using: .main) { task in
            guard let processingTask = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self.start(task: processingTask)
        }
        if registered {
            IosOfflineReserveBackgroundBridge.shared.register(handler: self)
        } else {
            NSLog("Offline reserve background task registration failed")
        }
    }

    func schedule(earliestBeginEpochSeconds: Double) {
        guard registered else { return }
        let request = BGProcessingTaskRequest(identifier: taskIdentifier)
        request.requiresNetworkConnectivity = true
        request.requiresExternalPower = true
        // This is a lower bound; iOS chooses whether and when to grant a processing window.
        request.earliestBeginDate = Date(timeIntervalSince1970: earliestBeginEpochSeconds)
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            NSLog("Offline reserve background task scheduling failed: %@", error.localizedDescription)
        }
    }

    func cancel() {
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskIdentifier)
        runGeneration += 1
        let previous = activeRun
        activeRun = nil
        previous?.cancel()
    }

    private func start(task: BGProcessingTask) {
        runGeneration += 1
        let generation = runGeneration
        let previous = activeRun
        activeRun = nil
        previous?.cancel()
        let current = OfflineReserveBackgroundRun(task: task) { [weak self] in
            guard let self = self, self.runGeneration == generation else { return }
            self.activeRun = nil
            IosOfflineReserveBackgroundBridge.shared.refresh()
        }
        activeRun = current
        current.start()
    }
}

private final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        OfflineReserveBackgroundManager.shared.register()
        NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: .main
        ) { _ in
            MainViewControllerKt.onIosMemoryWarning()
        }
        return true
    }

    func applicationWillTerminate(_ application: UIApplication) {
        DownloadLiveActivityManager.shared.endAllActivitiesSynchronously()
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    private let animatedArtworkAdapter = AnimatedArtworkBridgeAdapter()
    private let nativeAudioAdapter = IosNativeAudioBridgeAdapter()

    init() {
        IosAnimatedArtworkBridge.shared.register(handler: animatedArtworkAdapter)
        IosNativeAudioBridge.shared.register(handler: nativeAudioAdapter)
        DownloadLiveActivityManager.shared.registerBackgroundTasks()
        IosDownloadLiveActivityBridge.shared.register(handler: DownloadLiveActivityManager.shared)
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in
                    DeepLinkBus.shared.emit(url: url.absoluteString)
                }
        }
        .onChange(of: scenePhase) { phase in
            BassMeterBus.shared.uiVisible = (phase == .active)
            if phase == .background {
                IosOfflineReserveBackgroundBridge.shared.refresh()
            }
        }
    }
}
