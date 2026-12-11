import SwiftUI
import Shared

/// Isolated root modal & track-info sheet host mounted inside `MainTabShellView.background`.
/// Observes `AppSessionViewModel` internally so modal state transitions never re-render `TabView`.
struct ModalHostView: View {
    @ObservedObject var session: AppSessionViewModel

    private var activeSheetModal: ActiveModal? {
        guard let modal = session.uiState?.activeModal else { return nil }
        if case .confirmLanguageChange = onEnum(of: modal) {
            return nil
        }
        return modal
    }

    private var confirmLanguageTarget: String? {
        guard let modal = session.uiState?.activeModal else { return nil }
        if case .confirmLanguageChange(let confirm) = onEnum(of: modal) {
            return confirm.targetLang
        }
        return nil
    }

    private var isSheetPresented: Binding<Bool> {
        Binding(
            get: { activeSheetModal != nil },
            set: { presented in
                if !presented, activeSheetModal != nil {
                    session.appStore?.closeModal()
                }
            }
        )
    }

    private var isLanguageAlertPresented: Binding<Bool> {
        Binding(
            get: { confirmLanguageTarget != nil },
            set: { presented in
                if !presented, confirmLanguageTarget != nil {
                    session.appStore?.closeModal()
                }
            }
        )
    }

    private var isTrackInfoPresented: Binding<Bool> {
        Binding(
            get: { session.uiState?.trackInfoPanel != nil },
            set: { presented in
                if !presented, session.uiState?.trackInfoPanel != nil {
                    session.appStore?.closeTrackInfoPanel()
                }
            }
        )
    }

    var body: some View {
        ZStack {
            Color.clear
                .sheet(isPresented: isSheetPresented) {
                    if let modal = activeSheetModal,
                       let uiState = session.uiState,
                       let store = session.appStore {
                        ActiveModalSheetRouter(
                            modal: modal,
                            uiState: uiState,
                            store: store,
                            strings: session.strings,
                            onLogout: { session.logout() }
                        )
                        .tint(session.appearance.accentColor)
                    }
                }
                .alert(
                    session.strings.languageChangeTitle,
                    isPresented: isLanguageAlertPresented
                ) {
                    Button(session.strings.cancel, role: .cancel) {
                        session.appStore?.closeModal()
                    }
                    Button(session.strings.confirm) {
                        if let target = confirmLanguageTarget {
                            session.appStore?.confirmLangChange(targetLang: target)
                        }
                    }
                } message: {
                    let isEnglish = confirmLanguageTarget?.lowercased() == "en"
                    let langName = isEnglish ? session.strings.languageEnglish : session.strings.languageRussian
                    Text(session.strings.languageChangeMessage(languageName: langName))
                }

            Color.clear
                .sheet(isPresented: isTrackInfoPresented) {
                    if let panel = session.uiState?.trackInfoPanel,
                       let uiState = session.uiState,
                       let store = session.appStore {
                        TrackInfoPanelSheetView(
                            panel: panel,
                            uiState: uiState,
                            store: store,
                            strings: session.strings
                        )
                        .tint(session.appearance.accentColor)
                    }
                }
        }
    }
}

// MARK: - ActiveModal Router

private struct ActiveModalSheetRouter: View {
    let modal: ActiveModal
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    let onLogout: () -> Void

    var body: some View {
        switch onEnum(of: modal) {
        case .accountMenu:
            AccountMenuSheetView(
                uiState: uiState,
                store: store,
                strings: strings,
                onLogout: onLogout
            )
        case .trackMenu(let m):
            TrackMenuSheetView(
                track: m.track,
                uiState: uiState,
                store: store,
                strings: strings
            )
        case .trackAbout(let m):
            TrackAboutSheetView(
                modal: m,
                store: store,
                strings: strings
            )
        case .waveTune:
            WaveTuneSheetView(
                uiState: uiState,
                store: store,
                strings: strings
            )
        case .soundSettings:
            SoundSettingsSheetView(
                uiState: uiState,
                store: store,
                strings: strings
            )
        case .shortcuts:
            ShortcutsSheetView(
                uiState: uiState,
                store: store,
                strings: strings
            )
        case .about:
            AboutSheetView(
                uiState: uiState,
                store: store,
                strings: strings
            )
        case .createPlaylist:
            CreatePlaylistSheetView(
                store: store,
                strings: strings
            )
        case .editPlaylist(let m):
            EditPlaylistSheetView(
                playlist: m.playlist,
                store: store,
                strings: strings
            )
        case .confirmLanguageChange:
            EmptyView()
        }
    }
}

