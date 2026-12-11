import SwiftUI

// MARK: - Pre-sampled YaWave 512x512 Soundwave Path (Ported from desktop SplashScreen.kt)

private struct PreSampledSplashWave {
    let x: [CGFloat]
    let y: [CGFloat]
    let cumLen: [CGFloat]
    let totalLen: CGFloat

    static let shared: PreSampledSplashWave = {
        var xs: [CGFloat] = []
        var ys: [CGFloat] = []
        xs.reserveCapacity(300)
        ys.reserveCapacity(300)

        func lerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat { a + (b - a) * t }

        func addLine(_ x0: CGFloat, _ y0: CGFloat, _ x1: CGFloat, _ y1: CGFloat, steps: Int = 12) {
            for i in 1...steps {
                let t = CGFloat(i) / CGFloat(steps)
                xs.append(lerp(x0, x1, t))
                ys.append(lerp(y0, y1, t))
            }
        }

        func addArc(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ a0Deg: CGFloat, _ a1Deg: CGFloat, steps: Int = 16) {
            let a0 = a0Deg * .pi / 180.0
            let a1 = a1Deg * .pi / 180.0
            for i in 1...steps {
                let a = lerp(a0, a1, CGFloat(i) / CGFloat(steps))
                xs.append(cx + cos(a) * r)
                ys.append(cy + sin(a) * r)
            }
        }

        xs.append(64); ys.append(256)
        addLine(64, 256, 104, 256, steps: 8)
        addArc(104, 276, 20, -90, 0, steps: 10)
        addLine(124, 276, 124, 292, steps: 6)
        addArc(144, 292, 20, 180, 0, steps: 16)
        addLine(164, 292, 164, 196, steps: 16)
        addArc(184, 196, 20, 180, 360, steps: 16)
        addLine(204, 196, 204, 376, steps: 24)
        addArc(224, 376, 20, 180, 0, steps: 16)
        addLine(244, 376, 244, 120, steps: 30)
        addArc(264, 120, 20, 180, 360, steps: 16)
        addLine(284, 120, 284, 336, steps: 26)
        addArc(304, 336, 20, 180, 0, steps: 16)
        addLine(324, 336, 324, 184, steps: 20)
        addArc(344, 184, 20, 180, 360, steps: 16)
        addLine(364, 184, 364, 284, steps: 16)
        addArc(384, 284, 20, 180, 0, steps: 16)
        addLine(404, 284, 404, 276, steps: 4)
        addArc(424, 276, 20, 180, 270, steps: 10)
        addLine(424, 256, 448, 256, steps: 8)

        var cum: [CGFloat] = Array(repeating: 0, count: xs.count)
        var total: CGFloat = 0
        for i in 0..<xs.count {
            if i > 0 {
                total += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            }
            cum[i] = total
        }
        return PreSampledSplashWave(x: xs, y: ys, cumLen: cum, totalLen: total)
    }()
}

// MARK: - Keyframe Timeline (Ported from desktop SplashScreen.kt)

private struct SplashFrameState {
    let logoScale: CGFloat
    let logoAlpha: CGFloat
    let glowIntensity: CGFloat
    let unfold: CGFloat
    let waveAmp: CGFloat
    let ripple: CGFloat
    let ringAlpha: CGFloat
    let shimmerPos: CGFloat
    let rotationDeg: CGFloat
    let isHoldPhase: Bool
}

private func splashLerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat { a + (b - a) * t }

private func splashEaseOutCubic(_ x: CGFloat) -> CGFloat {
    let t = min(max(x, 0), 1)
    return 1 - pow(1 - t, 3)
}

private func splashEaseOutQuart(_ x: CGFloat) -> CGFloat {
    let t = min(max(x, 0), 1)
    return 1 - pow(1 - t, 4)
}

private func splashEaseInOutCubic(_ x: CGFloat) -> CGFloat {
    let t = min(max(x, 0), 1)
    return t < 0.5 ? 4 * t * t * t : 1 - pow(-2 * t + 2, 3) / 2
}

