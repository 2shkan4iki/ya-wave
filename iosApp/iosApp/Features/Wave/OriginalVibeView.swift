import SwiftUI
import CoreGraphics
import Metal
import MetalKit
import simd
import Shared

/// Drives Kotlin's `VibeWorkerState` and `VibeUniforms` for the procedural desktop My Vibe wave.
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

    /// CPU fallback renderer when Metal device/pipeline is unavailable (e.g. Xcode Previews).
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

// MARK: - Runtime-Compiled Metal Pipeline (no .metal file / Metal Toolchain required)

private struct OriginalVibeUniformsBuffer {
    var center: SIMD2<Float>
    var side: Float
    var time: Float
    var opacity: Float
    var pad0: Float = 0
    var pad1: Float = 0
    var pad2: Float = 0
    var audio: SIMD4<Float>
    var react: SIMD4<Float>
    var c0: SIMD4<Float>
    var c1: SIMD4<Float>
    var c2: SIMD4<Float>
    var c3: SIMD4<Float>
    var c4: SIMD4<Float>
    var c5: SIMD4<Float>
}

private final class OriginalVibeMetalPipeline {
    let device: MTLDevice
    let commandQueue: MTLCommandQueue
    let pipelineState: MTLRenderPipelineState

    static let shared: OriginalVibeMetalPipeline? = OriginalVibeMetalPipeline()

    private init?() {
        guard let device = MTLCreateSystemDefaultDevice(),
              let commandQueue = device.makeCommandQueue() else {
            return nil
        }

        let library: MTLLibrary
        do {
            library = try device.makeLibrary(source: Self.shaderSource, options: nil)
        } catch {
            return nil
        }

        guard let vertexFn = library.makeFunction(name: "vibeFullscreenVertex"),
              let fragmentFn = library.makeFunction(name: "vibeOriginalFragment") else {
            return nil
        }

        let desc = MTLRenderPipelineDescriptor()
        desc.vertexFunction = vertexFn
        desc.fragmentFunction = fragmentFn
        desc.colorAttachments[0].pixelFormat = .bgra8Unorm
        desc.colorAttachments[0].isBlendingEnabled = true
        desc.colorAttachments[0].rgbBlendOperation = .add
        desc.colorAttachments[0].alphaBlendOperation = .add
        desc.colorAttachments[0].sourceRGBBlendFactor = .one
        desc.colorAttachments[0].destinationRGBBlendFactor = .oneMinusSourceAlpha
        desc.colorAttachments[0].sourceAlphaBlendFactor = .one
        desc.colorAttachments[0].destinationAlphaBlendFactor = .oneMinusSourceAlpha

        guard let pipelineState = try? device.makeRenderPipelineState(descriptor: desc) else {
            return nil
        }

        self.device = device
        self.commandQueue = commandQueue
        self.pipelineState = pipelineState
    }

