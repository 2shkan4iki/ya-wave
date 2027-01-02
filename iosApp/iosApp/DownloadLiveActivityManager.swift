import BackgroundTasks
import Foundation
import Shared
import UIKit

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler {
    static let shared = DownloadLiveActivityManager()
    static let backgroundTaskIdentifier = "com.yawave.app.ya-wave.manual-download"

    private let bgTaskLock = NSLock()
    private var activeBgTaskSemaphore: DispatchSemaphore?
    private var downloadActiveFlag: Bool = false

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var isDownloadActive: Bool = false
    private var bgTaskRegistered: Bool = false

    private override init() {
        super.init()
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleDidEnterBackground),
            name: UIApplication.didEnterBackgroundNotification,
            object: nil
        )
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleWillEnterForeground),
            name: UIApplication.willEnterForegroundNotification,
            object: nil
        )
    }

    func registerBackgroundTasks() {
        guard !bgTaskRegistered else { return }
        bgTaskRegistered = true
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.backgroundTaskIdentifier,
            using: nil
        ) { [weak self] task in
            self?.handleBackgroundProcessingTask(task)
        }
    }

    func updateProgress(
        activeCount: Int32,
        completedCount: Int32,
        totalCount: Int32,
        overallProgress: Double,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Bool
    ) {
        if !Thread.isMainThread {
            DispatchQueue.main.async { [weak self] in
                self?.updateProgress(
                    activeCount: activeCount,
                    completedCount: completedCount,
                    totalCount: totalCount,
                    overallProgress: overallProgress,
                    currentTrackTitle: currentTrackTitle,
                    currentTrackArtist: currentTrackArtist,
                    isActive: isActive
                )
            }
            return
        }

        isDownloadActive = isActive
        bgTaskLock.lock()
        downloadActiveFlag = isActive
        bgTaskLock.unlock()

        if isActive {
            if UIApplication.shared.applicationState != .active {
                beginBackgroundTaskIfNeeded()
            }
        } else {
            signalActiveBgTaskWaiter()
            endBackgroundTaskIfNeeded()
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
        }
    }

    func endAllActivitiesSynchronously() {
        isDownloadActive = false
        bgTaskLock.lock()
        downloadActiveFlag = false
        bgTaskLock.unlock()
        signalActiveBgTaskWaiter()
        endBackgroundTaskIfNeeded()
    }

    @objc private func handleDidEnterBackground() {
        guard isDownloadActive else { return }
        beginBackgroundTaskIfNeeded()
        scheduleBackgroundProcessingFallback()
    }

    @objc private func handleWillEnterForeground() {
        endBackgroundTaskIfNeeded()
    }

    private func isDownloadActiveThreadSafe() -> Bool {
        bgTaskLock.lock()
        let active = downloadActiveFlag
        bgTaskLock.unlock()
        return active
    }

    private func signalActiveBgTaskWaiter() {
        bgTaskLock.lock()
        let semaphore = activeBgTaskSemaphore
        activeBgTaskSemaphore = nil
        bgTaskLock.unlock()
        semaphore?.signal()
    }

    private func handleBackgroundProcessingTask(_ task: BGTask) {
        // Wake Kotlin's download queue so pending/retryable manual tracks are pumped
        // and handed off to IosBackgroundDownloadManager's background URLSession.
        IosDownloadLiveActivityBridge.shared.requestResumeManualDownloads()

        let finishLock = NSLock()
        var taskFinished = false
        let semaphore = DispatchSemaphore(value: 0)

        let finishTask: (Bool) -> Void = { [weak self] success in
            finishLock.lock()
            guard !taskFinished else {
                finishLock.unlock()
                return
            }
            taskFinished = true
            finishLock.unlock()

            if let self = self {
                self.bgTaskLock.lock()
                if self.activeBgTaskSemaphore === semaphore {
                    self.activeBgTaskSemaphore = nil
                }
                self.bgTaskLock.unlock()
            }
            task.expirationHandler = nil
            task.setTaskCompleted(success: success)
        }

        bgTaskLock.lock()
        activeBgTaskSemaphore = semaphore
        bgTaskLock.unlock()

        task.expirationHandler = { [weak self] in
            if self?.isDownloadActiveThreadSafe() == true {
                self?.scheduleBackgroundProcessingFallback()
            }
            semaphore.signal()
            finishTask(false)
        }

        DispatchQueue.global(qos: .utility).async { [weak self] in
            // Allow a brief window for the resume callback to pump queued downloads.
            if self?.isDownloadActiveThreadSafe() != true {
                _ = semaphore.wait(timeout: .now() + 2)
            }
            guard let self = self else {
                finishTask(true)
                return
            }
            if !self.isDownloadActiveThreadSafe() {
                finishTask(true)
                return
            }
            self.scheduleBackgroundProcessingFallback()
            _ = semaphore.wait(timeout: .now() + 25)
            let success = !self.isDownloadActiveThreadSafe()
            finishTask(success)
        }
    }

    private func scheduleBackgroundProcessingFallback() {
        let request = BGProcessingTaskRequest(identifier: Self.backgroundTaskIdentifier)
        request.requiresNetworkConnectivity = true
        request.requiresExternalPower = false
        try? BGTaskScheduler.shared.submit(request)
    }

    private func beginBackgroundTaskIfNeeded() {
        guard backgroundTaskId == .invalid else { return }
        backgroundTaskId = UIApplication.shared.beginBackgroundTask(withName: "ya-wave.manual-download") { [weak self] in
            self?.endBackgroundTaskIfNeeded()
        }
    }

    private func endBackgroundTaskIfNeeded() {
        guard backgroundTaskId != .invalid else { return }
        let taskId = backgroundTaskId
        backgroundTaskId = .invalid
        UIApplication.shared.endBackgroundTask(taskId)
    }
}
