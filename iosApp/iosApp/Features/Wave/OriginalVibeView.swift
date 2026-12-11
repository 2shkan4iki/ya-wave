import SwiftUI
import CoreGraphics
import Shared

/// Drives Kotlin's `VibeWorkerState` and `VibeUniforms` for the procedural desktop My Vibe wave.
/// Uses the native Metal shader (`OriginalVibeShader.metal`) on iOS 17+ and falls back to
/// Kotlin's CPU `OriginalVibeRenderer` -> `CGImage` on iOS 16.
final class OriginalVibeDriver {
    private let worker = VibeWorkerState(initialTime: 123.0)
    private let uniforms = VibeUniforms(
        time: 0,
        colors: KotlinFloatArray(size: 18),
        audio: KotlinFloatArray(size: 3),
        react: KotlinFloatArray(size: 3)
    )
    private var cpuRenderer: OriginalVibeRenderer?
    private var lastTick: TimeInterval?

    struct FrameSnapshot {
        let time: Float
        let audio: (Float, Float, Float)
        let react: (Float, Float, Float)
        let colors: [Float]
    }

    init() {
        worker.setPalette(palette: VibePalette.companion.DEFAULT)
        worker.step(dtMs: 16.0, out: uniforms, beatLevel: 0, beatReactive: false)
    }

    func triggerLike() {
        worker.triggerLike()
    }

    func step(
        now: TimeInterval,
        isPlaying: Bool,
        activeColor: RgbColor?,
        beatReactive: Bool,
        motionEnabled: Bool
    ) -> FrameSnapshot {
        let dtMs: Double
        if !motionEnabled {
            dtMs = 0.0
            lastTick = now
        } else if let prev = lastTick {
            dtMs = min(max((now - prev) * 1000.0, 0.0), 50.0)
            lastTick = now
        } else {
            dtMs = 16.6
            lastTick = now
        }

        worker.setPlaying(isPlaying: isPlaying)
        if let rgb = activeColor {
            worker.setPalette(palette: VibePalette.companion.fromRgb(rgb: rgb))
        } else {
            worker.setPalette(palette: VibePalette.companion.DEFAULT)
        }

        let beatLevel: Float = (isPlaying && beatReactive)
            ? BassMeterBus.shared.currentTargetEnergy()
            : 0.0

        worker.step(
            dtMs: dtMs,
            out: uniforms,
            beatLevel: beatLevel,
            beatReactive: beatReactive
        )

        var colors = [Float](repeating: 0, count: 18)
        for idx in 0..<18 {
            colors[idx] = uniforms.colors.get(index: Int32(idx))
        }

        return FrameSnapshot(
            time: uniforms.time,
            audio: (
                uniforms.audio.get(index: 0),
                uniforms.audio.get(index: 1),
                uniforms.audio.get(index: 2)
            ),
            react: (
                uniforms.react.get(index: 0),
                uniforms.react.get(index: 1),
                uniforms.react.get(index: 2)
            ),
            colors: colors
        )
    }

    /// CPU fallback renderer for iOS 16 where SwiftUI `ShaderLibrary` is unavailable.
    func renderCpuImage(opacity: Float = 0.85) -> CGImage? {
        let renderer: OriginalVibeRenderer
        if let existing = cpuRenderer {
            renderer = existing
        } else {
            let created = OriginalVibeRenderer(res: 176, grid: 4)
            cpuRenderer = created
            renderer = created
        }

        _ = renderer.renderFrame(u: uniforms, opacity: opacity)
        let res = Int(renderer.res)
        let byteCount = res * res * 4
        let kotlinBytes = renderer.rgbaBuffer

        var data = Data(count: byteCount)
        data.withUnsafeMutableBytes { rawBuf in
            guard let ptr = rawBuf.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return }
            for i in 0..<byteCount {
                ptr[i] = UInt8(bitPattern: kotlinBytes.get(index: Int32(i)))
            }
        }

        guard let provider = CGDataProvider(data: data as CFData) else { return nil }
        return CGImage(
            width: res,
            height: res,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: res * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }
}

/// Renders the exact procedural desktop My Vibe wave (3-layer simplex-noise + angular-spark)
/// at native GPU resolution on iOS 17+ and via Kotlin `OriginalVibeRenderer` on iOS 16.
struct OriginalVibeView: View {
    let activeColor: RgbColor?
    let isPlaying: Bool
    let motionEnabled: Bool
    let beatReactive: Bool
    let likeTriggerCount: Int
    var centerYFraction: CGFloat = 0.36
    var opacity: Float = 0.88

    @State private var driver = OriginalVibeDriver()

    var body: some View {
        let interval: TimeInterval = {
            if #available(iOS 17.0, *) {
                return 1.0 / 60.0
            } else {
                return 1.0 / 30.0
            }
        }()

        TimelineView(.animation(minimumInterval: interval, paused: !motionEnabled)) { timeline in
            let snapshot = driver.step(
                now: timeline.date.timeIntervalSinceReferenceDate,
                isPlaying: isPlaying,
                activeColor: activeColor,
                beatReactive: beatReactive,
                motionEnabled: motionEnabled
            )

            GeometryReader { geo in
                let side = Float(min(geo.size.width, geo.size.height) * 0.96)
                let centerX = Float(geo.size.width * 0.5)
                let centerY = Float(geo.size.height * centerYFraction)

                if #available(iOS 17.0, *) {
                    Color.clear
                        .frame(width: geo.size.width, height: geo.size.height)
                        .colorEffect(
                            ShaderLibrary.originalVibe(
                                .float2(centerX, centerY),
                                .float(side),
                                .float(snapshot.time),
                                .float(opacity),
                                .float3(snapshot.audio.0, snapshot.audio.1, snapshot.audio.2),
                                .float3(snapshot.react.0, snapshot.react.1, snapshot.react.2),
                                .floatArray(snapshot.colors)
                            )
                        )
                } else if let cgImage = driver.renderCpuImage(opacity: opacity) {
                    let drawSide = min(geo.size.width, geo.size.height) * 0.96
                    Image(decorative: cgImage, scale: 1.0)
                        .resizable()
                        .interpolation(.medium)
                        .frame(width: drawSide, height: drawSide)
                        .position(x: geo.size.width * 0.5, y: geo.size.height * centerYFraction)
                }
            }
        }
        .allowsHitTesting(false)
        .onChange(of: likeTriggerCount) { _ in
            driver.triggerLike()
        }
    }
}

#if DEBUG
#Preview("Original Vibe Wave") {
    ZStack {
        Color.black.ignoresSafeArea()
        OriginalVibeView(
            activeColor: RgbColor(r: 155, g: 107, b: 255),
            isPlaying: true,
            motionEnabled: true,
            beatReactive: true,
            likeTriggerCount: 0,
            centerYFraction: 0.5
        )
    }
    .preferredColorScheme(.dark)
}
#endif
