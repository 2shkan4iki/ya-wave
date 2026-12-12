import ActivityKit
import Foundation
import Shared
import UIKit

final class DownloadLiveActivityManager: NSObject, IosDownloadLiveActivityHandler {
    static let shared = DownloadLiveActivityManager()

    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid
    private var currentActivityStorage: Any?
    private var pendingActivityTask: Task<Void, Never>?

    private override init() {
        super.init()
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
        if isActive {
            beginBackgroundTaskIfNeeded()
        } else {
            endBackgroundTaskIfNeeded()
        }

        if #available(iOS 16.1, *) {
            updateLiveActivity(
                activeCount: Int(activeCount),
                completedCount: Int(completedCount),
                totalCount: Int(totalCount),
                overallProgress: overallProgress,
                currentTrackTitle: currentTrackTitle,
                currentTrackArtist: currentTrackArtist,
                isActive: isActive
            )
        }
    }

    private func beginBackgroundTaskIfNeeded() {
        guard backgroundTaskId == .invalid else { return }
        backgroundTaskId = UIApplication.shared.beginBackgroundTask(withName: "ya-wave.offline-download") { [weak self] in
            self?.endBackgroundTaskIfNeeded()
        }
    }

    private func endBackgroundTaskIfNeeded() {
        guard backgroundTaskId != .invalid else { return }
        let taskId = backgroundTaskId
        backgroundTaskId = .invalid
        UIApplication.shared.endBackgroundTask(taskId)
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
            guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }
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
            guard let activity = currentActivity ?? Activity<DownloadActivityAttributes>.activities.first else {
                return
            }
            currentActivity = nil
            let previous = pendingActivityTask
            pendingActivityTask = Task {
                await previous?.value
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
