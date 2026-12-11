import SwiftUI
import UIKit
import Shared

struct SplashView: View {
    let accentColor: Color

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    accentColor.opacity(0.28),
                    Color(.systemBackground),
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .ignoresSafeArea()

            VStack(spacing: 20) {
                Image(systemName: "waveform.circle.fill")
                    .font(.system(size: 72, weight: .semibold))
                    .foregroundStyle(accentColor)

                Text("YaWave")
                    .font(.largeTitle.weight(.bold))

                ProgressView()
                    .controlSize(.regular)
                    .padding(.top, 4)
            }
        }
    }
}

struct LoginView: View {
    let loggedOut: AuthUiStateLoggedOut
    let strings: AppStrings
    let accentColor: Color
    let onStartDeviceFlow: () -> Void
    let onCancelDeviceFlow: () -> Void
    let onOpenVerificationPage: (String) -> Void

    @State private var copiedCode: Bool = false
    @State private var remainingSec: Int = 300

    init(
        loggedOut: AuthUiStateLoggedOut,
        strings: AppStrings,
        accentColor: Color,
        onStartDeviceFlow: @escaping () -> Void,
        onCancelDeviceFlow: @escaping () -> Void,
        onOpenVerificationPage: @escaping (String) -> Void
    ) {
        self.loggedOut = loggedOut
        self.strings = strings
        self.accentColor = accentColor
        self.onStartDeviceFlow = onStartDeviceFlow
        self.onCancelDeviceFlow = onCancelDeviceFlow
        self.onOpenVerificationPage = onOpenVerificationPage
    }

    init(
        loggedOut: AuthUiStateLoggedOut,
        strings: AppStrings,
        accentColor: Color,
        authController: AuthController
    ) {
        self.init(
            loggedOut: loggedOut,
            strings: strings,
            accentColor: accentColor,
            onStartDeviceFlow: { authController.startDeviceFlow() },
            onCancelDeviceFlow: { authController.cancelDeviceFlow() },
            onOpenVerificationPage: { url in authController.openVerificationPage(url: url) }
        )
    }

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [
                    accentColor.opacity(0.24),
                    Color(.systemBackground),
                    Color(.systemBackground),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 28) {
                    Spacer(minLength: 48)

                    VStack(spacing: 12) {
                        Image(systemName: "waveform.circle.fill")
                            .font(.system(size: 76, weight: .semibold))
                            .foregroundStyle(accentColor)

                        Text("YaWave")
                            .font(.largeTitle.weight(.bold))

                        Text(strings.authSubtitle)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
                    }

                    if let code = loggedOut.deviceCode {
                        deviceCodeSection(code)
                    } else if loggedOut.isLoading {
                        VStack(spacing: 14) {
                            ProgressView()
                                .controlSize(.large)
                            Text(strings.authWaitingBrowser)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                        }
                        .padding(24)
                        .frame(maxWidth: .infinity)
                        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 24, style: .continuous))
                    } else {
                        Button {
                            onStartDeviceFlow()
                        } label: {
                            Label(strings.authButton, systemImage: "person.badge.key.fill")
                                .font(.headline)
                                .singleLineButtonLabel()
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                        }
                        .controlSize(.large)
                        .adaptiveGlassButtonStyle(prominent: true)
                    }

                    if let error = loggedOut.error, !error.isEmpty {
                        HStack(spacing: 10) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundStyle(.orange)
                            Text(error)
                                .font(.footnote)
                                .foregroundStyle(.primary)
                                .multilineTextAlignment(.leading)
                            Spacer(minLength: 0)
                        }
                        .padding(14)
                        .background(
                            Color.orange.opacity(0.14),
                            in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                        )
                    }

                    Spacer(minLength: 32)
                }
                .padding(.horizontal, 24)
                .frame(maxWidth: 440)
                .frame(maxWidth: .infinity)
            }
        }
        .task(id: loggedOut.deviceCode?.deviceCode) {
            copiedCode = false
            guard let code = loggedOut.deviceCode else { return }
            let initial = min(max(Int(code.expiresIn), 1), 300)
            remainingSec = initial
            while remainingSec > 0 && !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                if !Task.isCancelled && remainingSec > 0 {
                    remainingSec -= 1
                }
            }
        }
    }

    @ViewBuilder
    private func deviceCodeSection(_ code: DeviceCodeResponse) -> some View {
        VStack(spacing: 18) {
            Text(strings.authEnterCodeAt(url: code.url))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            Button {
                UIPasteboard.general.string = code.userCode
                copiedCode = true
            } label: {
                VStack(spacing: 8) {
                    Text(code.userCode)
                        .font(.system(size: 34, weight: .bold, design: .monospaced))
                        .tracking(4)
                        .foregroundStyle(.primary)

                    Label(
                        copiedCode ? strings.authCodeCopied : strings.authClickToCopy,
                        systemImage: copiedCode ? "checkmark.circle.fill" : "doc.on.doc"
                    )
                    .font(.caption.weight(.medium))
                    .foregroundStyle(copiedCode ? Color.green : accentColor)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 20)
                .padding(.horizontal, 16)
                .adaptiveGlass(
                    in: RoundedRectangle(cornerRadius: 20, style: .continuous),
                    interactive: true
                )
            }
            .buttonStyle(.plain)

            Text(strings.authCodeValidFor(mmss: Fmt.shared.mmss(secs: Float(remainingSec))))
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)

            AdaptiveGlassContainer(spacing: 12) {
                VStack(spacing: 10) {
                    Button {
                        onOpenVerificationPage(code.url)
                    } label: {
                        Label(strings.authOpenUrl(url: code.url), systemImage: "safari.fill")
                            .font(.headline)
                            .singleLineButtonLabel()
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .controlSize(.large)
                    .adaptiveGlassButtonStyle(prominent: true)

                    Button(role: .cancel) {
                        onCancelDeviceFlow()
                    } label: {
                        Text(strings.cancel)
                            .font(.subheadline.weight(.medium))
                            .singleLineButtonLabel()
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .controlSize(.large)
                    .adaptiveGlassButtonStyle(prominent: false)
                }
            }
        }
        .padding(20)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 26, style: .continuous))
    }
}

