import SwiftUI
import Nuke
import Shared

private struct AccentPreset: Identifiable {
    let hex: String
    let color: Color
    var id: String { hex }
}

private let accentPresets: [AccentPreset] = [
    AccentPreset(hex: AccentColorMath.shared.DEFAULT_ACCENT_HEX, color: Color(red: 0.608, green: 0.420, blue: 1.0)),
    AccentPreset(hex: AccentColorMath.shared.LEGACY_DEFAULT_ACCENT_HEX, color: Color(red: 1.0, green: 0.859, blue: 0.302)),
    AccentPreset(hex: "#1C8EFF", color: Color(red: 0.110, green: 0.557, blue: 1.0)),
    AccentPreset(hex: "#F73164", color: Color(red: 0.969, green: 0.192, blue: 0.392)),
    AccentPreset(hex: "#14C9B8", color: Color(red: 0.078, green: 0.788, blue: 0.722)),
    AccentPreset(hex: "#34C759", color: Color(red: 0.204, green: 0.780, blue: 0.349)),
    AccentPreset(hex: "#F74437", color: Color(red: 0.969, green: 0.267, blue: 0.216)),
    AccentPreset(hex: "#FF7A00", color: Color(red: 1.0, green: 0.478, blue: 0.0)),
]

private let sloplessThresholds: [Int32] = [5, 10, 25, 50]

