import SwiftUI
import UIKit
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
}

@main
struct iOSApp: App {
    private static var isRunningForPreviews: Bool {
        #if DEBUG
        ProcessInfo.processInfo.environment["XCODE_RUNNING_FOR_PREVIEWS"] == "1"
        #else
        false
        #endif
    }

    private let animatedArtworkAdapter: AnimatedArtworkBridgeAdapter?
    @StateObject private var session: AppSessionViewModel

    init() {
        #if DEBUG
        if Self.isRunningForPreviews {
            self.animatedArtworkAdapter = nil
            _session = StateObject(wrappedValue: AppSessionViewModel.previewLoggedOut())
            return
        }
        #endif

        let adapter = AnimatedArtworkBridgeAdapter()
        self.animatedArtworkAdapter = adapter
        _session = StateObject(wrappedValue: AppSessionViewModel())
        IosAnimatedArtworkBridge.shared.register(handler: adapter)
    }

    var body: some Scene {
        WindowGroup {
            if Self.isRunningForPreviews {
                EmptyView()
            } else {
                ContentView()
                    .environmentObject(session)
                    .tint(session.accentColor)
                    .preferredColorScheme(session.preferredColorScheme)
            }
        }
    }
}