    private static let shaderSource: String = """
    #include <metal_stdlib>
    using namespace metal;

    struct VibeVertexOut {
        float4 position [[position]];
    };

    struct VibeUniforms {
        float2 center;
        float side;
        float time;
        float opacity;
        float pad0;
        float pad1;
        float pad2;
        float4 audio;
        float4 react;
        float4 colors[6];
    };

    vertex VibeVertexOut vibeFullscreenVertex(uint vertexId [[vertex_id]]) {
        float2 pos = float2(
            (vertexId == 1) ? 3.0f : -1.0f,
            (vertexId == 2) ? 3.0f : -1.0f
        );
        VibeVertexOut out;
        out.position = float4(pos, 0.0f, 1.0f);
        return out;
    }

    static inline float vibeSafeSmoothstep(float e0, float e1, float x) {
        float d = e1 - e0;
        if (abs(d) < 1e-6f) {
            return (x >= e1) ? 1.0f : 0.0f;
        }
        float t = clamp((x - e0) / d, 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    static inline float vibeMod289(float x) {
        return x - 289.0f * floor(x / 289.0f);
    }

    static inline float vibePermute(float x) {
        return vibeMod289((x * 34.0f + 1.0f) * x);
    }

    static inline float vibeSnoise3Corner(
        float ix, float iy, float iz,
        float ox, float oy, float oz,
        float kx, float ky, float kz
    ) {
        const float n = 0.14285715f;
        const float ns0 = 2.0f * n;
        const float ns1 = 0.5f * n - 1.0f;
        float p = vibePermute(vibePermute(vibePermute(iz + oz) + iy + oy) + ix + ox);
        float j = p - 49.0f * floor(p * n * n);
        float xUnder = floor(j * n);
        float yUnder = floor(j - 7.0f * xUnder);
        float x = xUnder * ns0 + ns1;
        float y = yUnder * ns0 + ns1;
        float h = 1.0f - abs(x) - abs(y);
        float sh = (h > 0.0f) ? 0.0f : -1.0f;
        float gx = x + (floor(x) * 2.0f + 1.0f) * sh;
        float gy = y + (floor(y) * 2.0f + 1.0f) * sh;
        float gz = h;
        float norm = 1.7928429f - 0.85373473f * (gx * gx + gy * gy + gz * gz);
        gx *= norm;
        gy *= norm;
        gz *= norm;
        float m0 = max(0.6f - (kx * kx + ky * ky + kz * kz), 0.0f);
        float m2 = m0 * m0;
        return m2 * m2 * (gx * kx + gy * ky + gz * kz);
    }

    static inline float vibeSnoise3(float vx, float vy, float vz) {
        const float cx = 0.1666667f;
        const float cy = 0.3333333f;
        float s = (vx + vy + vz) * cy;
        float ix = floor(vx + s);
        float iy = floor(vy + s);
        float iz = floor(vz + s);
        float t = (ix + iy + iz) * cx;
        float x0x = vx - ix + t;
        float x0y = vy - iy + t;
        float x0z = vz - iz + t;

        float g0 = (x0x < x0y) ? 0.0f : 1.0f;
        float g1 = (x0y < x0z) ? 0.0f : 1.0f;
        float g2 = (x0z < x0x) ? 0.0f : 1.0f;
        float l0 = 1.0f - g0;
        float l1 = 1.0f - g1;
        float l2 = 1.0f - g2;

        float i1x = min(g0, l2);
        float i1y = min(g1, l0);
        float i1z = min(g2, l1);
        float i2x = max(g0, l2);
        float i2y = max(g1, l0);
        float i2z = max(g2, l1);

        float x1x = x0x - i1x + cx;
        float x1y = x0y - i1y + cx;
        float x1z = x0z - i1z + cx;
        float x2x = x0x - i2x + 2.0f * cx;
        float x2y = x0y - i2y + 2.0f * cx;
        float x2z = x0z - i2z + 2.0f * cx;
        float x3x = x0x - 1.0f + 3.0f * cx;
        float x3y = x0y - 1.0f + 3.0f * cx;
        float x3z = x0z - 1.0f + 3.0f * cx;

        ix = vibeMod289(ix);
        iy = vibeMod289(iy);
        iz = vibeMod289(iz);

        float sum = vibeSnoise3Corner(ix, iy, iz, 0.0f, 0.0f, 0.0f, x0x, x0y, x0z)
            + vibeSnoise3Corner(ix, iy, iz, i1x, i1y, i1z, x1x, x1y, x1z)
            + vibeSnoise3Corner(ix, iy, iz, i2x, i2y, i2z, x2x, x2y, x2z)
            + vibeSnoise3Corner(ix, iy, iz, 1.0f, 1.0f, 1.0f, x3x, x3y, x3z);
        return 42.0f * sum;
    }

    static inline float vibeTri(float x) {
        return abs(fract(x) - 0.5f);
    }

    static inline float vibeTriNoise(float px0, float py0, float pz0, float time) {
        float px = px0;
        float py = py0;
        float pz = pz0;
        float bpx = px0;
        float bpy = py0;
        float bpz = pz0;
        float z = 0.4f;
        float rz = 0.1f;
        float shift = time * 0.01f;
        for (int iter = 0; iter < 5; iter++) {
            float qx = bpx * 0.01f;
            float qy = bpy * 0.01f;
            float qz = bpz * 0.01f;
            float dg0 = vibeTri(qz + vibeTri(qy * 20.0f));
            float dg1 = vibeTri(qz + vibeTri(qx));
            float dg2 = vibeTri(qy + vibeTri(qx));
            px = (px + dg0 + shift) * 1.6f;
            py = (py + dg1 + shift) * 1.6f;
            pz = (pz + dg2 + shift) * 1.6f;
            bpx *= 4.0f;
            bpy *= 4.0f;
            bpz *= 4.0f;
            z *= 0.9f;
            rz += vibeTri(pz + vibeTri(0.6f * px + 0.1f * vibeTri(py))) / z;
        }
        return vibeSafeSmoothstep(0.0f, 8.0f, rz + sin(rz + sin(z) * 2.8f) * 2.2f);
    }

    static inline float vibeSpark(float angle, float time) {
        const float PI_GL = 3.1415f;
        float idx = (angle / PI_GL) * 0.5f;
        float s = sin(PI_GL);
        float c = cos(PI_GL);
        float x = cos(angle);
        float y = sin(angle);
        float pa1 = atan2(x * s + y * c, x * c - y * s);
        float idx1 = (pa1 / PI_GL) * 0.5f;
        float idx21 = (pa1 / PI_GL + 1.0f) * 0.5f * PI_GL;
        float v = vibeTriNoise(idx, 0.0f, 0.0f, time);
        float seam = vibeSafeSmoothstep(0.9f, 1.0f, sin(idx21));
        if (seam > 0.0f) {
            v += (vibeTriNoise(idx1, 0.0f, idx1, time) - v) * seam;
        }
        float v2 = v * v;
        float v4 = v2 * v2;
        float v10 = v4 * v4 * v2;
        v = v * 0.2f + v10;
        return vibeSafeSmoothstep(0.0f, max(v, 1e-5f), 0.3f) * v;
    }

    fragment half4 vibeOriginalFragment(
        VibeVertexOut in [[stage_in]],
        constant VibeUniforms &u [[buffer(0)]]
    ) {
        float2 position = in.position.xy;
        float invHalfSide = 2.0f / max(u.side, 1.0f);
        float ux = ((position.x - u.center.x) * invHalfSide) / 0.35f;
        float uy = -((position.y - u.center.y) * invHalfSide) / 0.35f;
        float len = sqrt(ux * ux + uy * uy);

        if (len >= 8.0f) {
            return half4(0.0h);
        }

        float angle = (len > 1e-6f) ? atan2(uy, ux) : 0.0f;
        float sp = vibeSpark(angle, u.time);

        float3 rr = float3(0.0f);
        float alpha = 0.0f;
        float n0 = vibeSnoise3(ux * 1.2f, uy * 1.2f, u.time * 0.5f);

        for (int i = 0; i < 3; i++) {
            float fi = float(i);
            float like = (i == 0) ? u.react.x : ((i == 1) ? u.react.y : u.react.z);
            float audio = (i == 0) ? u.audio.x : ((i == 1) ? u.audio.y : u.audio.z);
            float3 c1 = u.colors[i].xyz;
            float3 c2 = u.colors[i + 3].xyz;
            float3 rot = (i == 0)
                ? float3(-0.3f, 0.3f, 0.2f)
                : ((i == 1) ? float3(-0.3f, -0.3f, -0.2f) : float3(-0.3f, -0.3f, 0.2f));

            float radius = 0.95f - 0.15f * fi;
            float width = 0.8f - 0.2f * fi;
            float sparkK = 1.0f - 0.3f * fi;
            float reactK = max(like, audio * 0.6f) * 50.0f;
            float base = sparkK * sp;
            float outer = radius + width * 0.5f + base * (1.0f + reactK * base) + 0.3f * n0;
            if (len >= outer) continue;

            float offset = 1.57f * fi;
            float ang = u.time * rot.z;
            float s = sin(ang);
            float c = cos(ang);
            float scale = 1.0f - like * 0.5f;
            float shiftX = rot.x * c - rot.y * s;
            float shiftY = rot.x * s + rot.y * c;

            float lx = ux * scale + shiftX;
            float ly = uy * scale + shiftY;
            float llen = sqrt(lx * lx + ly * ly);
            float r0 = vibeSnoise3(lx * 1.2f + offset, ly * 1.2f + offset, u.time * 0.5f + offset) * 0.5f + 0.5f;
            float sinT = sin(u.time + offset);
            float v0 = vibeSafeSmoothstep(r0 + 0.1f + (sinT + 1.0f), r0, llen);
            float a = v0 * vibeSafeSmoothstep(outer, 0.5f, len);
            if (a <= 0.0f) continue;

            float strength = max(like, audio);
            float strengthBase = 0.15f * (1.0f + 1.5f * (-sin(u.time * 2.0f + offset * 0.5f) * 0.5f)) + 0.3f * strength;
            float d0 = abs(llen - r0);
            float glow = strengthBase / (1.0f + d0 + d0 * 10.0f);
            float flash = 0.6f * like * (1.0f - vibeSafeSmoothstep(0.2f, outer * 0.8f, len));
            float m = ly * 2.0f;

            float3 col = clamp(c1 + (c2 - c1) * m + glow, 0.0f, 1.0f) + flash;
            rr += (col - rr) * a;
            alpha = max(alpha, a);
        }

        if (alpha <= 0.0f) {
            return half4(0.0h);
        }
        float outA = min(alpha, 1.0f) * u.opacity;
        return half4(half3(rr * outA), half(outA));
    }
    """
}

