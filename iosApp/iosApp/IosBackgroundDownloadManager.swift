import Foundation
import Shared

final class IosBackgroundDownloadManager: NSObject, URLSessionDownloadDelegate, IosBackgroundDownloadHandler {
    static let shared = IosBackgroundDownloadManager()
    static let sessionIdentifier = "com.yawave.app.ya-wave.bg-downloads"

    private static let destinationsDefaultsKey = "com.yawave.app.ya-wave.bg-downloads.destinations"

    private final class ActiveDownload {
        let taskKey: String
        let destinationPath: String
        let callback: IosBackgroundDownloadCallback
        weak var task: URLSessionDownloadTask?
        var lastProgressReportUptime: TimeInterval = 0
        var lastReportedFraction: Double = -1
        var fileMovedSuccessfully: Bool = false
        var httpStatusCode: Int = 0
        var transferErrorMessage: String?

        init(
            taskKey: String,
            destinationPath: String,
            callback: IosBackgroundDownloadCallback,
            task: URLSessionDownloadTask?
        ) {
            self.taskKey = taskKey
            self.destinationPath = destinationPath
            self.callback = callback
            self.task = task
        }
    }

    private let stateLock = NSLock()
    private let delegateQueue: OperationQueue = {
        let queue = OperationQueue()
        queue.name = "com.yawave.app.ya-wave.bg-downloads.delegate"
        queue.maxConcurrentOperationCount = 1
        queue.qualityOfService = .utility
        return queue
    }()

    private var sessionInstance: URLSession?
    private var activeDownloads: [String: ActiveDownload] = [:]
    private var backgroundSessionCompletionHandler: (() -> Void)?

    private override init() {
        super.init()
    }

    func installBridge() {
        IosBackgroundDownloadBridge.shared.register(handler: self)
        _ = ensureSession()
    }

    func handleEventsForBackgroundURLSession(
        identifier: String,
        completionHandler: @escaping () -> Void
    ) {
        guard identifier == Self.sessionIdentifier else {
            completionHandler()
            return
        }
        var previousHandler: (() -> Void)?
        stateLock.lock()
        previousHandler = backgroundSessionCompletionHandler
        backgroundSessionCompletionHandler = completionHandler
        stateLock.unlock()

        if let previous = previousHandler {
            DispatchQueue.main.async {
                previous()
            }
        }
        _ = ensureSession()
    }

    func enqueue(
        taskKey: String,
        url: String,
        headers: [String: String],
        destinationPath: String,
        callback: IosBackgroundDownloadCallback
    ) {
        guard let parsedUrl = URL(string: url) else {
            callback.onComplete(success: false, statusCode: 0, errorMessage: "Invalid download URL")
            return
        }

        var request = URLRequest(url: parsedUrl)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }

        let session = ensureSession()
        let task = session.downloadTask(with: request)
        task.taskDescription = taskKey

        var replacedTask: URLSessionDownloadTask?
        stateLock.lock()
        if let existing = activeDownloads.removeValue(forKey: taskKey) {
            replacedTask = existing.task
        }
        activeDownloads[taskKey] = ActiveDownload(
            taskKey: taskKey,
            destinationPath: destinationPath,
            callback: callback,
            task: task
        )
        persistDestinationLocked(taskKey: taskKey, destinationPath: destinationPath)
        stateLock.unlock()

