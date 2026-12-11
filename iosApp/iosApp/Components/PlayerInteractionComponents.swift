import SwiftUI

// MARK: - Animated Skip Arrows Icon (Item 20)

enum SkipDirection {
    case previous
    case next
}

private struct SkipTriangleShape: Shape {
    let pointsRight: Bool

    func path(in rect: CGRect) -> Path {
        var path = Path()
        if pointsRight {
            path.move(to: CGPoint(x: rect.minX, y: rect.minY))
            path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
            path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        } else {
            path.move(to: CGPoint(x: rect.maxX, y: rect.minY))
            path.addLine(to: CGPoint(x: rect.minX, y: rect.midY))
            path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        }
        path.closeSubpath()
        return path
    }
}

/// Renders double-triangle skip glyphs whose arrows visibly slide in the skip direction on each tap.
struct AnimatedSkipIcon: View {
    let direction: SkipDirection
    let trigger: Int
    var size: CGFloat = 22
    var tint: Color = .primary

    @State private var shiftProgress: CGFloat = 0

    private var pointsRight: Bool { direction == .next }
    private var sign: CGFloat { pointsRight ? 1 : -1 }

    var body: some View {
        let triW = size * 0.44
        let triH = size * 0.68
        let spacing = triW * 0.86
        let offsetShift = shiftProgress * spacing * sign

        ZStack {
            // Trailing triangle emerging from behind
            triangle(width: triW, height: triH)
                .scaleEffect(0.35 + 0.65 * shiftProgress)
                .opacity(Double(shiftProgress))
                .offset(x: (-spacing * 1.35 * sign) + offsetShift)

            // Rear triangle moving to front slot
            triangle(width: triW, height: triH)
                .offset(x: (-spacing * 0.5 * sign) + offsetShift)

            // Front triangle moving out and fading
            triangle(width: triW, height: triH)
                .scaleEffect(1.0 - 0.35 * shiftProgress)
                .opacity(Double(1.0 - shiftProgress))
                .offset(x: (spacing * 0.5 * sign) + offsetShift)
        }
        .frame(width: size * 1.15, height: size)
        .clipped()
        .onChange(of: trigger) { _ in
            let capturedTrigger = trigger
            shiftProgress = 0
            withAnimation(.spring(response: 0.28, dampingFraction: 0.78)) {
                shiftProgress = 1
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.30) {
                guard trigger == capturedTrigger else { return }
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) {
                    shiftProgress = 0
                }
            }
        }
    }

    private func triangle(width: CGFloat, height: CGFloat) -> some View {
        SkipTriangleShape(pointsRight: pointsRight)
            .fill(tint)
            .frame(width: width, height: height)
    }
}

// MARK: - Track Swipe Deck (Item 9)

/// Horizontal interactive deck showing previous, current, and next track slots while swiping.
struct TrackSwipeDeck<Content: View>: View {
    let trackKey: String
    let canSwipePrevious: Bool
    let canSwipeNext: Bool
    let spacing: CGFloat
    let onPrevious: () -> Void
    let onNext: () -> Void
    let onTap: (() -> Void)?
    @ViewBuilder let content: (_ relativeOffset: Int) -> Content

    @State private var dragX: CGFloat = 0
    @State private var isDraggingHorizontally: Bool = false
    @State private var isCommitting: Bool = false
    @State private var suppressTapUntil: Date = .distantPast

    init(
        trackKey: String,
        canSwipePrevious: Bool,
        canSwipeNext: Bool,
        spacing: CGFloat = 16,
        onPrevious: @escaping () -> Void,
        onNext: @escaping () -> Void,
        onTap: (() -> Void)? = nil,
        @ViewBuilder content: @escaping (_ relativeOffset: Int) -> Content
    ) {
        self.trackKey = trackKey
        self.canSwipePrevious = canSwipePrevious
        self.canSwipeNext = canSwipeNext
        self.spacing = spacing
        self.onPrevious = onPrevious
        self.onNext = onNext
        self.onTap = onTap
        self.content = content
    }

    var body: some View {
        GeometryReader { geo in
            let width = max(1, geo.size.width)
            let step = width + spacing

            ZStack {
                if canSwipePrevious && dragX > 1 {
                    content(-1)
                        .frame(width: width)
                        .offset(x: -step + dragX)
                }

                content(0)
                    .frame(width: width)
                    .offset(x: dragX)

                if canSwipeNext && dragX < -1 {
                    content(1)
                        .frame(width: width)
                        .offset(x: step + dragX)
                }
            }
            .frame(width: width, height: geo.size.height)
            .clipped()
            .contentShape(Rectangle())
            .highPriorityGesture(
                DragGesture(minimumDistance: 10, coordinateSpace: .local)
                    .onChanged { value in
                        guard !isCommitting else { return }
                        let dx = value.translation.width
                        let dy = value.translation.height
                        if !isDraggingHorizontally {
                            guard abs(dx) > abs(dy) * 1.15 && abs(dx) > 10 else {
                                return
                            }
                            isDraggingHorizontally = true
                        }
                        suppressTapUntil = Date().addingTimeInterval(0.35)
                        if dx > 0 && !canSwipePrevious {
                            dragX = dx * 0.22
                        } else if dx < 0 && !canSwipeNext {
                            dragX = dx * 0.22
                        } else {
                            dragX = dx
                        }
                    }
                    .onEnded { value in
                        guard !isCommitting else { return }
                        guard isDraggingHorizontally else {
                            if dragX != 0 {
                                withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                                    dragX = 0
                                }
                            }
                            return
                        }
                        isDraggingHorizontally = false
                        suppressTapUntil = Date().addingTimeInterval(0.35)
                        let predicted = value.predictedEndTranslation.width
                        let threshold = min(96, width * 0.26)
                        if (dragX < -threshold || predicted < -width * 0.45) && canSwipeNext {
                            isCommitting = true
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.86)) {
                                dragX = -step
                            }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.16) {
                                var tx = Transaction()
                                tx.disablesAnimations = true
                                withTransaction(tx) {
                                    dragX = 0
                                }
                                isCommitting = false
                                onNext()
                            }
                        } else if (dragX > threshold || predicted > width * 0.45) && canSwipePrevious {
                            isCommitting = true
                            withAnimation(.spring(response: 0.26, dampingFraction: 0.86)) {
                                dragX = step
                            }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.16) {
                                var tx = Transaction()
                                tx.disablesAnimations = true
                                withTransaction(tx) {
                                    dragX = 0
                                }
                                isCommitting = false
                                onPrevious()
                            }
                        } else {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                                dragX = 0
                            }
                        }
                    }
            )
            .optionalTapGesture(action: onTap.map { tapHandler in
                {
                    if !isDraggingHorizontally && !isCommitting && Date() >= suppressTapUntil {
                        tapHandler()
                    }
                }
            })
            .onChange(of: trackKey) { _ in
                isCommitting = false
                if dragX != 0 {
                    var tx = Transaction()
                    tx.disablesAnimations = true
                    withTransaction(tx) {
                        dragX = 0
                    }
                }
            }
        }
    }
}

private extension View {
    @ViewBuilder
    func optionalTapGesture(action: (() -> Void)?) -> some View {
        if let action {
            self.onTapGesture(perform: action)
        } else {
            self
        }
    }
}