// MARK: - Transparent MTKView Representable

private struct OriginalVibeMetalRepresentable: UIViewRepresentable {
    let pipeline: OriginalVibeMetalPipeline
    let driver: OriginalVibeDriver
    let activeColor: RgbColor?
    let isPlaying: Bool
    let motionEnabled: Bool
    let beatReactive: Bool
    let centerYFraction: CGFloat
    let opacity: Float
    let isPaused: Bool

    final class Coordinator: NSObject, MTKViewDelegate {
        let pipeline: OriginalVibeMetalPipeline
        let driver: OriginalVibeDriver
        var activeColor: RgbColor?
        var isPlaying: Bool = false
        var motionEnabled: Bool = true
        var beatReactive: Bool = true
        var centerYFraction: CGFloat = 0.36
        var opacity: Float = 0.88
        var isPaused: Bool = false

        init(pipeline: OriginalVibeMetalPipeline, driver: OriginalVibeDriver) {
            self.pipeline = pipeline
            self.driver = driver
        }

        func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {
            if (!motionEnabled || isPaused) && size.width >= 1 && size.height >= 1 {
                view.draw()
            }
        }

        func draw(in view: MTKView) {
            let drawableSize = view.drawableSize
            guard drawableSize.width >= 1, drawableSize.height >= 1,
                  let drawable = view.currentDrawable,
                  let passDescriptor = view.currentRenderPassDescriptor,
                  let commandBuffer = pipeline.commandQueue.makeCommandBuffer(),
                  let encoder = commandBuffer.makeRenderCommandEncoder(descriptor: passDescriptor) else {
                return
            }

            let snapshot = driver.step(
                now: Date.timeIntervalSinceReferenceDate,
                isPlaying: isPlaying,
                activeColor: activeColor,
                beatReactive: beatReactive,
                motionEnabled: motionEnabled && !isPaused
            )

            let side = Float(min(drawableSize.width, drawableSize.height) * 1.48 * 2.5)
            let center = SIMD2<Float>(
                Float(drawableSize.width * 0.5),
                Float(drawableSize.height * centerYFraction)
            )
            let c = snapshot.colors
            var uniforms = OriginalVibeUniformsBuffer(
                center: center,
                side: side,
                time: snapshot.time,
                opacity: opacity,
                audio: SIMD4<Float>(snapshot.audio.0, snapshot.audio.1, snapshot.audio.2, 0),
                react: SIMD4<Float>(snapshot.react.0, snapshot.react.1, snapshot.react.2, 0),
                c0: SIMD4<Float>(c[0], c[1], c[2], 0),
                c1: SIMD4<Float>(c[3], c[4], c[5], 0),
                c2: SIMD4<Float>(c[6], c[7], c[8], 0),
                c3: SIMD4<Float>(c[9], c[10], c[11], 0),
                c4: SIMD4<Float>(c[12], c[13], c[14], 0),
                c5: SIMD4<Float>(c[15], c[16], c[17], 0)
            )

            encoder.setRenderPipelineState(pipeline.pipelineState)
            encoder.setFragmentBytes(
                &uniforms,
                length: MemoryLayout<OriginalVibeUniformsBuffer>.stride,
                index: 0
            )
            encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
            encoder.endEncoding()

            commandBuffer.present(drawable)
            commandBuffer.commit()
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(pipeline: pipeline, driver: driver)
    }