// MARK: - 1. Account Menu Sheet

private struct AccountMenuSheetView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings
    let onLogout: () -> Void

    var body: some View {
        NavigationStack {
            List {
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
                                Text(uiState.accountName.isEmpty ? strings.navProfile : uiState.accountName)
                                    .font(.headline)
                                    .lineLimit(1)

                                if uiState.hasPlus {
                                    Text("Plus")
                                        .font(.caption2.weight(.bold))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(
                                            LinearGradient(
                                                colors: [.purple, .pink],
                                                startPoint: .leading,
                                                endPoint: .trailing
                                            ),
                                            in: Capsule()
                                        )
                                        .foregroundStyle(.white)
                                }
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

                Section {
                    Button {
                        store.navigate(route: AppRouteHistory.shared)
                    } label: {
                        Label(strings.listeningHistory, systemImage: "clock.arrow.circlepath")
                    }

                    Button {
                        let nextMode: ThemeMode = switch uiState.themeMode {
                        case .system: .light
                        case .light: .dark
                        case .dark: .system
                        }
                        store.setThemeMode(mode: nextMode)
                    } label: {
                        let icon: String = switch uiState.themeMode {
                        case .system: "circle.lefthalf.filled"
                        case .light: "sun.max"
                        case .dark: "moon"
                        }
                        Label(strings.themeWithMode(mode: uiState.themeMode), systemImage: icon)
                    }

                    Button {
                        store.openModal(modal: ActiveModalSoundSettings.shared)
                    } label: {
                        Label(strings.soundSettings, systemImage: "slider.horizontal.3")
                    }

                    Button {
                        store.navigate(route: AppRouteSettings.shared)
                    } label: {
                        Label(strings.settings, systemImage: "gearshape")
                    }

                    Button {
                        store.openModal(modal: ActiveModalAbout.shared)
                    } label: {
                        Label(strings.aboutApp, systemImage: "info.circle")
                    }
                }

                Section {
                    Button(role: .destructive) {
                        store.closeModal()
                        onLogout()
                    } label: {
                        Label(strings.logout, systemImage: "rectangle.portrait.and.arrow.right")
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.navProfile)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 2. Track Menu Sheet

private struct TrackMenuSheetView: View {
    let track: Track
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private var isLiked: Bool {
        uiState.likedTrackIds.contains(track.id)
    }

    private var isDisliked: Bool {
        uiState.dislikedTrackIds.contains(track.id)
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 12) {
                        CoverArtView(uri: track.cover, size: 52, cornerRadius: 10)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(track.title)
                                .font(.headline)
                                .lineLimit(1)
                            Text(track.artists)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    .padding(.vertical, 2)
                }

                Section {
                    Button {
                        store.toggleLike(track: track)
                        store.closeModal()
                    } label: {
                        Label(isLiked ? strings.unlike : strings.like, systemImage: isLiked ? "heart.slash" : "heart")
                    }

                    Button {
                        store.toggleDislike(track: track)
                        store.closeModal()
                    } label: {
                        Label(isDisliked ? strings.removeFromDisliked : strings.dislike, systemImage: "hand.thumbsdown")
                    }

                    Button {
                        store.playNextInQueue(track: track)
                        store.closeModal()
                    } label: {
                        Label(strings.playNext, systemImage: "text.insert")
                    }

                    Button {
                        store.appendToQueue(track: track)
                        store.closeModal()
                    } label: {
                        Label(strings.addToQueueEnd, systemImage: "text.append")
                    }

                    Button {
                        store.startTrackWave(track: track)
                        store.closeModal()
                    } label: {
                        Label(strings.myWaveByTrack, systemImage: "waveform.path.ecg")
                    }
                }

                if !uiState.userPlaylists.isEmpty {
                    Section(strings.addToPlaylist) {
                        ForEach(uiState.userPlaylists, id: \.kind) { playlist in
                            Button {
                                store.addTrackToPlaylist(track: track, playlist: playlist)
                                store.closeModal()
                            } label: {
                                Label(playlist.title, systemImage: "music.note.list")
                            }
                        }
                    }
                }

                Section {
                    if let albumId = track.albumId, !albumId.isEmpty {
                        Button {
                            store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle)
                        } label: {
                            Label(strings.goToAlbum, systemImage: "square.stack")
                        }
                    }

                    if let firstArtist = track.allArtists().first, !firstArtist.id.isEmpty {
                        Button {
                            store.navigate(route: AppRouteArtist(id: firstArtist.id))
                        } label: {
                            Label(strings.goToArtist, systemImage: "person.wave.2")
                        }
                    }

                    Button {
                        store.closeModal()
                        store.openTrackInfoPanel(track: track)
                    } label: {
                        Label(strings.aboutTrack, systemImage: "info.circle")
                    }

                    if let url = URL(string: ApiLinks.shared.trackLink(track: track)) {
                        ShareLink(item: url) {
                            Label(strings.share, systemImage: "square.and.arrow.up")
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.trackMenu)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 3. Track About Sheet

private struct TrackAboutSheetView: View {
    let modal: ActiveModalTrackAbout
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 14) {
                        CoverArtView(uri: modal.track.cover, size: 60, cornerRadius: 10)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(modal.track.title)
                                .font(.headline)
                            Text(modal.track.artists)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                            if !modal.track.albumTitle.isEmpty {
                                Text(modal.track.albumTitle)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                }

                if modal.loading {
                    Section {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                        .padding(.vertical, 12)
                    }
                } else {
                    if let desc = modal.info?.shortDescription, !desc.isEmpty {
                        Section {
                            Text(desc)
                                .font(.subheadline)
                        }
                    }

                    if !modal.credits.isEmpty {
                        Section {
                            ForEach(Array(modal.credits.enumerated()), id: \.offset) { _, pair in
                                let role = (pair.first as? String) ?? ""
                                let name = (pair.second as? String) ?? ""
                                HStack {
                                    Text(role)
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    Spacer(minLength: 12)
                                    Text(name)
                                        .font(.subheadline.weight(.medium))
                                        .multilineTextAlignment(.trailing)
                                }
                            }
                        }
                    }

                    if let albumId = modal.info?.albumId ?? modal.track.albumId, !albumId.isEmpty {
                        Section {
                            Button {
                                let title = modal.info?.albumTitle.isEmpty == false
                                    ? modal.info!.albumTitle
                                    : modal.track.albumTitle
                                store.openTarget(target: ApiTarget.shared.album(id: albumId), title: title)
                            } label: {
                                Label(strings.goToAlbum, systemImage: "square.stack")
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.aboutTrack)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 4. Sound Settings & Equalizer Sheet

private struct SoundSettingsSheetView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        let eq = uiState.eq
        let labels = AudioEq.shared.FREQ_LABELS
        let presets = AudioEq.shared.PRESETS

        return NavigationStack {
            List {
                Section(strings.audioQuality) {
                    qualityRow(value: 0, title: strings.qualitySuperb, subtitle: strings.qualitySuperbDesc)
                    qualityRow(value: 1, title: strings.qualityOptimal, subtitle: strings.qualityOptimalDesc)
                    qualityRow(value: 2, title: strings.qualityEconomy, subtitle: strings.qualityEconomyDesc)
                }

                Section(strings.equalizer) {
                    Toggle(strings.equalizer, isOn: Binding(
                        get: { eq.enabled },
                        set: { store.setEqEnabled(enabled: $0) }
                    ))

                    Picker(selection: Binding(
                        get: { Int(eq.presetIndex) },
                        set: { store.selectEqPreset(presetIndex: Int32($0)) }
                    )) {
                        ForEach(0..<presets.count, id: \.self) { idx in
                            Text(strings.eqPresetName(index: Int32(idx)))
                                .tag(idx)
                        }
                    } label: {
                        Text(strings.equalizer)
                    }
                    .disabled(!eq.enabled)

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(strings.eqPreamp)
                                .font(.subheadline)
                            Spacer()
                            Text(String(format: "%.2fx", eq.preamp))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Slider(
                            value: Binding(
                                get: { Double(eq.preamp) },
                                set: { store.setEqPreamp(preamp: Float($0)) }
                            ),
                            in: Double(AudioEq.shared.MIN_PREAMP)...Double(AudioEq.shared.MAX_PREAMP)
                        )
                    }
                    .disabled(!eq.enabled)
                    .opacity(eq.enabled ? 1.0 : 0.45)

                    ForEach(0..<min(labels.count, eq.gains.count), id: \.self) { idx in
                        let gain = eq.gains[idx].floatValue
                        HStack(spacing: 10) {
                            Text(labels[idx])
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                                .frame(width: 36, alignment: .leading)

                            Slider(
                                value: Binding(
                                    get: { Double(gain) },
                                    set: { store.setEqBandGain(bandIndex: Int32(idx), gainDb: Float($0)) }
                                ),
                                in: Double(AudioEq.shared.MIN_GAIN_DB)...Double(AudioEq.shared.MAX_GAIN_DB)
                            )

                            Text(String(format: "%+.1f", gain))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                                .frame(width: 40, alignment: .trailing)
                        }
                        .disabled(!eq.enabled)
                        .opacity(eq.enabled ? 1.0 : 0.45)
                    }

                    Button(strings.reset) {
                        store.resetEq()
                    }
                    .disabled(!eq.enabled)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.soundSettings)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func qualityRow(value: Int32, title: String, subtitle: String) -> some View {
        let isSelected = uiState.audioQuality == value
        return Button {
            store.setQuality(quality: value)
        } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .foregroundStyle(.primary)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                if isSelected {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
        }
    }
}

// MARK: - 5. Create Playlist Sheet

private struct CreatePlaylistSheetView: View {
    let store: AppStore
    let strings: AppStrings

    @State private var title: String = ""

    private var trimmedTitle: String {
        title.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(strings.playlistTitleLabel) {
                    TextField(strings.playlistTitlePlaceholder, text: $title)
                        .submitLabel(.done)
                        .onSubmit {
                            if !trimmedTitle.isEmpty {
                                store.createNewPlaylist(title: trimmedTitle)
                            }
                        }
                }
            }
            .navigationTitle(strings.newPlaylist)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(strings.cancel) {
                        store.closeModal()
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.create) {
                        if !trimmedTitle.isEmpty {
                            store.createNewPlaylist(title: trimmedTitle)
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(trimmedTitle.isEmpty)
                }
            }
        }
        .presentationDetents([.height(240), .medium])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 6. Edit Playlist Sheet

private struct EditPlaylistSheetView: View {
    let playlist: Playlist
    let store: AppStore
    let strings: AppStrings

    @State private var title: String
    @State private var playlistDescription: String
    @State private var showDeleteConfirm: Bool = false

    init(playlist: Playlist, store: AppStore, strings: AppStrings) {
        self.playlist = playlist
        self.store = store
        self.strings = strings
        _title = State(initialValue: playlist.title)
        _playlistDescription = State(initialValue: playlist.description_)
    }

    private var trimmedTitle: String {
        title.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(strings.playlistTitleLabel) {
                    TextField(strings.playlistTitlePlaceholder, text: $title)
                }

                Section(strings.playlistDescriptionLabel) {
                    TextField(strings.playlistDescriptionLabel, text: $playlistDescription, axis: .vertical)
                        .lineLimit(3...6)
                }

                Section {
                    Button(role: .destructive) {
                        showDeleteConfirm = true
                    } label: {
                        Label(strings.deletePlaylist, systemImage: "trash")
                    }
                }
            }
            .navigationTitle(strings.editPlaylist)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(strings.cancel) {
                        store.closeModal()
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.save) {
                        if !trimmedTitle.isEmpty {
                            store.editPlaylist(
                                uid: playlist.uid,
                                kind: playlist.kind,
                                title: trimmedTitle,
                                description: playlistDescription
                            )
                        }
                    }
                    .fontWeight(.semibold)
                    .disabled(trimmedTitle.isEmpty)
                }
            }
            .alert(strings.deletePlaylist, isPresented: $showDeleteConfirm) {
                Button(strings.cancel, role: .cancel) {}
                Button(strings.delete, role: .destructive) {
                    store.deleteUserPlaylist(uid: playlist.uid, kind: playlist.kind)
                }
            } message: {
                Text(playlist.title)
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 7. About Sheet

private struct AboutSheetView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private var langParam: String {
        uiState.lang.lowercased() == "en" ? "en" : "ru"
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(spacing: 6) {
                        Text("YaWave")
                            .font(.title2.weight(.bold))
                        Text(strings.unofficialClient)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                }

                Section {
                    if let url = URL(string: "https://yandex.ru/support/music/performers-and-copyright-holders.html?lang=\(langParam)") {
                        Link(strings.aboutCopyrightHolders, destination: url)
                    }
                    if let url = URL(string: "https://yandex.ru/legal/music_mobile_agreement?lang=\(langParam)") {
                        Link(strings.aboutUserAgreement, destination: url)
                    }
                    if let url = URL(string: "https://music.yandex.ru/legal/recommendations/ru/#music") {
                        Link(strings.aboutRecommendationRules, destination: url)
                    }
                    if let url = URL(string: "https://yandex.ru/support/music/index.html?lang=\(langParam)") {
                        Link(strings.aboutHelp, destination: url)
                    }
                }

                Section {
                    Text(strings.aboutDisclaimer)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.aboutApp)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 8. Shortcuts Sheet

private struct ShortcutsSheetView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        NavigationStack {
            List {
                ForEach(HotkeyAction.allCases, id: \.id) { action in
                    let rawSlots = uiState.hotkeys[action] ?? action.defaultKeys
                    let labels: [String] = rawSlots.compactMap { slot in
                        if let name = slot as? String, !name.isEmpty {
                            return HotkeyKeyCatalog.shared.labelForName(name: name)
                        }
                        return nil
                    }
                    HStack {
                        Text(strings.hotkeyLabel(action: action))
                            .font(.subheadline)
                        Spacer(minLength: 12)
                        Text(labels.isEmpty ? "—" : labels.joined(separator: " / "))
                            .font(.caption.monospaced().weight(.semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Color.secondary.opacity(0.16), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(strings.hotkeys)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(strings.reset) {
                        store.resetHotkeys()
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeModal()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - 9. Track Info Panel Sheet (`uiState.trackInfoPanel`)

private struct TrackInfoPanelSheetView: View {
    let panel: TrackInfoPanelUiState
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    trackHeader

                    if panel.loading {
                        ProgressView()
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 24)
                    } else {
                        if let album = panel.album {
                            albumSection(album)
                        }

                        if let desc = panel.info?.shortDescription, !desc.isEmpty {
                            Text(desc)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 16)
                        }

                        if !panel.credits.isEmpty {
                            creditsSection
                        }

                        if let lyrics = panel.lyrics, (!lyrics.text.isEmpty || !lyrics.synced.isEmpty) {
                            lyricsSection(lyrics)
                        }

                        if !panel.similarTracks.isEmpty {
                            similarTracksSection
                        }
                    }
                }
                .padding(.vertical, 16)
            }
            .navigationTitle(strings.aboutTrack)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(strings.close) {
                        store.closeTrackInfoPanel()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private var trackHeader: some View {
        HStack(spacing: 14) {
            CoverArtView(uri: panel.track.cover, size: 72, cornerRadius: 12)
            VStack(alignment: .leading, spacing: 4) {
                Text(panel.track.title)
                    .font(.title3.weight(.bold))
                    .lineLimit(2)
                Text(panel.track.artists)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                if panel.track.durationMs > 0 {
                    Text(Fmt.shared.mmSs(ms: panel.track.durationMs))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
        }
        .padding(.horizontal, 16)
    }

    private func albumSection(_ album: Album) -> some View {
        Button {
            store.closeTrackInfoPanel()
            store.openTarget(target: ApiTarget.shared.album(id: album.id), title: album.title)
        } label: {
            HStack(spacing: 12) {
                CoverArtView(uri: album.cover, size: 52, cornerRadius: 10)
                VStack(alignment: .leading, spacing: 3) {
                    Text(album.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    let metaParts: [String] = [
                        album.year.map { "\($0.int32Value)" },
                        panel.albumTrackCount > 0 ? Fmt.shared.tracksWord(n: Int64(panel.albumTrackCount)) : nil,
                    ].compactMap { $0 }
                    if !metaParts.isEmpty {
                        Text(metaParts.joined(separator: " · "))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .padding(12)
            .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous), interactive: true)
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 16)
    }

    private var creditsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(panel.credits.enumerated()), id: \.offset) { _, pair in
                let role = (pair.first as? String) ?? ""
                let name = (pair.second as? String) ?? ""
                HStack(alignment: .top) {
                    Text(role)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer(minLength: 12)
                    Text(name)
                        .font(.subheadline.weight(.medium))
                        .multilineTextAlignment(.trailing)
                }
            }
        }
        .padding(14)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .padding(.horizontal, 16)
    }

    private func lyricsSection(_ lyrics: Lyrics) -> some View {
        let lines: [String] = !lyrics.text.isEmpty ? lyrics.text : lyrics.synced.map(\.text)
        return VStack(alignment: .leading, spacing: 8) {
            Text(strings.lyrics)
                .font(.headline)
            VStack(alignment: .leading, spacing: 4) {
                ForEach(Array(lines.prefix(12).enumerated()), id: \.offset) { _, line in
                    Text(line)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                }
            }
            if !lyrics.writers.isEmpty {
                Text(strings.lyricsWriters(writers: lyrics.writers))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.top, 4)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .padding(.horizontal, 16)
    }

    private var similarTracksSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(strings.similarTracks)
                .font(.headline)
                .padding(.horizontal, 16)

            ForEach(Array(panel.similarTracks.enumerated()), id: \.offset) { idx, track in
                TrackRowView(
                    track: track,
                    isCurrent: uiState.player.currentTrack?.id == track.id,
                    isPlaying: uiState.player.isPlaying,
                    isLiked: uiState.likedTrackIds.contains(track.id),
                    isDisliked: uiState.dislikedTrackIds.contains(track.id),
                    isAiFlagged: uiState.sloplessAiTrackIds.contains(track.id),
                    strings: strings,
                    onTap: {
                        store.playOrToggleQueueTrack(
                            tracks: panel.similarTracks,
                            startIndex: Int32(idx),
                            sourceTitle: strings.similarTracks,
                            sourceHeader: panel.track.title,
                            sourceTarget: ""
                        )
                    },
                    onToggleLike: { store.toggleLike(track: track) },
                    onToggleDislike: { store.toggleDislike(track: track) },
                    onPlayNext: { store.playNextInQueue(track: track) },
                    onAddToQueue: { store.appendToQueue(track: track) },
                    onStartTrackWave: { store.startTrackWave(track: track) },
                    onOpenAlbum: track.albumId.map { albumId in
                        {
                            store.closeTrackInfoPanel()
                            store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle)
                        }
                    },
                    onOpenArtist: { artist in
                        store.closeTrackInfoPanel()
                        store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                    },
                    onTrackInfo: { store.openTrackInfoPanel(track: track) }
                )
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
        }
    }
}

#if DEBUG
private struct ModalPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)
    let mode: Int

    var body: some View {
        Group {
            if let uiState = session.uiState, let store = session.appStore {
                switch mode {
                case 0:
                    TrackAboutSheetView(
                        modal: IosPreviewFixtures.shared.sampleTrackAboutModal(),
                        store: store,
                        strings: session.strings
                    )
                case 1:
                    SoundSettingsSheetView(
                        uiState: uiState,
                        store: store,
                        strings: session.strings
                    )
                case 2:
                    if let pl = uiState.userPlaylists.first {
                        EditPlaylistSheetView(
                            playlist: pl,
                            store: store,
                            strings: session.strings
                        )
                    }
                default:
                    TrackInfoPanelSheetView(
                        panel: IosPreviewFixtures.shared.sampleTrackInfoPanel(),
                        uiState: uiState,
                        store: store,
                        strings: session.strings
                    )
                }
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Track About Modal") {
    ModalPreviewHost(mode: 0)
}

#Preview("Sound Settings Modal") {
    ModalPreviewHost(mode: 1)
}

#Preview("Edit Playlist Modal") {
    ModalPreviewHost(mode: 2)
}

#Preview("Track Info Panel") {
    ModalPreviewHost(mode: 3)
}
#endif