#if DEBUG
#Preview("SplashView") {
    SplashView(accentColor: .yaWaveDefaultAccent)
        .preferredColorScheme(.dark)
}

#Preview("LoginView — Default") {
    LoginView(
        loggedOut: IosPreviewFixtures.shared.sampleLoggedOut(
            isLoading: false,
            withDeviceCode: false,
            error: nil
        ),
        strings: IosPreviewFixtures.shared.strings(lang: "ru"),
        accentColor: .yaWaveDefaultAccent,
        onStartDeviceFlow: {},
        onCancelDeviceFlow: {},
        onOpenVerificationPage: { _ in }
    )
    .preferredColorScheme(.dark)
}

#Preview("LoginView — Device Code") {
    LoginView(
        loggedOut: IosPreviewFixtures.shared.sampleLoggedOut(
            isLoading: false,
            withDeviceCode: true,
            error: nil
        ),
        strings: IosPreviewFixtures.shared.strings(lang: "ru"),
        accentColor: .yaWaveDefaultAccent,
        onStartDeviceFlow: {},
        onCancelDeviceFlow: {},
        onOpenVerificationPage: { _ in }
    )
    .preferredColorScheme(.dark)
}

#Preview("LoginView — Error") {
    LoginView(
        loggedOut: IosPreviewFixtures.shared.sampleLoggedOut(
            isLoading: false,
            withDeviceCode: false,
            error: "Сессия истекла, войдите снова"
        ),
        strings: IosPreviewFixtures.shared.strings(lang: "ru"),
        accentColor: .yaWaveDefaultAccent,
        onStartDeviceFlow: {},
        onCancelDeviceFlow: {},
        onOpenVerificationPage: { _ in }
    )
    .preferredColorScheme(.dark)
}
#endif
