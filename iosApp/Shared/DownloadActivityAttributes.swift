import ActivityKit
import Foundation

@available(iOS 16.1, *)
public struct DownloadActivityAttributes: ActivityAttributes {
    public struct ContentState: Codable, Hashable {
        public var completedCount: Int
        public var totalCount: Int
        public var activeCount: Int
        public var progress: Double
        public var trackTitle: String
        public var trackArtist: String
        public var isFinished: Bool

        public init(
            completedCount: Int,
            totalCount: Int,
            activeCount: Int,
            progress: Double,
            trackTitle: String,
            trackArtist: String,
            isFinished: Bool
        ) {
            self.completedCount = completedCount
            self.totalCount = totalCount
            self.activeCount = activeCount
            self.progress = progress
            self.trackTitle = trackTitle
            self.trackArtist = trackArtist
            self.isFinished = isFinished
        }
    }

    public var sessionId: String

    public init(sessionId: String) {
        self.sessionId = sessionId
    }
}
