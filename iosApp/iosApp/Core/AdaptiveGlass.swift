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
            content
                .contentShape(shape)
                .glassEffect(resolvedGlass, in: shape)
        } else {
            content
                .contentShape(shape)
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
        Group {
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
        .buttonBorderShape(.capsule)
        .contentShape(.interaction, Capsule())
        .contentShape(Capsule())
    }
}

// MARK: - Photos App Variable Blur Top Bar (Item 14)

struct PhotosVariableBlurRepresentable: UIViewRepresentable {
    var blurRadius: CGFloat = 20

    func makeUIView(context: Context) -> YWVariableBlurView {
        let view = YWVariableBlurView(frame: .zero)
        view.blurRadius = blurRadius
        view.normalizeEdges = true
        return view
    }

    func updateUIView(_ uiView: YWVariableBlurView, context: Context) {
        uiView.blurRadius = blurRadius
    }
}

struct PhotosVariableBlurBar: View {
    var height: CGFloat = 108
    var blurRadius: CGFloat = 20
    var tintOpacity: Double = 0.22

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        ZStack(alignment: .top) {
            PhotosVariableBlurRepresentable(blurRadius: blurRadius)
                .frame(height: height)
                .frame(maxWidth: .infinity)

            LinearGradient(
                colors: [
                    (colorScheme == .dark ? Color.black : Color(uiColor: .systemBackground))
                        .opacity(tintOpacity),
                    Color.clear,
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: height * 0.78)
        }
        .frame(height: height)
        .frame(maxWidth: .infinity)
        .allowsHitTesting(false)
    }
}

private struct PhotosTopBarBlurModifier: ViewModifier {
    var extraHeight: CGFloat
    var blurRadius: CGFloat

    func body(content: Content) -> some View {
        content
            .toolbarBackground(.hidden, for: .navigationBar)
            .overlay(alignment: .top) {
                GeometryReader { geo in
                    PhotosVariableBlurBar(
                        height: geo.safeAreaInsets.top + extraHeight,
                        blurRadius: blurRadius
                    )
                    .ignoresSafeArea(edges: .top)
                }
                .allowsHitTesting(false)
            }
    }
}

// MARK: - Zoom Navigation Transitions (Item 25)

private struct ZoomNamespaceEnvironmentKey: EnvironmentKey {
    static let defaultValue: Namespace.ID? = nil
}

private struct PrepareZoomSourceEnvironmentKey: EnvironmentKey {
    static let defaultValue: ((String) -> Void)? = nil
}

extension EnvironmentValues {
    var zoomNamespace: Namespace.ID? {
        get { self[ZoomNamespaceEnvironmentKey.self] }
        set { self[ZoomNamespaceEnvironmentKey.self] = newValue }
    }

    var prepareZoomSource: ((String) -> Void)? {
        get { self[PrepareZoomSourceEnvironmentKey.self] }
        set { self[PrepareZoomSourceEnvironmentKey.self] = newValue }
    }
}

private struct MatchedZoomSourceModifier: ViewModifier {
    let id: String
    @Environment(\.zoomNamespace) private var zoomNamespace

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *), let ns = zoomNamespace, !id.isEmpty {
            content.matchedTransitionSource(id: id, in: ns)
        } else {
            content
        }
    }
}

private struct NavigationZoomTransitionModifier: ViewModifier {
    let sourceID: String
    let namespace: Namespace.ID

    func body(content: Content) -> some View {
        if #available(iOS 18.0, *), !sourceID.isEmpty {
            content.navigationTransition(.zoom(sourceID: sourceID, in: namespace))
        } else {
            content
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

    func photosTopBarBlur(extraHeight: CGFloat = 58, blurRadius: CGFloat = 20) -> some View {
        modifier(PhotosTopBarBlurModifier(extraHeight: extraHeight, blurRadius: blurRadius))
    }

    func matchedZoomSource(id: String) -> some View {
        modifier(MatchedZoomSourceModifier(id: id))
    }

    func navigationZoomTransition(sourceID: String, in namespace: Namespace.ID) -> some View {
        modifier(NavigationZoomTransitionModifier(sourceID: sourceID, namespace: namespace))
    }

    func singleLineButtonLabel() -> some View {
        self
            .lineLimit(1)
            .minimumScaleFactor(0.78)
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
