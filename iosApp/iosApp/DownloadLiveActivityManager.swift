import ActivityKit
import AVFoundation
import BackgroundTasks
import Foundation
import Shared
import UIKit
import UserNotifications

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler, UNUserNotificationCenterDelegate {
    static let shared = DownloadLiveActivityManager()
    static let backgroundTaskIdentifier = "com.yawave.app.ya-wave.manual-download"
    private static let progressNotificationIdentifier = "yawave.download.progress"
    private static let completeNotificationIdentifier = "yawave.download.complete"

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var silentKeepAlivePlayer: AVAudioPlayer?
    private var isDownloadActive: Bool = false
    private var currentActivityStorage: Any?
    private var pendingActivityTask: Task<Void, Never>?
    private var bgTaskRegistered: Bool = false
    private var hadLiveActivityForCurrentBatch: Bool = false
    private var lastProgressNotificationDate: Date = .distantPast
    private var lastProgressNotificationPercent: Int = -1
    private var lastProgressNotificationCompleted: Int = -1
    private var progressNotificationGeneration: Int = 0

    private override init() {
        super.init()
        let center = UNUserNotificationCenter.current()
        if center.delegate == nil {
            center.delegate = self
        }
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
        let wasActive = isDownloadActive
        isDownloadActive = isActive
        let clampedProgress = min(max(overallProgress, 0.0), 1.0)
        let normalizedCompleted = Int(completedCount)
        let normalizedTotal = max(Int(totalCount), normalizedCompleted)

        if isActive {
            beginBackgroundTaskIfNeeded()
            startSilentAudioKeepAliveIfNeeded()
            if !wasActive {
                hadLiveActivityForCurrentBatch = false
                requestNotificationAuthorizationIfNeeded()
            }
        } else {
            progressNotificationGeneration += 1
            stopSilentAudioKeepAlive()
            endBackgroundTaskIfNeeded()
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
        }

        var liveActivitiesActive = false
        if #available(iOS 16.1, *) {
            liveActivitiesActive = updateLiveActivity(
                activeCount: Int(activeCount),
                completedCount: normalizedCompleted,
                totalCount: normalizedTotal,
                overallProgress: clampedProgress,
                currentTrackTitle: currentTrackTitle,
                currentTrackArtist: currentTrackArtist,
                isActive: isActive
            )
        }

        updateLocalNotifications(
            completedCount: normalizedCompleted,
            totalCount: normalizedTotal,
            overallProgress: clampedProgress,
            currentTrackTitle: currentTrackTitle,
            currentTrackArtist: currentTrackArtist,
            isActive: isActive,
            liveActivitiesActive: liveActivitiesActive
        )

        if !isActive {
            hadLiveActivityForCurrentBatch = false
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        let isCompletion = notification.request.identifier == Self.completeNotificationIdentifier
        if #available(iOS 14.0, *) {
            completionHandler(isCompletion ? [.banner, .list, .sound] : [.banner, .list])
        } else {
            completionHandler(isCompletion ? [.alert, .sound] : [.alert])
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        if response.notification.request.identifier.hasPrefix("yawave.download.") {
            DispatchQueue.main.async {
                DeepLinkBus.shared.emit(url: "yandexmusic://offline")
            }
        }
        completionHandler()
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
        if let existing = silentKeepAlivePlayer, existing.isPlaying {
            return
        }
        let session = AVAudioSession.sharedInstance()
        // Only configure .mixWithOthers if AudioPlayer hasn't already activated playback,
        // so we never interrupt music playback in YaWave or in other apps.
        if session.category != .playback {
            try? session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
        }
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

    private func stopSilentAudioKeepAlive() {
        silentKeepAlivePlayer?.stop()
        silentKeepAlivePlayer = nil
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

    private func requestNotificationAuthorizationIfNeeded() {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            guard settings.authorizationStatus == .notDetermined else { return }
            center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
        }
    }

    private func updateLocalNotifications(
        completedCount: Int,
        totalCount: Int,
        overallProgress: Double,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Bool,
        liveActivitiesActive: Bool
    ) {
        let center = UNUserNotificationCenter.current()
        if isActive {
            if liveActivitiesActive {
                removeProgressNotification(center: center)
                return
            }
            let percent = Int((overallProgress * 100.0).rounded()).clamped(to: 0...100)
            let now = Date()
            let shouldPost = lastProgressNotificationPercent < 0
                || completedCount != lastProgressNotificationCompleted
                || abs(percent - lastProgressNotificationPercent) >= 5
                || now.timeIntervalSince(lastProgressNotificationDate) >= 1.5
            guard shouldPost else { return }

            lastProgressNotificationDate = now
            lastProgressNotificationPercent = percent
            lastProgressNotificationCompleted = completedCount

            let trackLabel = [
                currentTrackArtist.trimmingCharacters(in: .whitespacesAndNewlines),
                currentTrackTitle.trimmingCharacters(in: .whitespacesAndNewlines)
            ].filter { !$0.isEmpty }.joined(separator: " — ")

            let content = UNMutableNotificationContent()
            content.title = totalCount > 1
                ? "Скачивание треков (\(completedCount)/\(totalCount))"
                : "Скачивание трека"
            content.body = trackLabel.isEmpty ? "\(percent)%" : "\(trackLabel) • \(percent)%"
            content.sound = nil
            if #available(iOS 15.0, *) {
                content.interruptionLevel = .passive
            }

            let request = UNNotificationRequest(
                identifier: Self.progressNotificationIdentifier,
                content: content,
                trigger: nil
            )
            let gen = progressNotificationGeneration
            center.getNotificationSettings { [weak self] settings in
                guard Self.isNotificationAuthorized(settings.authorizationStatus) else { return }
                DispatchQueue.main.async {
                    guard let self = self,
                          self.isDownloadActive,
                          self.progressNotificationGeneration == gen else { return }
                    center.add(request) { _ in }
                }
            }
            return
        }

        removeProgressNotification(center: center)
        lastProgressNotificationDate = .distantPast
        lastProgressNotificationPercent = -1
        lastProgressNotificationCompleted = -1

        guard completedCount > 0 else { return }
        let appNotActive = UIApplication.shared.applicationState != .active
        guard appNotActive || !liveActivitiesActive else { return }

        let isSingleTrack = completedCount == 1 && totalCount <= 1
        let trackLabel = [
            currentTrackArtist.trimmingCharacters(in: .whitespacesAndNewlines),
            currentTrackTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        ].filter { !$0.isEmpty }.joined(separator: " — ")

        let content = UNMutableNotificationContent()
        content.title = isSingleTrack ? "Трек скачан" : "Загрузка завершена"
        content.body = (completedCount == 1 && !trackLabel.isEmpty)
            ? trackLabel
            : "Скачано треков: \(completedCount)"
        content.sound = .default

        let request = UNNotificationRequest(
            identifier: Self.completeNotificationIdentifier,
            content: content,
            trigger: nil
        )
        center.getNotificationSettings { settings in
            guard Self.isNotificationAuthorized(settings.authorizationStatus) else { return }
            center.add(request) { _ in }
        }
    }

    private func removeProgressNotification(center: UNUserNotificationCenter) {
        progressNotificationGeneration += 1
        center.removeDeliveredNotifications(withIdentifiers: [Self.progressNotificationIdentifier])
        center.removePendingNotificationRequests(withIdentifiers: [Self.progressNotificationIdentifier])
    }

    private static func isNotificationAuthorized(_ status: UNAuthorizationStatus) -> Bool {
        switch status {
        case .authorized, .provisional, .ephemeral:
            return true
        default:
            return false
        }
    }

    @available(iOS 16.1, *)
    @discardableResult
    private func updateLiveActivity(
        activeCount: Int,
        completedCount: Int,
        totalCount: Int,
        overallProgress: Double,
        currentTrackTitle: String,
        currentTrackArtist: String,
        isActive: Bool
    ) -> Bool {
        let clampedProgress = min(max(overallProgress, 0.0), 1.0)
        let normalizedTotal = max(totalCount, completedCount)

        if isActive {
            guard ActivityAuthorizationInfo().areActivitiesEnabled else {
                currentActivity = nil
                return false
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
                hadLiveActivityForCurrentBatch = true
                let previous = pendingActivityTask
                pendingActivityTask = Task {
                    await previous?.value
                    if #available(iOS 16.2, *) {
                        await existing.update(ActivityContent(state: state, staleDate: nil))
                    } else {
                        await existing.update(using: state)
                    }
                }
                return true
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
                    hadLiveActivityForCurrentBatch = true
                    return true
                } catch {
                    // ActivityKit may reject requests if system limits or permissions prevent starting.
                    return false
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
            let wasLiveActivityActive = hadLiveActivityForCurrentBatch || !activeToEnd.isEmpty
            guard !activeToEnd.isEmpty else {
                return wasLiveActivityActive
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
            return wasLiveActivityActive
        }
    }
}

private extension Comparable {
    func clamped(to limits: ClosedRange<Self>) -> Self {
        min(max(self, limits.lowerBound), limits.upperBound)
    }
}