private func evaluateSplashFrame(progress rawT: CGFloat) -> SplashFrameState {
    let t = min(max(rawT, 0), 1)
    if t < 0.04 {
        return SplashFrameState(
            logoScale: 0.28,
            logoAlpha: 0,
            glowIntensity: 0,
            unfold: 0,
            waveAmp: 0,
            ripple: 0,
            ringAlpha: 0,
            shimmerPos: -1,
            rotationDeg: -5.5,
            isHoldPhase: false
        )
    }

    if t < 0.34 {
        let u = (t - 0.04) / 0.30
        let eo = splashEaseOutCubic(u)
        let alphaIn = min(max(u / 0.16, 0), 1)
        return SplashFrameState(
            logoScale: splashLerp(0.28, 2.35, eo),
            logoAlpha: alphaIn,
            glowIntensity: splashLerp(0.30, 1.0, eo) * alphaIn,
            unfold: splashEaseOutQuart(min(max(u / 0.85, 0), 1)),
            waveAmp: splashLerp(0.32, 0.14, eo),
            ripple: eo,
            ringAlpha: sin(u * .pi) * 0.55,
            shimmerPos: -1,
            rotationDeg: splashLerp(-5.5, -1.2, eo),
            isHoldPhase: false
        )
    }

    if t < 0.58 {
        let u = (t - 0.34) / 0.24
        let eio = splashEaseInOutCubic(u)
        return SplashFrameState(
            logoScale: splashLerp(2.35, 1.0, eio),
            logoAlpha: 1,
            glowIntensity: pow(1 - u, 1.65),
            unfold: 1,
            waveAmp: splashLerp(0.14, 0, eio),
            ripple: splashLerp(1.0, 1.6, eio),
            ringAlpha: (1 - eio) * 0.28,
            shimmerPos: -1,
            rotationDeg: splashLerp(-1.2, 0, eio),
            isHoldPhase: false
        )
    }

    if t < 0.92 {
        let u = (t - 0.58) / 0.34
        let settle = 1 - 0.015 * sin(u * .pi)
        let landU = min(max(u / 0.38, 0), 1)
        let shimmerPos: CGFloat = u < 0.72 ? splashLerp(-0.2, 1.2, splashEaseInOutCubic(u / 0.72)) : -1
        return SplashFrameState(
            logoScale: settle,
            logoAlpha: 1,
            glowIntensity: 0,
            unfold: 1,
            waveAmp: 0,
            ripple: landU,
            ringAlpha: (1 - landU) * (1 - landU) * 0.32,
            shimmerPos: shimmerPos,
            rotationDeg: 0,
            isHoldPhase: true
        )
    }

    let u = min(max((t - 0.92) / 0.08, 0), 1)
    return SplashFrameState(
        logoScale: splashLerp(1.0, 0.92, u),
        logoAlpha: min(max(1 - u, 0), 1),
        glowIntensity: 0,
        unfold: 1,
        waveAmp: 0,
        ripple: 1,
        ringAlpha: 0,
        shimmerPos: -1,
        rotationDeg: 0,
        isHoldPhase: false
    )
}

// MARK: - Native Launch Splash Overlay (Item 28)

struct LaunchSplashOverlay: View {
    let dark: Bool
    let onFinished: () -> Void

    @State private var startTime: Date?
    @State private var isFinished: Bool = false

    private let videoDuration: TimeInterval = 2.6
    private let fadeDuration: TimeInterval = 0.20

    var body: some View {
        if !isFinished {
            TimelineView(.animation) { timeline in
                let elapsed = startTime.map { max(0, timeline.date.timeIntervalSince($0)) } ?? 0
                let progress = CGFloat(min(elapsed / videoDuration, 1.0))
                let fadeProgress: CGFloat = elapsed > videoDuration
                    ? CGFloat(min((elapsed - videoDuration) / fadeDuration, 1.0))
                    : 0
                let overlayAlpha = Double(max(0, 1.0 - fadeProgress))

                splashCanvas(progress: progress, dark: dark)
                    .background(dark ? Color.black : Color.white)
                    .opacity(overlayAlpha)
                    .ignoresSafeArea()
                    .onAppear {
                        if startTime == nil {
                            startTime = Date()
                        }
                    }
                    .onChange(of: timeline.date) { now in
                        guard let start = startTime, !isFinished else { return }
                        if now.timeIntervalSince(start) >= (videoDuration + fadeDuration) {
                            isFinished = true
                            onFinished()
                        }
                    }
            }
            .allowsHitTesting(true)
        }
    }