struct SettingsView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    let onLogout: () -> Void

    @State private var pendingLang: String? = nil
    @State private var showLogoutConfirm: Bool = false

    var body: some View {
        List {
            accountSection

            Section {
                Button {
                    store.openTarget(target: "history", title: strings.listeningHistory)
                } label: {
                    HStack {
                        Label(strings.listeningHistory, systemImage: "clock.arrow.circlepath")
                            .foregroundStyle(.primary)
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            Section {
                NavigationLink {
                    SettingsDetailView(
                        section: .generalPlayback,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsGeneralPlayback, systemImage: "play.circle")
                }

                NavigationLink {
                    SettingsDetailView(
                        section: .appearance,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsAppearance, systemImage: "paintbrush")
                }

                NavigationLink {
                    SettingsDetailView(
                        section: .slopless,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsSlopless, systemImage: "sparkles")
                }

                NavigationLink {
                    SettingsDetailView(
                        section: .censorship,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsCensorship, systemImage: "exclamationmark.shield")
                }

                NavigationLink {
                    SettingsDetailView(
                        section: .sidebarSections,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsSidebarSections, systemImage: "square.grid.2x2")
                }

                NavigationLink {
                    SettingsDetailView(
                        section: .network,
                        uiState: uiState,
                        store: store,
                        strings: strings
                    )
                } label: {
                    Label(strings.settingsNetwork, systemImage: "network")
                }
            }

            Section(strings.settingsInterfaceLanguage) {
                languageRow(code: "ru", title: strings.languageRussian)
                languageRow(code: "en", title: strings.languageEnglish)
            }

            Section {
                Button {
                    ImageCache.shared.removeAll()
                    (ImagePipeline.shared.configuration.dataCache as? DataCache)?.removeAll()
                    URLCache.shared.removeAllCachedResponses()
                    store.clearCache()
                } label: {
                    Label(strings.settingsClearCache, systemImage: "trash")
                        .foregroundStyle(.primary)
                        .singleLineButtonLabel()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            Section(strings.aboutApp) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("YaWave")
                        .font(.headline)
                    Text(strings.unofficialClient)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 2)
            }

            Section {
                Button(role: .destructive) {
                    showLogoutConfirm = true
                } label: {
                    Label(strings.logout, systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(strings.settings)
        .navigationBarTitleDisplayMode(.large)
        .alert(
            strings.languageChangeTitle,
            isPresented: Binding(
                get: { pendingLang != nil },
                set: { if !$0 { pendingLang = nil } }
            )
        ) {
            Button(strings.cancel, role: .cancel) {
                pendingLang = nil
            }
            Button(strings.confirm) {
                if let target = pendingLang {
                    store.confirmLangChange(targetLang: target)
                }
                pendingLang = nil
            }
        } message: {
            let langName = (pendingLang == "en") ? strings.languageEnglish : strings.languageRussian
            Text(strings.languageChangeMessage(languageName: langName))
        }
        .confirmationDialog(
            strings.logout,
            isPresented: $showLogoutConfirm,
            titleVisibility: .visible
        ) {
            Button(strings.logout, role: .destructive) {
                onLogout()
            }
            Button(strings.cancel, role: .cancel) {}
        }
    }

    private var accountSection: some View {
        Section {
            HStack(spacing: 14) {
                CoverArtView(
                    uri: uiState.avatarUrl,
                    size: 52,
                    isCircle: true,
                    placeholderIcon: "person.fill"
                )

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(uiState.accountName.isEmpty ? uiState.accountLogin : uiState.accountName)
                            .font(.headline)
                            .lineLimit(1)
                    }

                    if !uiState.accountLogin.isEmpty {
                        Text("@\(uiState.accountLogin)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func languageRow(code: String, title: String) -> some View {
        let isCurrent = uiState.lang.lowercased() == code
        return Button {
            if !isCurrent {
                pendingLang = code
            }
        } label: {
            HStack {
                Text(title)
                    .foregroundStyle(.primary)
                Spacer()
                if isCurrent {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
    }
}

// MARK: - Settings Detail Sections

struct SettingsDetailView: View {
    let section: SettingsSection
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var proxyInput: String = ""

    private var title: String {
        switch section {
        case .generalPlayback: return strings.settingsGeneralPlayback
        case .appearance: return strings.settingsAppearance
        case .slopless: return strings.settingsSlopless
        case .censorship: return strings.settingsCensorship
        case .sidebarSections: return strings.settingsSidebarSections
        case .network: return strings.settingsNetwork
        }
    }

    var body: some View {
        List {
            switch section {
            case .generalPlayback:
                generalPlaybackContent
            case .appearance:
                appearanceContent
            case .slopless:
                sloplessContent
            case .censorship:
                censorshipContent
            case .sidebarSections:
                navigationTabsContent
            case .network:
                networkContent
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            proxyInput = uiState.bypass451CustomUrl
        }
    }

    // MARK: 1. General Playback

    @ViewBuilder
    private var generalPlaybackContent: some View {
        Section {
            qualityRow(value: 0, title: strings.qualitySuperb, subtitle: strings.qualitySuperbDesc)
            qualityRow(value: 1, title: strings.qualityOptimal, subtitle: strings.qualityOptimalDesc)
            qualityRow(value: 2, title: strings.qualityEconomy, subtitle: strings.qualityEconomyDesc)
        } header: {
            Text(strings.audioQuality)
                .foregroundStyle(.secondary)
        }

        Section {
            Toggle(isOn: Binding(
                get: { uiState.normalizeVolume },
                set: { store.setNormalizeVolume(enabled: $0) }
            )) {
                settingLabel(strings.settingsNormalizeVolume, subtitle: strings.settingsNormalizeVolumeDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.logVolume },
                set: { store.setLogVolume(enabled: $0) }
            )) {
                settingLabel(strings.settingsLogVolume, subtitle: strings.settingsLogVolumeDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.crossfade },
                set: { store.setCrossfade(enabled: $0) }
            )) {
                settingLabel(strings.settingsCrossfade, subtitle: strings.settingsCrossfadeDesc)
            }

            if uiState.crossfade {
                Stepper(
                    value: Binding(
                        get: { Int(uiState.crossfadeSecs) },
                        set: { store.setCrossfadeSecs(secs: Int32($0)) }
                    ),
                    in: 1...12
                ) {
                    Text("\(strings.settingsCrossfade): \(strings.secondsShort(seconds: uiState.crossfadeSecs))")
                }
            }

            Toggle(isOn: Binding(
                get: { uiState.djMix },
                set: { store.setDjMix(enabled: $0) }
            )) {
                settingLabel(strings.settingsDjMix, subtitle: strings.settingsDjMixDesc)
            }
        }

        Section {
            Toggle(isOn: Binding(
                get: { uiState.addToEnd },
                set: { store.setAddToEnd(enabled: $0) }
            )) {
                Text(strings.settingsAddToEnd)
            }

            Toggle(isOn: Binding(
                get: { uiState.disableAds },
                set: { store.setDisableAds(enabled: $0) }
            )) {
                settingLabel(strings.settingsDisableAds, subtitle: strings.settingsDisableAdsDesc)
            }
        }
    }

    private func qualityRow(value: Int32, title: String, subtitle: String) -> some View {
        Button {
            store.setQuality(quality: value)
        } label: {
            HStack {
                settingLabel(title, subtitle: subtitle)
                Spacer()
                if uiState.audioQuality == value {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    // MARK: 2. Appearance

    @ViewBuilder
    private var appearanceContent: some View {
        Section(strings.settingsColorsGroup) {
            Picker(strings.themeWithMode(mode: uiState.themeMode), selection: Binding(
                get: { uiState.themeMode },
                set: { store.setThemeMode(mode: $0) }
            )) {
                Text(strings.themeSystem).tag(ThemeMode.system)
                Text(strings.themeLight).tag(ThemeMode.light)
                Text(strings.themeDark).tag(ThemeMode.dark)
            }
            .pickerStyle(.segmented)
            .padding(.vertical, 4)

            Toggle(isOn: Binding(
                get: { uiState.trackColorAccent },
                set: { store.setTrackColorAccent(enabled: $0) }
            )) {
                settingLabel(strings.settingsTrackColor, subtitle: strings.settingsTrackColorDesc)
            }

            VStack(alignment: .leading, spacing: 10) {
                Text(strings.settingsAccentColor)
                    .font(.subheadline)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(accentPresets) { preset in
                            let selected = !uiState.trackColorAccent
                                && uiState.accentColorHex.lowercased() == preset.hex.lowercased()
                            Button {
                                store.setAccentColorHex(hex: preset.hex)
                            } label: {
                                Circle()
                                    .fill(preset.color)
                                    .frame(width: 34, height: 34)
                                    .overlay {
                                        if selected {
                                            Image(systemName: "checkmark")
                                                .font(.caption.weight(.bold))
                                                .foregroundStyle(YaWaveColors.contrastingForeground(for: preset.color))
                                        }
                                    }
                                    .overlay {
                                        Circle()
                                            .strokeBorder(selected ? Color.primary : Color.clear, lineWidth: 2)
                                    }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }
            }
        }

        Section(strings.settingsMyWaveScreenGroup) {
            Picker(strings.navWave, selection: Binding(
                get: { uiState.waveAnimationStyle },
                set: { store.setWaveAnimationStyle(style: $0) }
            )) {
                Text("Original").tag(WaveAnimationStyle.original)
                Text("Aura").tag(WaveAnimationStyle.aura)
            }
            .pickerStyle(.segmented)
            .padding(.vertical, 4)

            Toggle(isOn: Binding(
                get: { uiState.waveMotion },
                set: { store.setWaveMotion(enabled: $0) }
            )) {
                settingLabel(strings.settingsWaveMotion, subtitle: strings.settingsWaveMotionDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.waveAuraPulse },
                set: { store.setWaveAuraPulse(enabled: $0) }
            )) {
                settingLabel(strings.settingsWaveAuraPulse, subtitle: strings.settingsWaveAuraPulseDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.waveTrackCover },
                set: { store.setWaveTrackCover(enabled: $0) }
            )) {
                settingLabel(strings.settingsWaveTrackCover, subtitle: strings.settingsWaveTrackCoverDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.waveVideoClips },
                set: { store.setWaveVideoClips(enabled: $0) }
            )) {
                settingLabel(strings.settingsWaveVideoClips, subtitle: strings.settingsWaveVideoClipsDesc)
            }

            if uiState.waveAuraPulse && !uiState.waveVideoClips && !uiState.waveTrackCover {
                pulseSharpnessRow
            }
        }

        Section(strings.settingsFullscreenPlayerGroup) {
            Toggle(isOn: Binding(
                get: { uiState.playerBlurredBg },
                set: { store.setPlayerBlurredBg(enabled: $0) }
            )) {
                settingLabel(strings.settingsPlayerBlurredBg, subtitle: strings.settingsPlayerBlurredBgDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.playerBeatPulse },
                set: { store.setPlayerBeatPulse(enabled: $0) }
            )) {
                settingLabel(strings.settingsPlayerBeatPulse, subtitle: strings.settingsPlayerBeatPulseDesc)
            }

            if uiState.playerBeatPulse {
                pulseSharpnessRow
            }

            Toggle(isOn: Binding(
                get: { uiState.playerCoverShake },
                set: { store.setPlayerCoverShake(enabled: $0) }
            )) {
                settingLabel(strings.settingsPlayerCoverShake, subtitle: strings.settingsPlayerCoverShakeDesc)
            }
        }
    }

    private var pulseSharpnessRow: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(strings.settingsPlayerPulseSharpness)
                    .foregroundStyle(.primary)
                Spacer()
                Text("\(uiState.playerPulseSharpness)%")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            Slider(
                value: Binding(
                    get: { Double(uiState.playerPulseSharpness) },
                    set: { store.setPlayerPulseSharpness(value: Int32($0.rounded())) }
                ),
                in: 0...100,
                step: 1
            )
        }
        .padding(.vertical, 2)
    }

    // MARK: 3. Slopless

    @ViewBuilder
    private var sloplessContent: some View {
        Section {
            Toggle(isOn: Binding(
                get: { uiState.sloplessEnabled },
                set: { store.setSloplessEnabled(enabled: $0) }
            )) {
                settingLabel(strings.settingsSloplessDetectAi, subtitle: strings.settingsSloplessDetectAiDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.sloplessBlockEnabled },
                set: { store.setSloplessBlockEnabled(enabled: $0) }
            )) {
                settingLabel(strings.settingsSloplessBlockAi, subtitle: strings.settingsSloplessBlockAiDesc)
            }
        }

        Section(strings.settingsSloplessMode) {
            sloplessModeRow(.balanced, title: strings.settingsSloplessModeBalanced, subtitle: strings.settingsSloplessModeBalancedDesc)
            sloplessModeRow(.paranoid, title: strings.settingsSloplessModeParanoid, subtitle: strings.settingsSloplessModeParanoidDesc)
            sloplessModeRow(.trackOnly, title: strings.settingsSloplessModeTrackOnly, subtitle: strings.settingsSloplessModeTrackOnlyDesc)
        }

        Section(strings.settingsSloplessArtistThreshold) {
            Picker(strings.settingsSloplessArtistThreshold, selection: Binding(
                get: { uiState.sloplessArtistThreshold },
                set: { store.setSloplessArtistThreshold(percent: $0) }
            )) {
                ForEach(sloplessThresholds, id: \.self) { threshold in
                    Text("\(threshold)%").tag(threshold)
                }
            }
            .pickerStyle(.segmented)
            .padding(.vertical, 4)
        }
    }

    private func sloplessModeRow(_ mode: SloplessMode, title: String, subtitle: String) -> some View {
        Button {
            store.setSloplessMode(mode: mode)
        } label: {
            HStack {
                settingLabel(title, subtitle: subtitle)
                Spacer()
                if uiState.sloplessMode == mode {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
    }

    // MARK: 4. Censorship

    @ViewBuilder
    private var censorshipContent: some View {
        Section {
            Toggle(isOn: Binding(
                get: { uiState.allowExplicit },
                set: { store.setAllowExplicit(enabled: $0) }
            )) {
                settingLabel(strings.settingsAllowExplicit, subtitle: strings.settingsAllowExplicitDesc)
            }

            Toggle(isOn: Binding(
                get: { uiState.uncensoredTracks },
                set: { store.setUncensoredTracks(enabled: $0) }
            )) {
                settingLabel(strings.settingsUncensoredTracks, subtitle: strings.settingsUncensoredTracksDesc)
            }
        }
    }

    // MARK: 5. Navigation Tabs

    @ViewBuilder
    private var navigationTabsContent: some View {
        Section {
            Toggle(strings.navTrends, isOn: Binding(
                get: { !uiState.hideNavTrends },
                set: { store.setHideNavTrends(hidden: !$0) }
            ))

            Toggle(strings.navConcerts, isOn: Binding(
                get: { !uiState.hideNavConcerts },
                set: { store.setHideNavConcerts(hidden: !$0) }
            ))

            Toggle(strings.navNonMusic, isOn: Binding(
                get: { !uiState.hideNavNonMusic },
                set: { store.setHideNavNonMusic(hidden: !$0) }
            ))
        }
    }

    // MARK: 6. Network

    @ViewBuilder
    private var networkContent: some View {
        Section {
            Toggle(isOn: Binding(
                get: { uiState.bypass451 },
                set: { store.setBypass451(enabled: $0) }
            )) {
                settingLabel(strings.settingsNetworkBypass451, subtitle: strings.settingsNetworkBypass451Desc)
            }
        }

        if uiState.bypass451 {
            Section(strings.settingsNetworkProxySource) {
                proxyModeRow(.builtIn, title: strings.settingsNetworkProxyBuiltIn, subtitle: strings.settingsNetworkProxyBuiltInDesc)
                proxyModeRow(.custom, title: strings.settingsNetworkProxyCustom, subtitle: strings.settingsNetworkProxyCustomDesc)

                if uiState.bypass451Mode == .custom {
                    HStack {
                        TextField(strings.settingsNetworkProxyPlaceholder, text: $proxyInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled(true)
                            .keyboardType(.URL)
                        Button(strings.save) {
                            store.setBypass451CustomUrl(url: proxyInput)
                        }
                        .fontWeight(.semibold)
                    }
                }
            }
        }
    }

    private func proxyModeRow(_ mode: Bypass451Mode, title: String, subtitle: String) -> some View {
        Button {
            store.setBypass451Mode(mode: mode)
        } label: {
            HStack {
                settingLabel(title, subtitle: subtitle)
                Spacer()
                if uiState.bypass451Mode == mode {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
    }

    private func settingLabel(_ title: String, subtitle: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .foregroundStyle(.primary)
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }
}

#if DEBUG
private struct SettingsPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)
    let detailSection: SettingsSection?

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                if let section = detailSection {
                    SettingsDetailView(
                        section: section,
                        uiState: uiState,
                        store: store,
                        strings: session.strings
                    )
                } else {
                    SettingsView(
                        uiState: uiState,
                        store: store,
                        strings: session.strings,
                        onLogout: {}
                    )
                }
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Settings") {
    SettingsPreviewHost(detailSection: nil)
}

#Preview("Settings — Appearance") {
    SettingsPreviewHost(detailSection: .appearance)
}
#endif
