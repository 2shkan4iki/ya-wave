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
    private let animatedArtworkAdapter = AnimatedArtworkBridgeAdapter()

    init() {
        IosAnimatedArtworkBridge.shared.register(handler: animatedArtworkAdapter)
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
    }
}
