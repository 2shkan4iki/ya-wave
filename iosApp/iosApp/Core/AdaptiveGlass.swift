import SwiftUI

enum MiniPlayerMetrics {
    static let floatingHeight: CGFloat = 62
    static let floatingHorizontalPadding: CGFloat = 12
    static let floatingBottomPadding: CGFloat = 56
    static let floatingReservedInset: CGFloat = 78
}

// MARK: - Adaptive Glass Surface

private struct AdaptiveGlassModifier<S: InsettableShape>: ViewModifier {
    let shape: S
    let interactive: Bool
    let tint: Color?

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffect(resolvedGlass, in: shape)
        } else {
            content
                .background {
                    ZStack {
                        shape.fill(.ultraThinMaterial)
                        if let tint {
                            shape.fill(tint.opacity(0.16))
                        }
                    }
                }
                .overlay {
                    shape.strokeBorder(.primary.opacity(0.12), lineWidth: 0.5)
                }
                .shadow(color: .black.opacity(0.16), radius: 12, x: 0, y: 4)
        }
    }

    @available(iOS 26.0, *)
    private var resolvedGlass: Glass {
        var glass: Glass = .regular
        if let tint {
            glass = glass.tint(tint)
        }
        if interactive {
            glass = glass.interactive()
        }
        return glass
    }
}

// MARK: - Adaptive Glass Container

struct AdaptiveGlassContainer<Content: View>: View {
    let spacing: CGFloat
    @ViewBuilder let content: () -> Content

    init(spacing: CGFloat = 12, @ViewBuilder content: @escaping () -> Content) {
        self.spacing = spacing
        self.content = content
    }

    var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: spacing) {
                content()
            }
        } else {
            content()
        }
    }
}

// MARK: - Adaptive Glass Button Style

private struct AdaptiveGlassButtonStyleModifier: ViewModifier {
    let prominent: Bool

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            if prominent {
                content.buttonStyle(.glassProminent)
            } else {
                content.buttonStyle(.glass)
            }
        } else {
            if prominent {
                content.buttonStyle(.borderedProminent)
            } else {
                content.buttonStyle(.bordered)
            }
        }
    }
}

// MARK: - iOS 16–18 Floating Mini-Player Safe Area Inset

private struct MiniPlayerSafeAreaModifier: ViewModifier {
    let isVisible: Bool

    func body(content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content
        } else {
            content.safeAreaInset(edge: .bottom, spacing: 0) {
                if isVisible {
                    Color.clear
                        .frame(height: MiniPlayerMetrics.floatingReservedInset)
                        .allowsHitTesting(false)
                }
            }
        }
    }
}

extension View {
    func adaptiveGlass<S: InsettableShape>(
        in shape: S,
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(AdaptiveGlassModifier(shape: shape, interactive: interactive, tint: tint))
    }

    func adaptiveGlassButtonStyle(prominent: Bool = false) -> some View {
        modifier(AdaptiveGlassButtonStyleModifier(prominent: prominent))
    }

    func miniPlayerSafeAreaPadding(isVisible: Bool) -> some View {
        modifier(MiniPlayerSafeAreaModifier(isVisible: isVisible))
    }
}

#if DEBUG
#Preview("Adaptive Glass Surfaces") {
    ZStack {
        LinearGradient(
            colors: [
                Color(red: 0.48, green: 0.25, blue: 0.88),
                Color(red: 0.14, green: 0.38, blue: 0.72),
                Color(red: 0.08, green: 0.09, blue: 0.16),
            ],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
        .ignoresSafeArea()

        VStack(spacing: 20) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Adaptive Glass Card")
                    .font(.headline)
                Text("Liquid Glass on iOS 26+ with ultraThinMaterial fallback on iOS 16–18.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(18)
            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 22, style: .continuous))

            AdaptiveGlassContainer(spacing: 12) {
                HStack(spacing: 12) {
                    Image(systemName: "waveform")
                        .font(.title3.weight(.semibold))
                        .frame(width: 48, height: 48)
                        .adaptiveGlass(in: Circle(), interactive: true, tint: .purple)

                    Text("Interactive Pill")
                        .font(.subheadline.weight(.semibold))
                        .padding(.horizontal, 18)
                        .frame(height: 48)
                        .adaptiveGlass(in: Capsule(), interactive: true)
                }
            }

            HStack(spacing: 12) {
                Button("Glass") {}
                    .controlSize(.large)
                    .adaptiveGlassButtonStyle(prominent: false)

                Button("Prominent") {}
                    .controlSize(.large)
                    .adaptiveGlassButtonStyle(prominent: true)
            }
        }
        .padding(24)
    }
    .preferredColorScheme(.dark)
}
#endif
