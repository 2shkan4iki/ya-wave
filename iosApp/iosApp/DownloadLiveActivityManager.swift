import ActivityKit
import AVFoundation
import BackgroundTasks
import Foundation
import Shared
import UIKit

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler {
    static let shared = DownloadLiveActivityManager()
    static let backgroundTaskIdentifier = "com.yawave.app.ya-wave.manual-download"

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var silentKeepAlivePlayer: AVAudioPlayer?
    private var isDownloadActive: Bool = false
    private var currentActivityStorage: Any?
    private var pendingActivityTask: Task<Void, Never>?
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
        isDownloadActive = isActive
        let clampedProgress = min(max(overallProgress, 0.0), 1.0)
        let normalizedCompleted = Int(completedCount)
        let normalizedTotal = max(Int(totalCount), normalizedCompleted)

        if isActive {
            beginBackgroundTaskIfNeeded()
            startSilentAudioKeepAliveIfNeeded()
        } else {
            stopSilentAudioKeepAlive()
            endBackgroundTaskIfNeeded()
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
        }

        if #available(iOS 16.1, *) {
            updateLiveActivity(
                activeCount: Int(activeCount),
                completedCount: normalizedCompleted,
                totalCount: normalizedTotal,
                overallProgress: clampedProgress,
                currentTrackTitle: currentTrackTitle,
                currentTrackArtist: currentTrackArtist,
                isActive: isActive
            )
        }
    }

    @objc private func handleDidEnterBackground() {
        guard isDownloadActive else { return }
        beginBackgroundTaskIfNeeded()
        startSilentAudioKeepAliveIfNeeded()
        scheduleBackgroundProcessingFallback()
    }

    @objc private func handleAudioInterruption(_ notification: Notification) {
        guard isDownloadActive else { return }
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
        if OfflineDownloadBridge.shared.isMusicPlaying {
            stopSilentAudioKeepAlive(deactivateSession: false)
            return
        }
        if let existing = silentKeepAlivePlayer, existing.isPlaying {
            return
        }
        let session = AVAudioSession.sharedInstance()
        // Explicitly set .default route sharing policy and .mixWithOthers so iOS does not
        // display an empty Now Playing widget in Dynamic Island while downloads are active.
        try? session.setCategory(.playback, mode: .default, policy: .default, options: [.mixWithOthers])
        try? session.setActive(true, options: [])

        if silentKeepAlivePlayer == nil {
            let wavData = Self.makeSilentWavData()
            if let player = try? AVAudioPlayer(data: wavData) {
                player.numberOfLoops = -1
                player.volume = 0.0
                player.prepareToPlay()
                silentKeepAlivePlayer = player
            }
        }
        silentKeepAlivePlayer?.play()
    }

    private func stopSilentAudioKeepAlive(deactivateSession: Bool = true) {
        silentKeepAlivePlayer?.stop()
        silentKeepAlivePlayer = nil
        if deactivateSession && !OfflineDownloadBridge.shared.isMusicPlaying {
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
    private func updateLiveActivity(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Double,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Bool
    ) {
        let clampedProgress = min(max(overallProgress, 0.0), 1.0)
        let normalizedTotal = max(totalCount, completedCount)

        if isActive {
            guard ActivityAuthorizationInfo().areActivitiesEnabled else {
                currentActivity = nil
                return
            }
            if let existing = currentActivity, existing.activityState != .active {
                currentActivity = nil
            }
            if currentActivity == nil {
                currentActivity = Activity<DownloadActivityAttributes>.activities.first(where: {
                    $0.activityState == .active
                })
            }

            let state = DownloadActivityAttributes.ContentState(
                completedCount: completedCount,
                totalCount: normalizedTotal,
                activeCount: activeCount,
                progress: clampedProgress,
                trackTitle: currentTrackTitle,
                trackArtist: currentTrackArtist,
                isFinished: false
            )
            if let existing = currentActivity {
                let previous = pendingActivityTask
                pendingActivityTask = Task {
                    await previous?.value
                    if #available(iOS 16.2, *) {
                        await existing.update(ActivityContent(state: state, staleDate: nil))
                    } else {
                        await existing.update(using: state)
                    }
                }
            } else {
                let attributes = DownloadActivityAttributes(sessionId: UUID().uuidString)
                do {
                    let activity: Activity<DownloadActivityAttributes>
                    if #available(iOS 16.2, *) {
                        activity = try Activity.request(
                            attributes: attributes,
                            content: ActivityContent(state: state, staleDate: nil),
                            pushType: nil
                        )
                    } else {
                        activity = try Activity.request(
                            attributes: attributes,
                            contentState: state,
                            pushType: nil
                        )
                    }
                    currentActivity = activity
                } catch {
                    // ActivityKit may reject requests if system limits or permissions prevent starting.
                }
            }
        } else {
            var allActivities = Activity<DownloadActivityAttributes>.activities
            if let current = currentActivity, !allActivities.contains(where: { $0.id == current.id }) {
                allActivities.append(current)
            }
            currentActivity = nil
            let activeToEnd = allActivities.filter { activity in
                if #available(iOS 16.2, *) {
                    return activity.activityState == .active || activity.activityState == .stale
                } else {
                    return activity.activityState == .active
                }
            }
            guard !activeToEnd.isEmpty else {
                return
            }
            let previous = pendingActivityTask
            pendingActivityTask = Task {
                await previous?.value
                for activity in activeToEnd {
                    if completedCount > 0 {
                        let finalState = DownloadActivityAttributes.ContentState(
                            completedCount: completedCount,
                            totalCount: normalizedTotal,
                            activeCount: 0,
                            progress: 1.0,
                            trackTitle: currentTrackTitle,
                            trackArtist: currentTrackArtist,
                            isFinished: true
                        )
                        if #available(iOS 16.2, *) {
                            await activity.end(
                                ActivityContent(state: finalState, staleDate: nil),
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
}
