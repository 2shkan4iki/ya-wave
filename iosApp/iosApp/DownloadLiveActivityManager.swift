import AVFoundation
import BackgroundTasks
import Foundation
import Shared
import UIKit

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler {
    static let shared = DownloadLiveActivityManager()
    static let backgroundTaskIdentifier = "com.yawave.app.ya-wave.manual-download"

    private let audioKeepAliveQueue = DispatchQueue(label: "com.yawave.download.audio-keepalive", qos: .utility)
    private let bgTaskLock = NSLock()
    private var activeBgTaskSemaphore: DispatchSemaphore?
    private var downloadActiveFlag: Bool = false

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var silentKeepAlivePlayer: AVAudioPlayer?
    private var keepAliveFailedForBatch: Bool = false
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
        bgTaskLock.lock()
        downloadActiveFlag = isActive
        bgTaskLock.unlock()

        if isNewBatch {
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
            signalActiveBgTaskWaiter()
            stopSilentAudioKeepAlive(deactivateSession: true, resetFailure: true)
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
        stopSilentAudioKeepAlive(deactivateSession: true, resetFailure: true)
        endBackgroundTaskIfNeeded()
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
        if isDownloadActiveThreadSafe() {
            scheduleBackgroundProcessingFallback()
        }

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
        let activeNow = downloadActiveFlag
        if activeNow {
            activeBgTaskSemaphore = semaphore
        }
        bgTaskLock.unlock()

        if !activeNow {
            finishTask(true)
            return
        }

        task.expirationHandler = { [weak self] in
            if self?.isDownloadActiveThreadSafe() == true {
                self?.scheduleBackgroundProcessingFallback()
            }
            semaphore.signal()
            finishTask(false)
        }

        DispatchQueue.global(qos: .utility).async { [weak self] in
            _ = semaphore.wait(timeout: .now() + 25)
            let success = self?.isDownloadActiveThreadSafe() == false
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
}
