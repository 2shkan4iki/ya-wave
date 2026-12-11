import SwiftUI
import UIKit
import Shared

extension Color {
    static let yaWaveDefaultAccent = Color(
        red: 155.0 / 255.0,
        green: 107.0 / 255.0,
        blue: 255.0 / 255.0
    )

    init(rgb: RgbColor) {
        self.init(
            red: Double(rgb.r) / 255.0,
            green: Double(rgb.g) / 255.0,
            blue: Double(rgb.b) / 255.0
        )
    }

    init?(hex: String) {
        guard let rgb = AccentColorMath.shared.parseHexRgb(hex: hex) else {
            return nil
        }
        self.init(rgb: rgb)
    }
}

enum YaWaveColors {
    static func accentColor(for state: AppUiState?) -> Color {
        guard let state else { return .yaWaveDefaultAccent }
        if let rgb = AccentColorMath.shared.resolveEffectiveAccentRgb(
            trackColorAccent: state.trackColorAccent,
            accentColorHex: state.accentColorHex,
            trackColor: state.player.currentTrack?.color
        ) {
            return Color(rgb: rgb)
        }
        return .yaWaveDefaultAccent
    }

    static func preferredColorScheme(for mode: ThemeMode) -> ColorScheme? {
        switch mode {
        case .system:
            return nil
        case .light:
            return .light
        case .dark:
            return .dark
        }
    }

    static func auraPalette(for rgb: RgbColor?) -> [Color] {
        let baseRgb = rgb
            ?? AccentColorMath.shared.parseHexRgb(hex: AccentColorMath.shared.DEFAULT_ACCENT_HEX)
            ?? RgbColor(r: 155, g: 107, b: 255)
        return AccentColorMath.shared.paletteFromColor(rgb: baseRgb).map(Color.init(rgb:))
    }

    static func contrastingForeground(for color: Color) -> Color {
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        guard UIColor(color).getRed(&r, green: &g, blue: &b, alpha: &a) else {
            return .white
        }
        let luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return luminance > 0.55 ? .black : .white
    }

    static func contrastingForeground(for rgb: RgbColor?) -> Color {
        guard let rgb else { return .white }
        return contrastingForeground(for: Color(rgb: rgb))
    }
}