    func makeUIView(context: Context) -> MTKView {
        let view = MTKView(frame: .zero, device: pipeline.device)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.layer.isOpaque = false
        view.clearColor = MTLClearColorMake(0, 0, 0, 0)
        view.colorPixelFormat = .bgra8Unorm
        view.framebufferOnly = true
        view.preferredFramesPerSecond = 60
        view.isPaused = !motionEnabled || isPaused
        view.enableSetNeedsDisplay = false
        view.isUserInteractionEnabled = false
        view.delegate = context.coordinator
        syncCoordinator(context.coordinator)
        if !motionEnabled || isPaused {
            view.draw()
        }
        return view
    }

    func updateUIView(_ view: MTKView, context: Context) {
        syncCoordinator(context.coordinator)
        view.isPaused = !motionEnabled || isPaused
        if !motionEnabled || isPaused {
            view.draw()
        }
    }

    private func syncCoordinator(_ coordinator: Coordinator) {
        coordinator.activeColor = activeColor
        coordinator.isPlaying = isPlaying
        coordinator.motionEnabled = motionEnabled
        coordinator.beatReactive = beatReactive
        coordinator.centerYFraction = centerYFraction
        coordinator.opacity = opacity
        coordinator.isPaused = isPaused
    }
}

/// Renders the exact procedural desktop My Vibe wave (3-layer simplex-noise + angular-spark)
/// via runtime-compiled Metal (`MTKView`) on iOS 16+, falling back to Kotlin's `OriginalVibeRenderer`
/// (`CGImage`) when Metal is unavailable.
struct OriginalVibeView: View {
    let activeColor: RgbColor?
    let isPlaying: Bool
    let motionEnabled: Bool
    let beatReactive: Bool
    let likeTriggerCount: Int
    var centerYFraction: CGFloat = 0.36
    var opacity: Float = 0.88
    var isPaused: Bool = false

