import AVFoundation
import MediaPlayer
import UIKit
import Shared

final class IosSystemVolumeBridgeAdapter: NSObject, IosSystemVolumeHandler {
    private static let selfEchoSuppressSec: TimeInterval = 0.4

    private let lock = NSLock()
    private var lastProgrammaticTime: TimeInterval = 0
    private var volumeObservation: NSKeyValueObservation?
    private var volumeCallback: ((KotlinFloat) -> Void)?
    private var volumeView: MPVolumeView?

    func getVolume() -> Float {
        let value = AVAudioSession.sharedInstance().outputVolume
        return min(max(value, 0), 1)
    }

    func setVolume(fraction: Float) {
        let clamped = min(max(fraction, 0), 1)
        lock.lock()
        lastProgrammaticTime = ProcessInfo.processInfo.systemUptime
        lock.unlock()

        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            let view = self.ensureVolumeViewAttached()
            guard let slider = view.subviews.first(where: { $0 is UISlider }) as? UISlider else {
                return
            }
            self.lock.lock()
            self.lastProgrammaticTime = ProcessInfo.processInfo.systemUptime
            self.lock.unlock()
            slider.setValue(clamped, animated: false)
            slider.sendActions(for: .touchUpInside)
        }
    }

    func startObserving(callback: @escaping (KotlinFloat) -> Void) {
        lock.lock()
        volumeCallback = callback
        let alreadyObserving = volumeObservation != nil
        lock.unlock()

        guard !alreadyObserving else { return }
        let observation = AVAudioSession.sharedInstance().observe(\.outputVolume, options: [.new]) { [weak self] _, change in
            guard let self = self, let newValue = change.newValue else { return }
            let clamped = min(max(newValue, 0), 1)
            let now = ProcessInfo.processInfo.systemUptime
            self.lock.lock()
            let elapsed = now - self.lastProgrammaticTime
            let cb = self.volumeCallback
            self.lock.unlock()

            guard elapsed >= Self.selfEchoSuppressSec, let cb = cb else { return }
            cb(KotlinFloat(value: clamped))
        }
        lock.lock()
        volumeObservation = observation
        lock.unlock()
    }

    func stopObserving() {
        lock.lock()
        let observation = volumeObservation
        volumeObservation = nil
        volumeCallback = nil
        lock.unlock()
        observation?.invalidate()
    }

    private func ensureVolumeViewAttached() -> MPVolumeView {
        if let existing = volumeView {
            if existing.superview == nil, let window = activeKeyWindow() {
                window.addSubview(existing)
            }
            return existing
        }
        let view = MPVolumeView(frame: CGRect(x: -2000, y: -2000, width: 1, height: 1))
        view.alpha = 0.001
        view.isUserInteractionEnabled = false
        if let window = activeKeyWindow() {
            window.addSubview(view)
        }
        volumeView = view
        return view
    }

    private func activeKeyWindow() -> UIWindow? {
        let windows = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
        return windows.first(where: { $0.isKeyWindow }) ?? windows.first
    }
}
