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
            staticCoverImage: staticCoverImage
        )
        return enriched as [AnyHashable: Any]
    }

    func clearState() {
        manager.clearActiveState()
    }
}

private final class LiquidGlassBridgeAdapter: NSObject, IosLiquidGlassHandler {
    private func uiColor(fromArgb argb: Int32, hasTint: Bool) -> UIColor? {
        guard hasTint else { return nil }
        let u = UInt32(bitPattern: argb)
        let a = CGFloat((u >> 24) & 0xFF) / 255.0
        let r = CGFloat((u >> 16) & 0xFF) / 255.0
        let g = CGFloat((u >> 8) & 0xFF) / 255.0
        let b = CGFloat(u & 0xFF) / 255.0
        return UIColor(red: r, green: g, blue: b, alpha: a)
    }

    func isLiquidGlassAvailable() -> Bool {
        YWLiquidGlassHelper.isLiquidGlassAvailable()
    }

    func createGlassView(cornerRadius: Double, tintArgb: Int32, hasTint: Bool, interactive: Bool) -> UIView {
        YWLiquidGlassHelper.createGlassView(
            withCornerRadius: CGFloat(cornerRadius),
            tintColor: uiColor(fromArgb: tintArgb, hasTint: hasTint),
            interactive: interactive
        )
    }

    func updateGlassView(view: UIView, cornerRadius: Double, tintArgb: Int32, hasTint: Bool, interactive: Bool) {
        YWLiquidGlassHelper.updateGlassView(
            view,
            cornerRadius: CGFloat(cornerRadius),
            tintColor: uiColor(fromArgb: tintArgb, hasTint: hasTint),
            interactive: interactive
        )
    }
}

@main
struct iOSApp: App {
    private let animatedArtworkAdapter = AnimatedArtworkBridgeAdapter()
    private let liquidGlassAdapter = LiquidGlassBridgeAdapter()

    init() {
        IosAnimatedArtworkBridge.shared.register(handler: animatedArtworkAdapter)
        IosLiquidGlassBridge.shared.register(handler: liquidGlassAdapter)
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