    @State private var driver = OriginalVibeDriver()

    var body: some View {
        Group {
            if let pipeline = OriginalVibeMetalPipeline.shared {
                OriginalVibeMetalRepresentable(
                    pipeline: pipeline,
                    driver: driver,
                    activeColor: activeColor,
                    isPlaying: isPlaying,
                    motionEnabled: motionEnabled,
                    beatReactive: beatReactive,
                    centerYFraction: centerYFraction,
                    opacity: opacity,
                    isPaused: isPaused
                )
            } else {
                cpuFallbackView
            }
        }
        .allowsHitTesting(false)
        .onChange(of: likeTriggerCount) { _ in
            driver.triggerLike()
        }
    }

    private var cpuFallbackView: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !motionEnabled || isPaused)) { timeline in
            let _ = driver.step(
                now: timeline.date.timeIntervalSinceReferenceDate,
                isPlaying: isPlaying,
                activeColor: activeColor,
                beatReactive: beatReactive,
                motionEnabled: motionEnabled && !isPaused
            )

            GeometryReader { geo in
                if let cgImage = driver.renderCpuImage(opacity: opacity) {
                    let drawSide = min(geo.size.width, geo.size.height) * 1.48 * 2.5
                    Image(decorative: cgImage, scale: 1.0)
                        .resizable()
                        .interpolation(.medium)
                        .frame(width: drawSide, height: drawSide)
                        .position(x: geo.size.width * 0.5, y: geo.size.height * centerYFraction)
                }
            }
            .clipped()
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
