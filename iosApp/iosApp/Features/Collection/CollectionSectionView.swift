import SwiftUI
import Shared

struct CollectionSectionView: View {
    let fallbackTitle: String
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var section: CollectionSectionUiState {
        uiState.collectionSection
    }

    private var accent: Color {
        YaWaveColors.accentColor(for: uiState)
    }

    private var isPlaylistsSection: Bool {
        !section.block.hasPrefix("albums")
    }

    private var resolvedTitle: String {
        if !section.title.isEmpty { return section.title }
        if !fallbackTitle.isEmpty { return fallbackTitle }
        return isPlaylistsSection ? strings.myPlaylists : strings.favoriteAlbums
    }

    private var selectedTabIndex: Int {
        guard !section.tabs.isEmpty else { return 0 }
        return min(max(Int(section.selectedTab), 0), section.tabs.count - 1)
    }

    private var currentCards: [Card] {
        guard !section.tabs.isEmpty else { return [] }
        return (section.tabs[selectedTabIndex].second as? [Card]) ?? []
    }

    private let columns = [
        GridItem(.adaptive(minimum: 152, maximum: 200), spacing: 14, alignment: .top),
    ]

    var body: some View {
        VStack(spacing: 0) {
            if section.tabs.count > 1 {
                tabsBar
                    .padding(.vertical, 10)
            }

            if section.loading && currentCards.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if currentCards.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: isPlaylistsSection ? "music.note.list" : "square.stack")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(section.error ?? strings.emptyHere)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVGrid(columns: columns, spacing: 18) {
                        ForEach(Array(currentCards.enumerated()), id: \.offset) { idx, card in
                            cardCell(card, idx: idx)
                        }
                    }
                    .padding(16)
                }
            }
        }
        .navigationTitle(resolvedTitle)
        .navigationBarTitleDisplayMode(.large)
        .toolbar {
            if isPlaylistsSection {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        store.openModal(modal: ActiveModalCreatePlaylist.shared)
                    } label: {
                        Image(systemName: "plus")
                            .frame(width: 32, height: 32)
                            .contentShape(Circle())
                    }
                    .accessibilityLabel(strings.newPlaylist)
                }
            }
        }
    }

    private var tabsBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(Array(section.tabs.enumerated()), id: \.offset) { idx, pair in
                    let tabTitle = (pair.first as? String) ?? ""
                    let isSelected = idx == selectedTabIndex
                    Button {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            store.selectCollectionSectionTab(index: Int32(idx))
                        }
                    } label: {
                        Text(tabTitle)
                            .font(.subheadline.weight(isSelected ? .semibold : .regular))
                            .foregroundStyle(isSelected ? YaWaveColors.contrastingForeground(for: accent) : .primary)
                            .singleLineButtonLabel()
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .adaptiveGlass(
                                in: Capsule(),
                                tint: isSelected ? Color.accentColor : nil
                            )
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func cardCell(_ card: Card, idx: Int) -> some View {
        let isLikes = TargetHelpersKt.isLikesTarget(target: card.target, playlistKind: nil)
        let isPlaylist = card.target.hasPrefix("playlist:") || isLikes
        let isAlbum = card.target.hasPrefix("album:")
        let isPinned = uiState.pins.contains { $0.target == card.target }
        let zoomID = "collection-section-\(section.block)-\(idx)-\(card.target)"
        let covers: [String] = if isLikes {
            [card.covers.first(where: { !$0.isEmpty }) ?? uiState.resolvedLikesCover].compactMap { $0 }
        } else {
            card.covers
        }

        return MediaCardView(
            title: card.title,
            subtitle: card.subtitle.isEmpty ? card.year : card.subtitle,
            covers: covers,
            isCircle: card.round,
            isLikes: isLikes,
            explicit: card.explicit,
            width: 162
        ) {
            prepareZoomSource?(zoomID)
            store.openTarget(target: card.target, title: card.title)
        }
        .matchedZoomSource(id: zoomID)
        .contextMenu {
            if isPlaylist || isAlbum {
                Button {
                    store.playTarget(target: card.target, title: card.title)
                } label: {
                    Label(strings.play, systemImage: "play.fill")
                }
            }

            if isPlaylist {
                Button {
                    store.startPlaylistWave(target: card.target, title: card.title)
                } label: {
                    Label(strings.myWaveByPlaylist, systemImage: "waveform.path.ecg")
                }
            }

            if isPlaylist || isAlbum {
                Button {
                    store.togglePin(target: card.target)
                } label: {
                    Label(isPinned ? strings.unpin : strings.pin, systemImage: isPinned ? "pin.slash" : "pin")
                }
            }

            Button {
                store.openTarget(target: card.target, title: card.title)
            } label: {
                Label(strings.open, systemImage: "arrow.up.right.square")
            }
        }
    }
}

#if DEBUG
private struct CollectionSectionPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                CollectionSectionView(
                    fallbackTitle: uiState.collectionSection.title,
                    uiState: uiState,
                    store: store,
                    strings: session.strings
                )
            }
        }
        .tint(session.accentColor)
        .preferredColorScheme(.dark)
    }
}

#Preview("Collection Section") {
    CollectionSectionPreviewHost()
}
#endif
