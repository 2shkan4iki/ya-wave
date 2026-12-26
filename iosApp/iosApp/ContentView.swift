import UIKit
import SwiftUI
import Shared

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Self.Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Self.Context) {}
}

private final class ThemeModeObserver: ObservableObject {
    @Published var colorScheme: ColorScheme?

    init() {
        colorScheme = Self.mapColorScheme(IosPlatformThemeBridge.shared.currentThemeMode)
        IosPlatformThemeBridge.shared.setOnThemeModeChanged { [weak self] mode in
            let next = Self.mapColorScheme(mode)
            DispatchQueue.main.async {
                guard let self = self, self.colorScheme != next else { return }
                self.colorScheme = next
            }
        }
    }

    deinit {
        IosPlatformThemeBridge.shared.setOnThemeModeChanged(callback: nil)
    }

    private static func mapColorScheme(_ mode: ThemeMode) -> ColorScheme? {
        if mode == .dark { return .dark }
        if mode == .light { return .light }
        return nil
    }
}

struct ContentView: View {
    @StateObject private var themeObserver = ThemeModeObserver()

    var body: some View {
        ComposeView()
            .ignoresSafeArea()
            .preferredColorScheme(themeObserver.colorScheme)
    }
}
