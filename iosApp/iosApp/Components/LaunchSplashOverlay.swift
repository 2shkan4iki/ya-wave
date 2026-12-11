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
    if t <= 0.04 || t >= 1.0 {
        return SplashFrameState(
            logoScale: 0,
            logoAlpha: 0,
            glowIntensity: 0,
            unfold: 0,
            waveAmp: 0,
            ripple: 0,
            ringAlpha: 0,
            shimmerPos: -1,
            rotationDeg: 0,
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
    var smoothMotion: Bool = true
    let onFinished: () -> Void

    @State private var lastFrameDate: Date?
    @State private var paintedFrames: Int = 0
    @State private var elapsed: TimeInterval = 0
    @State private var fadeElapsed: TimeInterval = 0
    @State private var isFinished: Bool = false

    private let videoDuration: TimeInterval = 3.0
    private let fadeDuration: TimeInterval = 0.20
    private let maxFrameDelta: TimeInterval = 0.05

    var body: some View {
        if !isFinished {
            TimelineView(.animation) { timeline in
                let progress = CGFloat(min(max(elapsed / videoDuration, 0), 1))
                let overlayAlpha: Double = {
                    if elapsed < videoDuration {
                        return 1.0
                    }
                    guard smoothMotion else { return 0.0 }
                    return Double(max(0, 1.0 - fadeElapsed / fadeDuration))
                }()

                splashCanvas(progress: progress, dark: dark)
                    .background(dark ? Color.black : Color.white)
                    .opacity(overlayAlpha)
                    .ignoresSafeArea()
                    .onChange(of: timeline.date) { now in
                        guard !isFinished else { return }
                        // Wait for painted frames so cold-start stalls never skip the opening animation.
                        if paintedFrames < 2 {
                            paintedFrames += 1
                            lastFrameDate = now
                            return
                        }
                        let prev = lastFrameDate ?? now
                        lastFrameDate = now
                        let dt = min(max(now.timeIntervalSince(prev), 0), maxFrameDelta)
                        if elapsed < videoDuration {
                            elapsed = min(elapsed + dt, videoDuration)
                            if elapsed >= videoDuration && !smoothMotion {
                                isFinished = true
                                onFinished()
                            }
                        } else if smoothMotion {
                            fadeElapsed = min(fadeElapsed + dt, fadeDuration)
                            if fadeElapsed >= fadeDuration {
                                isFinished = true
                                onFinished()
                            }
                        } else {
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
            guard frame.logoAlpha > 0.001, frame.logoScale > 0.001 else { return }

            let cx = size.width * 0.5
            let cy = size.height * 0.5
            let stageMin: CGFloat = size.width < size.height
                ? min(size.width * 0.92, size.height * 0.65)
                : min(size.width * 0.65, size.height * 0.92)
            let baseMarkPx = stageMin * 0.24
            let markPx = baseMarkPx * frame.logoScale
            let s = markPx / 512.0

            let wave = PreSampledSplashWave.shared
            let mid = wave.totalLen * 0.5
            let halfSpan = mid * min(max(frame.unfold, 0.01), 1.0)
            let minLen = mid - halfSpan
            let maxLen = mid + halfSpan
            let phaseBase = progress * 18.0
            let piThree: CGFloat = .pi * 3.0

            func buildPath(waveAmp: CGFloat, scaleX: CGFloat, scaleY: CGFloat) -> Path {
                var path = Path()
                var started = false
                for i in 0..<wave.x.count {
                    let d = wave.cumLen[i]
                    if d < minLen || d > maxLen { continue }
                    let rawX = wave.x[i]
                    let px = (rawX - 256.0) * s * scaleX
                    let yRaw = wave.y[i] - 256.0
                    let boost: CGFloat = waveAmp > 0.0005
                        ? (1.0 + waveAmp * sin(phaseBase + (rawX / 512.0) * piThree))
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

            let solidTint = dark
                ? Color(red: 0.722, green: 0.549, blue: 1.0) // 0xFFB88CFF
                : Color(red: 0.541, green: 0.337, blue: 0.961) // 0xFF8A56F5

            ctx.drawLayer { layerCtx in
                layerCtx.translateBy(x: cx, y: cy)
                layerCtx.rotate(by: .degrees(frame.rotationDeg))

                // 1. Bloom Aura (matches SplashScreen.kt drawBloomAura)
                if frame.glowIntensity > 0.004 {
                    let haloR = max(1, stageMin * (0.24 + 0.38 * frame.glowIntensity))
                    let glowGrad: Gradient = dark
                        ? Gradient(stops: [
                            .init(color: Color(red: 0.831, green: 0.710, blue: 1.0).opacity(Double(min(max(0.34 * frame.glowIntensity * frame.logoAlpha, 0), 1))), location: 0.0),
                            .init(color: Color(red: 0.608, green: 0.420, blue: 1.0).opacity(Double(min(max(0.18 * frame.glowIntensity * frame.logoAlpha, 0), 1))), location: 0.32),
                            .init(color: Color(red: 0.420, green: 0.208, blue: 0.851).opacity(Double(min(max(0.06 * frame.glowIntensity * frame.logoAlpha, 0), 1))), location: 0.68),
                            .init(color: .clear, location: 1.0),
                        ])
                        : Gradient(stops: [
                            .init(color: Color(red: 0.608, green: 0.420, blue: 1.0).opacity(Double(min(max(0.24 * frame.glowIntensity * frame.logoAlpha, 0), 1))), location: 0.0),
                            .init(color: Color(red: 0.486, green: 0.302, blue: 1.0).opacity(Double(min(max(0.10 * frame.glowIntensity * frame.logoAlpha, 0), 1))), location: 0.45),
                            .init(color: .clear, location: 1.0),
                        ])
                    layerCtx.fill(
                        Path(ellipseIn: CGRect(x: -haloR, y: -haloR, width: haloR * 2, height: haloR * 2)),
                        with: .radialGradient(glowGrad, center: .zero, startRadius: 0, endRadius: haloR)
                    )
                } else if dark {
                    let haloR = max(1, baseMarkPx * 0.85)
                    let holdGrad = Gradient(stops: [
                        .init(color: Color(red: 0.608, green: 0.420, blue: 1.0).opacity(Double(min(max(0.13 * frame.logoAlpha, 0), 1))), location: 0.0),
                        .init(color: Color(red: 0.486, green: 0.302, blue: 1.0).opacity(Double(min(max(0.03 * frame.logoAlpha, 0), 1))), location: 0.65),
                        .init(color: .clear, location: 1.0),
                    ])
                    layerCtx.fill(
                        Path(ellipseIn: CGRect(x: -haloR, y: -haloR, width: haloR * 2, height: haloR * 2)),
                        with: .radialGradient(holdGrad, center: .zero, startRadius: 0, endRadius: haloR)
                    )
                }

                // 2. Acoustic Rings (2 staggered rings during Bloom/Crystallize, 1 landing ring in Hold)
                if frame.ringAlpha > 0.005 {
                    let ringCount = frame.isHoldPhase ? 1 : 2
                    for idx in 0..<ringCount {
                        let rScale: CGFloat = frame.isHoldPhase
                            ? splashLerp(0.55, 1.35, frame.ripple)
                            : splashLerp(0.32, 1.18, min(max(frame.ripple - CGFloat(idx) * 0.16, 0), 1))
                        let rad = max(1, baseMarkPx * rScale)
                        let ringAlphaValue: CGFloat = dark
                            ? frame.ringAlpha * (idx == 0 ? 0.65 : 0.45) * frame.logoAlpha
                            : frame.ringAlpha * 0.55 * frame.logoAlpha
                        let ringColor = (dark
                            ? Color(red: 0.729, green: 0.580, blue: 1.0) // 0xFFBA94FF
                            : Color(red: 0.486, green: 0.302, blue: 1.0)) // 0xFF7C4DFF
                            .opacity(Double(min(max(ringAlphaValue, 0), 1)))
                        let ringPath = Path(ellipseIn: CGRect(x: -rad, y: -rad, width: rad * 2, height: rad * 2))
                        layerCtx.stroke(ringPath, with: .color(ringColor), lineWidth: 1.5)
                    }
                }

                // 3. Echo Trails (2 trails with 1.35x waveAmp boost)
                if frame.glowIntensity > 0.02 {
                    let boostedAmp = frame.waveAmp * 1.35
                    let echoStroke = StrokeStyle(lineWidth: max(1.5, 24.0 * s), lineCap: .round, lineJoin: .round)

                    let outerEchoAlpha = min(max(0.16 * frame.glowIntensity * frame.logoAlpha, 0), 1)
                    if outerEchoAlpha > 0.002 {
                        let outerEchoPath = buildPath(waveAmp: boostedAmp, scaleX: 1.18, scaleY: 1.24)
                        layerCtx.stroke(outerEchoPath, with: .color(solidTint.opacity(Double(outerEchoAlpha))), style: echoStroke)
                    }

                    let innerEchoAlpha = min(max(0.24 * frame.glowIntensity * frame.logoAlpha, 0), 1)
                    if innerEchoAlpha > 0.002 {
                        let innerEchoPath = buildPath(waveAmp: boostedAmp, scaleX: 1.09, scaleY: 1.12)
                        layerCtx.stroke(innerEchoPath, with: .color(solidTint.opacity(Double(innerEchoAlpha))), style: echoStroke)
                    }
                }

                // 4. Main YaWave soundwave: under-stroke glow layer + primary gradient stroke
                let mainPath = buildPath(waveAmp: frame.waveAmp, scaleX: 1.0, scaleY: 1.0)
                let glowStrokeAlpha: CGFloat = frame.glowIntensity > 0.01
                    ? (dark ? 0.24 : 0.14) * frame.glowIntensity * frame.logoAlpha
                    : (dark ? 0.10 : 0.05) * frame.logoAlpha
                let glowStrokeWidth: CGFloat = frame.glowIntensity > 0.01
                    ? (30.0 + 22.0 * frame.glowIntensity) * s
                    : 40.0 * s
                if glowStrokeAlpha > 0.002 {
                    layerCtx.stroke(
                        mainPath,
                        with: .color(solidTint.opacity(Double(min(max(glowStrokeAlpha, 0), 1)))),
                        style: StrokeStyle(lineWidth: max(1.5, glowStrokeWidth), lineCap: .round, lineJoin: .round)
                    )
                }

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
                    style: StrokeStyle(lineWidth: max(1.5, 30.0 * s), lineCap: .round, lineJoin: .round)
                )

                // 5. Shimmer sweep during Hold phase
                if frame.shimmerPos >= -0.15 && frame.shimmerPos <= 1.15 {
                    let shimmerX = splashLerp(-210 * s, 210 * s, frame.shimmerPos)
                    let band: CGFloat = 75 * s
                    let peakAlpha = Double(min(max(0.55 * frame.logoAlpha, 0), 1))
                    layerCtx.stroke(
                        mainPath,
                        with: .linearGradient(
                            Gradient(stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .white.opacity(peakAlpha), location: 0.5),
                                .init(color: .clear, location: 1.0),
                            ]),
                            startPoint: CGPoint(x: shimmerX - band, y: 0),
                            endPoint: CGPoint(x: shimmerX + band, y: 0)
                        ),
                        style: StrokeStyle(lineWidth: max(1.5, 28.0 * s), lineCap: .round, lineJoin: .round)
                    )
                }
            }
        }
    }
}