        replacedTask?.cancel()
        task.resume()
    }

    func cancel(taskKey: String) {
        stateLock.lock()
        let removed = activeDownloads.removeValue(forKey: taskKey)
        removePersistedDestinationLocked(taskKey: taskKey)
        stateLock.unlock()

        removed?.task?.cancel()
    }

    func cancelAll() {
        stateLock.lock()
        let entries = Array(activeDownloads.values)
        activeDownloads.removeAll()
        clearAllPersistedDestinationsLocked()
        let currentSession = sessionInstance
        stateLock.unlock()

        for entry in entries {
            entry.task?.cancel()
        }
        currentSession?.getAllTasks { tasks in
            for task in tasks {
                task.cancel()
            }
        }
    }

    // MARK: - URLSessionDownloadDelegate

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        guard let taskKey = downloadTask.taskDescription, !taskKey.isEmpty else { return }

        var callbackToNotify: IosBackgroundDownloadCallback?
        let now = ProcessInfo.processInfo.systemUptime
        let fraction: Double = totalBytesExpectedToWrite > 0
            ? Double(totalBytesWritten) / Double(totalBytesExpectedToWrite)
            : -1.0
        let isComplete = totalBytesExpectedToWrite > 0 && totalBytesWritten >= totalBytesExpectedToWrite

        stateLock.lock()
        if let entry = activeDownloads[taskKey], entry.task === downloadTask {
            let elapsed = now - entry.lastProgressReportUptime
            let delta = (fraction >= 0 && entry.lastReportedFraction >= 0)
                ? abs(fraction - entry.lastReportedFraction)
                : 1.0
            if entry.lastProgressReportUptime == 0 || isComplete || elapsed >= 0.25 || delta >= 0.05 {
                entry.lastProgressReportUptime = now
                entry.lastReportedFraction = fraction
                callbackToNotify = entry.callback
            }
        }
        stateLock.unlock()

        callbackToNotify?.onProgress(
            downloadedBytes: totalBytesWritten,
            totalBytes: totalBytesExpectedToWrite
        )
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {
        guard let taskKey = downloadTask.taskDescription, !taskKey.isEmpty else { return }
        let statusCode = (downloadTask.response as? HTTPURLResponse)?.statusCode ?? 0

        stateLock.lock()
        let entry = activeDownloads[taskKey]
        if let entry, entry.task !== downloadTask {
            stateLock.unlock()
            return
        }
        let destinationPath = entry?.destinationPath ?? persistedDestinationLocked(taskKey: taskKey)
        stateLock.unlock()

        guard let destinationPath, !destinationPath.isEmpty else {
            stateLock.lock()
            if let entry = activeDownloads[taskKey], entry.task === downloadTask {
                entry.httpStatusCode = statusCode
                entry.fileMovedSuccessfully = false
                entry.transferErrorMessage = "Missing destination path for background download"
            }
            stateLock.unlock()
            return
        }

        if statusCode != 0 && !(200...299).contains(statusCode) {
            stateLock.lock()
            if let entry = activeDownloads[taskKey], entry.task === downloadTask {
                entry.httpStatusCode = statusCode
                entry.fileMovedSuccessfully = false
                entry.transferErrorMessage = "HTTP \(statusCode)"
            }
            stateLock.unlock()
            return
        }

        let fm = FileManager.default
        let destinationUrl = URL(fileURLWithPath: destinationPath)
        let parentDir = destinationUrl.deletingLastPathComponent()

        var moveSucceeded = false
        var moveError: String?
        do {
            try fm.createDirectory(at: parentDir, withIntermediateDirectories: true, attributes: nil)
            if fm.fileExists(atPath: destinationPath) {
                try fm.removeItem(at: destinationUrl)
            }
            try fm.moveItem(at: location, to: destinationUrl)
            moveSucceeded = true
        } catch {
            moveSucceeded = false
            moveError = error.localizedDescription
        }

        stateLock.lock()
        if let entry = activeDownloads[taskKey], entry.task === downloadTask {
            entry.httpStatusCode = statusCode
            entry.fileMovedSuccessfully = moveSucceeded
            entry.transferErrorMessage = moveError
        }
        stateLock.unlock()
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didCompleteWithError error: Error?
    ) {
        guard let taskKey = task.taskDescription, !taskKey.isEmpty else { return }

        stateLock.lock()
        if let existing = activeDownloads[taskKey] {
            guard existing.task === task else {
                stateLock.unlock()
                return
            }
            activeDownloads.removeValue(forKey: taskKey)
            removePersistedDestinationLocked(taskKey: taskKey)
            stateLock.unlock()

            let statusCode = existing.httpStatusCode != 0
                ? existing.httpStatusCode
                : ((task.response as? HTTPURLResponse)?.statusCode ?? 0)

            if let error {
                existing.callback.onComplete(
                    success: false,
                    statusCode: Int32(statusCode),
                    errorMessage: error.localizedDescription
                )
                return
            }

            if existing.fileMovedSuccessfully {
                existing.callback.onComplete(
                    success: true,
                    statusCode: Int32(statusCode),
                    errorMessage: nil
                )
            } else {
                let message = existing.transferErrorMessage
                    ?? (statusCode != 0 ? "HTTP \(statusCode)" : "Download completed without moving file")
                existing.callback.onComplete(
                    success: false,
                    statusCode: Int32(statusCode),
                    errorMessage: message
                )
            }
            return
        }
        removePersistedDestinationLocked(taskKey: taskKey)
        stateLock.unlock()
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        stateLock.lock()
        let handler = backgroundSessionCompletionHandler
        backgroundSessionCompletionHandler = nil
        stateLock.unlock()

        if let handler {
            DispatchQueue.main.async {
                handler()
            }
        }
    }

    // MARK: - Private Helpers

    private func ensureSession() -> URLSession {
        stateLock.lock()
        if let existing = sessionInstance {
            stateLock.unlock()
            return existing
        }
        let config = URLSessionConfiguration.background(withIdentifier: Self.sessionIdentifier)
        config.isDiscretionary = false
        config.sessionSendsLaunchEvents = true
        config.shouldUseExtendedBackgroundIdleMode = true
        config.waitsForConnectivity = true
        config.timeoutIntervalForRequest = 60
        config.timeoutIntervalForResource = 60 * 60
        let created = URLSession(configuration: config, delegate: self, delegateQueue: delegateQueue)
        sessionInstance = created
        stateLock.unlock()
        return created
    }

    private func persistDestinationLocked(taskKey: String, destinationPath: String) {
        var map = UserDefaults.standard.dictionary(forKey: Self.destinationsDefaultsKey) as? [String: String] ?? [:]
        map[taskKey] = destinationPath
        UserDefaults.standard.set(map, forKey: Self.destinationsDefaultsKey)
    }

    private func persistedDestinationLocked(taskKey: String) -> String? {
        let map = UserDefaults.standard.dictionary(forKey: Self.destinationsDefaultsKey) as? [String: String]
        return map?[taskKey]
    }

    private func removePersistedDestinationLocked(taskKey: String) {
        guard var map = UserDefaults.standard.dictionary(forKey: Self.destinationsDefaultsKey) as? [String: String] else {
            return
        }
        map.removeValue(forKey: taskKey)
        if map.isEmpty {
            UserDefaults.standard.removeObject(forKey: Self.destinationsDefaultsKey)
        } else {
            UserDefaults.standard.set(map, forKey: Self.destinationsDefaultsKey)
        }
    }

    private func clearAllPersistedDestinationsLocked() {
        UserDefaults.standard.removeObject(forKey: Self.destinationsDefaultsKey)
    }
}
