import ActivityKit
import AVFoundation
import BackgroundTasks
import Foundation
import Shared
import UIKit

private struct LiveActivityUpdateSnapshot: Sendable {
    let activeCount: Int
    let completedCount: Int
    let totalCount: Int
    let overallProgress: Double
    let currentTrackTitle: String
    let currentTrackArtist: String
    let isActive: Bool
}

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler {
    static let shared = DownloadLiveActivityManager()
    static let backgroundTaskIdentifier = "com.yawave.app.ya-wave.manual-download"

    private let audioKeepAliveQueue = DispatchQueue(label: "com.yawave.download.audio-keepalive", qos: .utility)

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var silentKeepAlivePlayer: AVAudioPlayer?
    private var keepAliveFailedForBatch: Bool = false
    private var activityRequestFailedForBatch: Bool = false
    private var isDownloadActive: Bool = false
    private var currentActivityStorage: Any?
    private var latestLiveActivitySnapshot: LiveActivityUpdateSnapshot?
    private var isDrainingLiveActivity: Bool = false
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
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleAudioInterruption(_:)),
            name: AVAudioSession.interruptionNotification,
            object: AVAudioSession.sharedInstance()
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

    @available(iOS 16.1, *)
    private var currentActivity: Activity<DownloadActivityAttributes>? {
        get { currentActivityStorage as? Activity<DownloadActivityAttributes> }
        set { currentActivityStorage = newValue }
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

        let isNewBatch = isActive && !isDownloadActive
        isDownloadActive = isActive
        let clampedProgress = min(max(overallProgress, 0.0), 1.0)
        let normalizedCompleted = Int(completedCount)
        let normalizedTotal = max(Int(totalCount), normalizedCompleted)

        if isNewBatch {
            activityRequestFailedForBatch = false
            audioKeepAliveQueue.async { [weak self] in
                self?.keepAliveFailedForBatch = false
            }
        }

        if isActive {
            beginBackgroundTaskIfNeeded()
            if UIApplication.shared.applicationState != .active {
                startSilentAudioKeepAliveIfNeeded()
            }
        } else {
            activityRequestFailedForBatch = false
            stopSilentAudioKeepAlive(deactivateSession: true, resetFailure: true)
            endBackgroundTaskIfNeeded()
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
        }

        if #available(iOS 16.1, *) {
            enqueueLiveActivityUpdate(
                LiveActivityUpdateSnapshot(
                    activeCount: Int(activeCount),
                    completedCount: normalizedCompleted,
                    totalCount: normalizedTotal,
                    overallProgress: clampedProgress,
                    currentTrackTitle: currentTrackTitle,
                    currentTrackArtist: currentTrackArtist,
                    isActive: isActive
                )
            )
        }
    }

    func cleanupOrphanedActivitiesOnLaunch() {
        guard #available(iOS 16.1, *) else { return }
        Task.detached(priority: .utility) { [weak self] in
            let isStillActive = await MainActor.run { [weak self] in
                self?.isDownloadActive ?? false
            }
            guard !isStillActive else { return }

            let activities = Activity<DownloadActivityAttributes>.activities
            for activity in activities where activity.activityState != .dismissed {
                let canEnd = await MainActor.run { [weak self] in
                    !(self?.isDownloadActive ?? false)
                }
                guard canEnd else { return }

                if #available(iOS 16.2, *) {
                    await activity.end(nil, dismissalPolicy: .immediate)
                } else {
                    await activity.end(dismissalPolicy: .immediate)
                }
            }
        }
    }

    func endAllActivitiesSynchronously() {
        guard #available(iOS 16.1, *) else { return }
        isDownloadActive = false
        latestLiveActivitySnapshot = nil
        currentActivity = nil
        stopSilentAudioKeepAlive(deactivateSession: true, resetFailure: true)

        let activities = Activity<DownloadActivityAttributes>.activities
        guard !activities.isEmpty else { return }

        let semaphore = DispatchSemaphore(value: 0)
        Task.detached(priority: .high) {
            for activity in activities {
                if #available(iOS 16.2, *) {
                    await activity.end(nil, dismissalPolicy: .immediate)
                } else {
                    await activity.end(dismissalPolicy: .immediate)
                }
            }
            semaphore.signal()
        }
        _ = semaphore.wait(timeout: .now() + 1.5)
    }

    @objc private func handleDidEnterBackground() {
        guard isDownloadActive else { return }
        beginBackgroundTaskIfNeeded()
        startSilentAudioKeepAliveIfNeeded()
        scheduleBackgroundProcessingFallback()
    }

    @objc private func handleWillEnterForeground() {
        stopSilentAudioKeepAlive(
            deactivateSession: !OfflineDownloadBridge.shared.isMusicPlaying,
            resetFailure: false
        )
    }

    @objc private func handleAudioInterruption(_ notification: Notification) {
        guard isDownloadActive else { return }
        guard UIApplication.shared.applicationState != .active else { return }
        guard let rawType = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: rawType) else {
            return
        }
        if type == .ended {
            startSilentAudioKeepAliveIfNeeded()
        }
    }

    private func handleBackgroundProcessingTask(_ task: BGTask) {
        if isDownloadActive {
            scheduleBackgroundProcessingFallback()
        }
        task.expirationHandler = { [weak self] in
            if self?.isDownloadActive == true {
                self?.scheduleBackgroundProcessingFallback()
            }
            task.setTaskCompleted(success: false)
        }
        // Keep the BGProcessingTask open while active downloads continue, then complete.
        DispatchQueue.global(qos: .utility).async { [weak self] in
            let deadline = Date().addingTimeInterval(25)
            while self?.isDownloadActive == true && Date() < deadline {
                Thread.sleep(forTimeInterval: 1.0)
            }
            task.setTaskCompleted(success: self?.isDownloadActive == false)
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

    private func startSilentAudioKeepAliveIfNeeded() {
        audioKeepAliveQueue.async { [weak self] in
            guard let self = self else { return }
            if OfflineDownloadBridge.shared.isMusicPlaying {
                self.stopSilentAudioKeepAliveOnQueue(deactivateSession: false, resetFailure: false)
                return
            }
            if self.keepAliveFailedForBatch {
                return
            }
            if let existing = self.silentKeepAlivePlayer, existing.isPlaying {
                return
            }

            let session = AVAudioSession.sharedInstance()
            do {
                // Explicitly set .default route sharing policy and .mixWithOthers so iOS does not
                // display an empty Now Playing widget in Dynamic Island while downloads are active.
                try session.setCategory(.playback, mode: .default, policy: .default, options: [.mixWithOthers])
                try session.setActive(true, options: [])
            } catch {
                self.keepAliveFailedForBatch = true
                return
            }

            if self.silentKeepAlivePlayer == nil {
                let wavData = Self.makeSilentWavData()
                if let player = try? AVAudioPlayer(data: wavData) {
                    player.numberOfLoops = -1
                    player.volume = 0.0
                    player.prepareToPlay()
                    self.silentKeepAlivePlayer = player
                }
            }

            guard let player = self.silentKeepAlivePlayer, player.play() else {
                self.silentKeepAlivePlayer = nil
                self.keepAliveFailedForBatch = true
                return
            }
        }
    }

    private func stopSilentAudioKeepAlive(deactivateSession: Bool = true, resetFailure: Bool = false) {
        audioKeepAliveQueue.async { [weak self] in
            self?.stopSilentAudioKeepAliveOnQueue(deactivateSession: deactivateSession, resetFailure: resetFailure)
        }
    }

    private func stopSilentAudioKeepAliveOnQueue(deactivateSession: Bool, resetFailure: Bool) {
        if resetFailure {
            keepAliveFailedForBatch = false
        }
        let wasKeepAliveActive = silentKeepAlivePlayer != nil
        silentKeepAlivePlayer?.stop()
        silentKeepAlivePlayer = nil
        if wasKeepAliveActive && deactivateSession && !OfflineDownloadBridge.shared.isMusicPlaying {
            try? AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
        }
    }

    /// Generates a tiny 1-second 8 kHz 16-bit mono PCM silent WAV buffer in memory (~16 KB).
    private static func makeSilentWavData() -> Data {
        let sampleRate: UInt32 = 8000
        let numChannels: UInt16 = 1
        let bitsPerSample: UInt16 = 16
        let dataSize: UInt32 = sampleRate * UInt32(numChannels) * UInt32(bitsPerSample / 8)
        let chunkSize: UInt32 = 36 + dataSize
        let byteRate: UInt32 = sampleRate * UInt32(numChannels) * UInt32(bitsPerSample / 8)
        let blockAlign: UInt16 = numChannels * (bitsPerSample / 8)

        var data = Data(capacity: Int(44 + dataSize))
        data.append(contentsOf: [0x52, 0x49, 0x46, 0x46]) // "RIFF"
        var leChunkSize = chunkSize.littleEndian
        data.append(Data(bytes: &leChunkSize, count: 4))
        data.append(contentsOf: [0x57, 0x41, 0x56, 0x45]) // "WAVE"
        data.append(contentsOf: [0x66, 0x6D, 0x74, 0x20]) // "fmt "
        var leSubchunk1: UInt32 = UInt32(16).littleEndian
        data.append(Data(bytes: &leSubchunk1, count: 4))
        var leAudioFormat: UInt16 = UInt16(1).littleEndian // PCM
        data.append(Data(bytes: &leAudioFormat, count: 2))
        var leChannels = numChannels.littleEndian
        data.append(Data(bytes: &leChannels, count: 2))
        var leSampleRate = sampleRate.littleEndian
        data.append(Data(bytes: &leSampleRate, count: 4))
        var leByteRate = byteRate.littleEndian
        data.append(Data(bytes: &leByteRate, count: 4))
        var leBlockAlign = blockAlign.littleEndian
        data.append(Data(bytes: &leBlockAlign, count: 2))
        var leBitsPerSample = bitsPerSample.littleEndian
        data.append(Data(bytes: &leBitsPerSample, count: 2))
        data.append(contentsOf: [0x64, 0x61, 0x74, 0x61]) // "data"
        var leDataSize = dataSize.littleEndian
        data.append(Data(bytes: &leDataSize, count: 4))
        data.append(Data(count: Int(dataSize)))
        return data
    }

    @available(iOS 16.1, *)
    private static func isUpdatableActivityState(_ state: ActivityState) -> Bool {
        if #available(iOS 16.2, *) {
            return state == .active || state == .stale
        } else {
            return state == .active
        }
    }

    @available(iOS 16.1, *)
    private func enqueueLiveActivityUpdate(_ snapshot: LiveActivityUpdateSnapshot) {
        latestLiveActivitySnapshot = snapshot
        guard !isDrainingLiveActivity else { return }
        isDrainingLiveActivity = true
        Task.detached(priority: .utility) { [weak self] in
            await self?.drainLiveActivityUpdates()
        }
    }

    @available(iOS 16.1, *)
    private func drainLiveActivityUpdates() async {
        while true {
            let nextSnapshot: LiveActivityUpdateSnapshot? = await MainActor.run { [weak self] in
                guard let self = self else { return nil }
                if let snapshot = self.latestLiveActivitySnapshot {
                    self.latestLiveActivitySnapshot = nil
                    return snapshot
                } else {
                    self.isDrainingLiveActivity = false
                    return nil
                }
            }
            guard let snapshot = nextSnapshot else { return }
            await processLiveActivitySnapshot(snapshot)
        }
    }

    @available(iOS 16.1, *)
    private func processLiveActivitySnapshot(_ snapshot: LiveActivityUpdateSnapshot) async {
        let clampedProgress = min(max(snapshot.overallProgress, 0.0), 1.0)
        let normalizedTotal = max(snapshot.totalCount, snapshot.completedCount)

        let (cachedActivity, canRequestActivity): (Activity<DownloadActivityAttributes>?, Bool) = await MainActor.run { [weak self] in
            guard let self = self else { return (nil, false) }
            return (self.currentActivity, !self.activityRequestFailedForBatch)
        }

        if snapshot.isActive {
            guard ActivityAuthorizationInfo().areActivitiesEnabled else {
                await MainActor.run { [weak self] in
                    self?.currentActivity = nil
                }
                return
            }

            var targetActivity = cachedActivity
            if let existing = targetActivity, !Self.isUpdatableActivityState(existing.activityState) {
                targetActivity = nil
            }
            if targetActivity == nil {
                targetActivity = Activity<DownloadActivityAttributes>.activities.first(where: {
                    Self.isUpdatableActivityState($0.activityState)
                })
            }

            let state = DownloadActivityAttributes.ContentState(
                completedCount: snapshot.completedCount,
                totalCount: normalizedTotal,
                activeCount: snapshot.activeCount,
                progress: clampedProgress,
                trackTitle: snapshot.currentTrackTitle,
                trackArtist: snapshot.currentTrackArtist,
                isFinished: false
            )

            if let existing = targetActivity {
                if cachedActivity?.id != existing.id {
                    await MainActor.run { [weak self] in
                        self?.currentActivity = existing
                    }
                }
                if #available(iOS 16.2, *) {
                    let content = ActivityContent(
                        state: state,
                        staleDate: Date().addingTimeInterval(60)
                    )
                    await existing.update(content)
                } else {
                    await existing.update(using: state)
                }
            } else {
                await MainActor.run { [weak self] in
                    self?.currentActivity = nil
                }
                guard canRequestActivity else { return }

                let stillActive = await MainActor.run { [weak self] in
                    self?.isDownloadActive ?? false
                }
                guard stillActive else { return }

                let attributes = DownloadActivityAttributes(sessionId: UUID().uuidString)
                do {
                    let activity: Activity<DownloadActivityAttributes>
                    if #available(iOS 16.2, *) {
                        let content = ActivityContent(
                            state: state,
                            staleDate: Date().addingTimeInterval(60)
                        )
                        activity = try Activity.request(
                            attributes: attributes,
                            content: content,
                            pushType: nil
                        )
                    } else {
                        activity = try Activity.request(
                            attributes: attributes,
                            contentState: state,
                            pushType: nil
                        )
                    }
                    let stillActiveAfterRequest: Bool = await MainActor.run { [weak self] in
                        guard let self = self, self.isDownloadActive else { return false }
                        self.currentActivity = activity
                        return true
                    }
                    if !stillActiveAfterRequest {
                        if #available(iOS 16.2, *) {
                            await activity.end(nil, dismissalPolicy: .immediate)
                        } else {
                            await activity.end(dismissalPolicy: .immediate)
                        }
                    }
                } catch {
                    // ActivityKit may reject requests if system limits or permissions prevent starting.
                    await MainActor.run { [weak self] in
                        self?.activityRequestFailedForBatch = true
                    }
                }
            }
        } else {
            var allActivities = Activity<DownloadActivityAttributes>.activities
            if let current = cachedActivity, !allActivities.contains(where: { $0.id == current.id }) {
                allActivities.append(current)
            }
            await MainActor.run { [weak self] in
                self?.currentActivity = nil
            }
            let activeToEnd = allActivities.filter { $0.activityState != .dismissed }
            guard !activeToEnd.isEmpty else {
                return
            }

            for activity in activeToEnd {
                if snapshot.completedCount > 0 {
                    let finalState = DownloadActivityAttributes.ContentState(
                        completedCount: snapshot.completedCount,
                        totalCount: normalizedTotal,
                        activeCount: 0,
                        progress: 1.0,
                        trackTitle: snapshot.currentTrackTitle,
                        trackArtist: snapshot.currentTrackArtist,
                        isFinished: true
                    )
                    if #available(iOS 16.2, *) {
                        let content = ActivityContent(
                            state: finalState,
                            staleDate: Date().addingTimeInterval(60)
                        )
                        await activity.end(
                            content,
                            dismissalPolicy: .after(.now + 4)
                        )
                    } else {
                        await activity.end(
                            using: finalState,
                            dismissalPolicy: .after(.now + 4)
                        )
                    }
                } else {
                    if #available(iOS 16.2, *) {
                        await activity.end(nil, dismissalPolicy: .immediate)
                    } else {
                        await activity.end(dismissalPolicy: .immediate)
                    }
                }
            }
        }
    }
}