    private func splashCanvas(progress: CGFloat, dark: Bool) -> some View {
        Canvas { ctx, size in
            let frame = evaluateSplashFrame(progress: progress)
            let cx = size.width * 0.5
            let cy = size.height * 0.5
            let baseLogoSize = min(min(size.width, size.height) * 0.34, 180)
            let s = (baseLogoSize / 512.0) * frame.logoScale

            // Acoustic rings
            if frame.ringAlpha > 0.004 {
                let ringBase = baseLogoSize * 0.42
                let radius = ringBase + frame.ripple * baseLogoSize * 1.15
                let ringColor = (dark ? Color(red: 0.72, green: 0.55, blue: 1.0) : Color(red: 0.54, green: 0.34, blue: 0.96))
                    .opacity(Double(frame.ringAlpha))
                let ringPath = Path(ellipseIn: CGRect(x: cx - radius, y: cy - radius, width: radius * 2, height: radius * 2))
                ctx.stroke(ringPath, with: .color(ringColor), lineWidth: 2.0)
            }

            // Bloom Aura
            if frame.glowIntensity > 0.005 {
                let glowRadius = max(24, baseLogoSize * frame.logoScale * 0.68)
                let glowGrad = Gradient(colors: [
                    Color(red: 0.66, green: 0.46, blue: 1.0).opacity(Double(frame.glowIntensity * (dark ? 0.42 : 0.28))),
                    Color(red: 0.49, green: 0.30, blue: 1.0).opacity(Double(frame.glowIntensity * 0.12)),
                    .clear,
                ])
                ctx.fill(
                    Path(ellipseIn: CGRect(x: cx - glowRadius, y: cy - glowRadius, width: glowRadius * 2, height: glowRadius * 2)),
                    with: .radialGradient(glowGrad, center: CGPoint(x: cx, y: cy), startRadius: 0, endRadius: glowRadius)
                )
            }

            guard frame.logoAlpha > 0.002 else { return }

            let wave = PreSampledSplashWave.shared
            let mid = wave.totalLen * 0.5
            let halfSpan = mid * min(max(frame.unfold, 0.01), 1.0)
            let minLen = mid - halfSpan
            let maxLen = mid + halfSpan
            let phaseBase = progress * 18.0
            let piThree: CGFloat = .pi * 3.0

            func buildPath(scaleX: CGFloat, scaleY: CGFloat) -> Path {
                var path = Path()
                var started = false
                for i in 0..<wave.x.count {
                    let d = wave.cumLen[i]
                    if d < minLen || d > maxLen { continue }
                    let rawX = wave.x[i]
                    let px = (rawX - 256.0) * s * scaleX
                    let yRaw = wave.y[i] - 256.0
                    let boost: CGFloat = frame.waveAmp > 0.0005
                        ? (1.0 + frame.waveAmp * sin(phaseBase + (rawX / 512.0) * piThree))
                        : 1.0
                    let py = yRaw * boost * s * scaleY
                    if !started {
                        path.move(to: CGPoint(x: px, y: py))
                        started = true
                    } else {
                        path.addLine(to: CGPoint(x: px, y: py))
                    }
                }
                return path
            }

            ctx.drawLayer { layerCtx in
                layerCtx.translateBy(x: cx, y: cy)
                layerCtx.rotate(by: .degrees(frame.rotationDeg))

                // Echo trails during Bloom/Crystallize
                if !frame.isHoldPhase && frame.glowIntensity > 0.05 {
                    let echoPath = buildPath(scaleX: 1.08, scaleY: 1.12)
                    let echoColor = (dark ? Color(red: 0.72, green: 0.55, blue: 1.0) : Color(red: 0.54, green: 0.34, blue: 0.96))
                        .opacity(Double(frame.glowIntensity * 0.24))
                    layerCtx.stroke(
                        echoPath,
                        with: .color(echoColor),
                        style: StrokeStyle(lineWidth: max(1.5, 20.0 * s), lineCap: .round, lineJoin: .round)
                    )
                }

                // Main YaWave soundwave stroke
                let mainPath = buildPath(scaleX: 1.0, scaleY: 1.0)
                let colors: [Color] = dark
                    ? [
                        Color(red: 0.875, green: 0.769, blue: 1.0).opacity(Double(frame.logoAlpha)),
                        Color(red: 0.659, green: 0.459, blue: 1.0).opacity(Double(frame.logoAlpha)),
                        Color(red: 0.486, green: 0.302, blue: 1.0).opacity(Double(frame.logoAlpha)),
                    ]
                    : [
                        Color(red: 0.710, green: 0.537, blue: 1.0).opacity(Double(frame.logoAlpha)),
                        Color(red: 0.541, green: 0.337, blue: 0.961).opacity(Double(frame.logoAlpha)),
                        Color(red: 0.384, green: 0.184, blue: 0.878).opacity(Double(frame.logoAlpha)),
                    ]

                layerCtx.stroke(
                    mainPath,
                    with: .linearGradient(
                        Gradient(colors: colors),
                        startPoint: CGPoint(x: 0, y: -160 * s),
                        endPoint: CGPoint(x: 0, y: 160 * s)
                    ),
                    style: StrokeStyle(lineWidth: max(2.0, 26.0 * s), lineCap: .round, lineJoin: .round)
                )

                // Shimmer sweep during Hold phase
                if frame.shimmerPos >= -0.1 {
                    let shimmerX = splashLerp(-200, 200, frame.shimmerPos) * s
                    let span: CGFloat = 96 * s
                    layerCtx.stroke(
                        mainPath,
                        with: .linearGradient(
                            Gradient(colors: [.clear, .white.opacity(0.65), .clear]),
                            startPoint: CGPoint(x: shimmerX - span, y: 0),
                            endPoint: CGPoint(x: shimmerX + span, y: 0)
                        ),
                        style: StrokeStyle(lineWidth: max(2.0, 26.0 * s), lineCap: .round, lineJoin: .round)
                    )
                }
            }
        }
    }
}
