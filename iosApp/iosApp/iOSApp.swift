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

private final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        .portrait
    }
}

/// Non-publishing lifecycle holder so `iOSApp.body` never re-evaluates on high-frequency state updates.
@MainActor
private final class AppSessionHolder: ObservableObject {
    let session: AppSessionViewModel
    let animatedArtworkAdapter: AnimatedArtworkBridgeAdapter?

    init(isPreview: Bool) {
        #if DEBUG
        if isPreview {
            self.animatedArtworkAdapter = nil
            self.session = AppSessionViewModel.previewLoggedOut()
            return
        }
        #endif

        let adapter = AnimatedArtworkBridgeAdapter()
        self.animatedArtworkAdapter = adapter
        self.session = AppSessionViewModel()
        IosAnimatedArtworkBridge.shared.register(handler: adapter)
    }
}

private struct AppearanceRootView: View {
    let session: AppSessionViewModel
    @ObservedObject var appearance: AppAppearanceObserver

    @State private var showLaunchSplash: Bool = true
    private let initialSmoothMotion: Bool
    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(session: AppSessionViewModel, appearance: AppAppearanceObserver) {
        self.session = session
        self.appearance = appearance
        self.initialSmoothMotion = session.container?.loadInitialSettings().smoothMotion ?? true
    }

    private var splashIsDark: Bool {
        switch appearance.preferredColorScheme {
        case .light: return false
        case .dark: return true
        default: return systemColorScheme != .light
        }
    }

    private var splashSmoothMotion: Bool {
        if reduceMotion { return false }
        return session.uiState?.smoothMotion ?? initialSmoothMotion
    }

    var body: some View {
        ZStack {
            ContentView(session: session, auth: session.auth)
                .environmentObject(session)
                .tint(appearance.accentColor)
                .preferredColorScheme(appearance.preferredColorScheme)

            if showLaunchSplash {
                LaunchSplashOverlay(dark: splashIsDark, smoothMotion: splashSmoothMotion) {
                    showLaunchSplash = false
                }
                .zIndex(999)
            }
        }
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    private static var isRunningForPreviews: Bool {
        #if DEBUG
        ProcessInfo.processInfo.environment["XCODE_RUNNING_FOR_PREVIEWS"] == "1"
        #else
        false
        #endif
    }

    @StateObject private var holder: AppSessionHolder

    init() {
        let preview = Self.isRunningForPreviews
        _holder = StateObject(wrappedValue: AppSessionHolder(isPreview: preview))
    }

    var body: some Scene {
        WindowGroup {
            if Self.isRunningForPreviews {
                EmptyView()
            } else {
                AppearanceRootView(
                    session: holder.session,
                    appearance: holder.session.appearance
                )
            }
        }
    }
}
