import SwiftUI
import Shared

struct LandingView: View {
    let title: String
    let skeletonId: String
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var landing: LandingPageUiState? {
        uiState.landings[skeletonId]
    }

    private var skeleton: Skeleton? {
        landing?.skeleton
    }

    private var selectedTabIndex: Int {
        guard let tabs = skeleton?.tabs, !tabs.isEmpty else { return 0 }
        let raw = Int(landing?.selectedTab ?? 0)
        return min(max(raw, 0), tabs.count - 1)
    }

    private var activeBlocks: [BlockDef] {
        guard let skeleton else { return [] }
        let tabBlocks = skeleton.tabs.indices.contains(selectedTabIndex)
            ? skeleton.tabs[selectedTabIndex].blocks
            : []
        return skeleton.head + tabBlocks
    }

    private var resolvedTitle: String {
        if let skTitle = skeleton?.title, !skTitle.isEmpty {
            return skTitle
        }
        return title
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 24) {
                if let tabs = skeleton?.tabs, tabs.count > 1 {
                    landingTabBar(tabs: tabs)
                }

                if shouldShowFallbackLikesAndHistory {
                    fallbackLikesAndHistoryRow
                        .padding(.horizontal, 16)
                }

                if let landing, landing.loading && skeleton == nil {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.top, 72)
                } else if let error = landing?.error, !error.isEmpty, skeleton == nil {
                    errorState(message: error)
                } else if let skeleton {
                    ForEach(Array(activeBlocks.enumerated()), id: \.offset) { _, def in
                        if let block = resolveBlock(def: def, landing: landing, skeleton: skeleton),
                           hasBlockContent(block) {
                            LandingBlockSectionView(
                                skeletonId: skeletonId,
                                def: def,
                                block: block,
                                uiState: uiState,
                                store: store,
                                strings: strings
                            )
                        }
                    }
                } else {
                    emptyState
                }
            }
            .padding(.vertical, 12)
        }
        .navigationTitle(resolvedTitle)
        .refreshable {
            store.loadLanding(skeletonId: skeletonId)
        }
        .onAppear {
            if uiState.landings[skeletonId] == nil {
                store.loadLanding(skeletonId: skeletonId)
            }
        }
    }

    private var shouldShowFallbackLikesAndHistory: Bool {
        skeletonId == "main"
            && selectedTabIndex == 0
            && !activeBlocks.contains(where: { $0.kind == "LIKES_AND_HISTORY" })
    }

    private func resolveBlock(def: BlockDef, landing: LandingPageUiState?, skeleton: Skeleton) -> LBlock? {
        landing?.blocks[def.id] ?? skeleton.inline[def.id]
    }

    private func hasBlockContent(_ block: LBlock) -> Bool {
        if !block.cards.isEmpty || !block.tracks.isEmpty || block.banner != nil {
            return true
        }
        return block.tabs.contains { triple in
            let tabCards = (triple.third as? [LCard]) ?? []
            return !tabCards.isEmpty
        }
    }

    // MARK: - Top Skeleton Tabs

    private func landingTabBar(tabs: [LandingTab]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            AdaptiveGlassContainer(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(Array(tabs.enumerated()), id: \.offset) { idx, tab in
                        let isSelected = idx == selectedTabIndex
                        Button {
                            withAnimation(.easeInOut(duration: 0.2)) {
                                store.selectLandingTab(skeletonId: skeletonId, tabIndex: Int32(idx))
                            }
                        } label: {
                            Text(tab.title)
                                .font(.subheadline.weight(isSelected ? .semibold : .medium))
                                .foregroundStyle(isSelected ? .white : .primary)
                                .singleLineButtonLabel()
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .adaptiveGlass(
                                    in: Capsule(),
                                    interactive: true,
                                    tint: isSelected ? Color.accentColor : nil
                                )
                                .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 2)
            }
        }
    }

    // MARK: - Fallback Quick Row (Likes & History)

    private var fallbackLikesAndHistoryRow: some View {
        let likesZoomID = "landing-\(skeletonId)-fallback-likes"
        return HStack(spacing: 12) {
            Button {
                prepareZoomSource?(likesZoomID)
                store.openTarget(target: "likes", title: strings.likesTitle)
            } label: {
                HStack(spacing: 10) {
                    CoverArtView(
                        uri: uiState.resolvedLikesCover,
                        size: 42,
                        cornerRadius: 10,
                        isLikes: true
                    )
                    VStack(alignment: .leading, spacing: 2) {
                        Text(strings.likesTitle)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if let count = uiState.collection.data?.likesCount, count > 0 {
                            Text(Fmt.shared.tracksWord(n: count))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .padding(10)
                .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous), interactive: true)
                .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            .buttonStyle(.plain)
            .matchedZoomSource(id: likesZoomID)

            Button {
                store.navigate(route: AppRouteHistory.shared)
            } label: {
                HStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(Color.accentColor.opacity(0.22))
                        Image(systemName: "clock.arrow.circlepath")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(Color.accentColor)
                    }
                    .frame(width: 42, height: 42)

                    Text(strings.historyShort)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    Spacer(minLength: 0)
                }
                .padding(10)
                .adaptiveGlass(in: RoundedRectangle(cornerRadius: 16, style: .continuous), interactive: true)
                .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: - Empty & Error States

    private func errorState(message: String) -> some View {
        VStack(spacing: 12) {
            Image(systemName: "wifi.exclamationmark")
                .font(.largeTitle)
                .foregroundStyle(.secondary)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button {
                store.loadLanding(skeletonId: skeletonId)
            } label: {
                Text(strings.retry)
                    .singleLineButtonLabel()
            }
            .adaptiveGlassButtonStyle(prominent: true)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.top, 64)
    }

    private var emptyState: some View {
        VStack(spacing: 10) {
            Image(systemName: "sparkles")
                .font(.largeTitle)
                .foregroundStyle(.tertiary)
            Text(strings.emptyHere)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 72)
    }
}

// MARK: - Block Renderer

private struct LandingBlockSectionView: View {
    let skeletonId: String
    let def: BlockDef
    let block: LBlock
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    @State private var selectedSubTab: Int = 0
    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var resolvedTitle: String {
        if !def.title.isEmpty && def.title != "CONTINUE_LISTEN" {
            return def.title
        }
        if def.kind == "CONTINUE_LISTEN" {
            return strings.continueListen
        }
        return def.kind
    }

    private var resolvedCards: [LCard] {
        if !block.cards.isEmpty {
            return block.cards
        }
        guard !block.tabs.isEmpty else { return [] }
        let idx = min(max(selectedSubTab, 0), block.tabs.count - 1)
        return (block.tabs[idx].third as? [LCard]) ?? []
    }

    private var isNewReleases: Bool {
        def.kind == "NEW_RELEASES" || def.kind == "EDITORIAL_NEW_RELEASES"
    }

    private var isWaveBlock: Bool {
        let waveKinds: Set<String> = ["SETS_BY_WAVES", "WAVES", "EDITORIAL_WAVES", "META_TAG_WAVE", "NEUROMUSIC"]
        if waveKinds.contains(def.kind) { return true }
        if let first = resolvedCards.first {
            return first.target.hasPrefix("station:") || first.target.hasPrefix("wave:")
        }
        return false
    }

    var body: some View {
        if let banner = block.banner {
            bannerCard(banner)
                .padding(.horizontal, 16)
        } else if !block.tracks.isEmpty {
            tracksBlock
        } else if def.kind == "CONCERTS_GRID" {
            concertsGridBlock
        } else {
            cardShelfBlock
        }
    }

    // MARK: - Banner Block

    private func bannerCard(_ banner: Banner) -> some View {
        let bg = banner.buttonBg.map(Color.init(rgb:)) ?? Color.accentColor
        let target = resolveBannerTarget()
        let zoomID = "landing-\(skeletonId)-banner-\(def.id)"

        return Button {
            if let target, !target.isEmpty {
                prepareZoomSource?(zoomID)
                store.openTarget(target: target, title: banner.title)
            }
        } label: {
            ZStack(alignment: .bottomLeading) {
                LinearGradient(
                    colors: [
                        bg.opacity(0.85),
                        bg.opacity(0.45),
                        Color.black.opacity(0.65),
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                if let image = banner.image, !image.isEmpty {
                    GeometryReader { geo in
                        CoverArtView(uri: image, size: max(geo.size.width, geo.size.height), cornerRadius: 0)
                            .frame(width: geo.size.width, height: geo.size.height)
                            .clipped()
                            .opacity(0.35)
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    if !banner.title.isEmpty {
                        Text(banner.title)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(.white)
                            .lineLimit(2)
                    }
                    if !banner.subtitle.isEmpty {
                        Text(banner.subtitle)
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.85))
                            .lineLimit(2)
                    }
                    if !banner.button.isEmpty {
                        Text(banner.button)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(.white.opacity(0.22), in: Capsule())
                            .padding(.top, 4)
                    }
                }
                .padding(18)
            }
            .frame(maxWidth: .infinity, minHeight: 148, alignment: .bottomLeading)
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        }
        .buttonStyle(.plain)
        .matchedZoomSource(id: zoomID)
    }

    private func resolveBannerTarget() -> String? {
        if let direct = block.target?.trimmingCharacters(in: .whitespacesAndNewlines), !direct.isEmpty {
            return direct
        }
        if let url = block.banner?.url.trimmingCharacters(in: .whitespacesAndNewlines), !url.isEmpty {
            return url.hasPrefix("url:") ? url : "url:\(url)"
        }
        return nil
    }

    // MARK: - Tracks Block

    private var tracksBlock: some View {
        let previewTracks = Array(block.tracks.prefix(6))
        let moreTarget = def.moreTarget?.isEmpty == false ? def.moreTarget : block.target

        return VStack(alignment: .leading, spacing: 10) {
            sectionHeader(
                title: resolvedTitle,
                subtitle: def.desc,
                onMore: moreTarget.flatMap { target in
                    target.isEmpty ? nil : { store.openTarget(target: target, title: resolvedTitle) }
                }
            )

            VStack(spacing: 6) {
                ForEach(Array(previewTracks.enumerated()), id: \.offset) { idx, track in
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
                                tracks: block.tracks,
                                startIndex: Int32(idx),
                                sourceTitle: resolvedTitle,
                                sourceHeader: resolvedTitle,
                                sourceTarget: moreTarget ?? ""
                            )
                        },
                        onToggleLike: { store.toggleLike(track: track) },
                        onToggleDislike: { store.toggleDislike(track: track) },
                        onPlayNext: { store.playNextInQueue(track: track) },
                        onAddToQueue: { store.appendToQueue(track: track) },
                        onStartTrackWave: { store.startTrackWave(track: track) },
                        onOpenAlbum: track.albumId.map { albumId in
                            { store.openTarget(target: ApiTarget.shared.album(id: albumId), title: track.albumTitle) }
                        },
                        onOpenArtist: { artist in
                            store.openTarget(target: ApiTarget.shared.artist(id: artist.id), title: artist.name)
                        },
                        onTrackInfo: { store.openTrackInfoPanel(track: track) }
                    )
                    .padding(.horizontal, 16)
                }
            }
        }
    }

    // MARK: - Concerts Grid Block

    private var concertsGridBlock: some View {
        let columns = [
            GridItem(.flexible(), spacing: 12),
            GridItem(.flexible(), spacing: 12),
        ]

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeader(
                title: def.title.isEmpty ? strings.concertsForYou : def.title,
                subtitle: def.desc,
                onMore: nil
            )

            LazyVGrid(columns: columns, spacing: 14) {
                ForEach(Array(block.cards.enumerated()), id: \.offset) { idx, card in
                    let zoomID = "landing-\(skeletonId)-\(def.id)-concert-\(idx)-\(card.target)"
                    concertCard(card, width: nil, zoomID: zoomID)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    // MARK: - Horizontal Card Shelf

    private var cardShelfBlock: some View {
        let cards = resolvedCards
        let moreAction = buildMoreAction(cards: cards)

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeader(title: resolvedTitle, subtitle: def.desc, onMore: moreAction)

            if block.cards.isEmpty && block.tabs.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Array(block.tabs.enumerated()), id: \.offset) { idx, triple in
                            let tabTitle = (triple.first as? String) ?? ""
                            let isSelected = idx == selectedSubTab
                            Button {
                                withAnimation(.easeInOut(duration: 0.2)) {
                                    selectedSubTab = idx
                                }
                            } label: {
                                Text(tabTitle)
                                    .font(.caption.weight(isSelected ? .semibold : .medium))
                                    .foregroundStyle(isSelected ? .white : .primary)
                                    .singleLineButtonLabel()
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .adaptiveGlass(
                                        in: Capsule(),
                                        interactive: true,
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

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: isNewReleases ? 16 : 14) {
                    ForEach(Array(cards.enumerated()), id: \.offset) { idx, card in
                        let zoomID = "landing-\(skeletonId)-\(def.id)-\(idx)-\(card.target)"
                        if isWaveBlock {
                            wavePillCard(card, zoomID: zoomID)
                        } else if isNewReleases {
                            NewReleaseCardView(
                                card: card,
                                zoomID: zoomID,
                                onOpen: {
                                    if !card.target.isEmpty {
                                        prepareZoomSource?(zoomID)
                                        store.openTarget(target: card.target, title: card.title)
                                    }
                                },
                                onPlay: {
                                    if !card.target.isEmpty {
                                        store.playTarget(target: card.target, title: card.title)
                                    }
                                }
                            )
                        } else if card.date != nil || def.kind.hasPrefix("CONCERTS_") || def.kind == "VIEWED_CONCERTS" {
                            concertCard(card, width: 168, zoomID: zoomID)
                        } else {
                            MediaCardView(
                                title: card.title,
                                subtitle: card.subtitle.isEmpty ? card.sub2 : card.subtitle,
                                covers: card.covers,
                                isCircle: card.round,
                                isLikes: TargetHelpersKt.isLikesTarget(target: card.target, playlistKind: nil),
                                explicit: card.explicit,
                                width: 148,
                                onTap: {
                                    if !card.target.isEmpty {
                                        store.openTarget(target: card.target, title: card.title)
                                    }
                                }
                            )
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    private func wavePillCard(_ card: LCard, zoomID: String) -> some View {
        let bgColor = card.bg.map(Color.init(rgb:)) ?? Color.accentColor
        let nonEmptyCovers = card.covers.filter { !$0.isEmpty }

        return Button {
            if !card.target.isEmpty {
                prepareZoomSource?(zoomID)
                store.openTarget(target: card.target, title: card.title)
            }
        } label: {
            HStack(spacing: 12) {
                if nonEmptyCovers.count >= 2 {
                    DuoAvatarsView(covers: nonEmptyCovers, size: 44, cutoutColor: bgColor)
                } else if let cover = nonEmptyCovers.first {
                    CoverArtView(uri: cover, size: 44, cornerRadius: 10, isCircle: card.round)
                } else {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(.white.opacity(0.22))
                        Image(systemName: "waveform")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                    .frame(width: 44, height: 44)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(card.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)

                    if !card.subtitle.isEmpty {
                        Text(card.subtitle)
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.82))
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .frame(width: 244, height: 64)
            .background(
                LinearGradient(
                    colors: [bgColor.opacity(0.92), bgColor.opacity(0.65)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                ),
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )
            .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .matchedZoomSource(id: zoomID)
    }

    private func concertCard(_ card: LCard, width: CGFloat?, zoomID: String) -> some View {
        Button {
            if !card.target.isEmpty {
                prepareZoomSource?(zoomID)
                store.openTarget(target: card.target, title: card.title)
            }
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                ZStack(alignment: .topLeading) {
                    CoverArtView(
                        uri: card.covers.first,
                        size: width ?? 164,
                        cornerRadius: 14,
                        placeholderIcon: "ticket"
                    )

                    if let date = card.date {
                        let day = (date.first as? String) ?? ""
                        let month = (date.second as? String) ?? ""
                        if !day.isEmpty || !month.isEmpty {
                            Text("\(day) \(month)".trimmingCharacters(in: .whitespaces))
                                .font(.caption2.weight(.bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(.black.opacity(0.68), in: Capsule())
                                .padding(8)
                        }
                    }
                }

                Text(card.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !card.subtitle.isEmpty {
                    Text(card.subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(width: width, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .matchedZoomSource(id: zoomID)
    }

    private func sectionHeader(title: String, subtitle: String, onMore: (() -> Void)?) -> some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.title3.weight(.bold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 8)

            if let onMore {
                Button(action: onMore) {
                    HStack(spacing: 3) {
                        Text(strings.more)
                            .font(.subheadline.weight(.medium))
                            .singleLineButtonLabel()
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(Color.accentColor)
                    .padding(.vertical, 6)
                    .padding(.leading, 8)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
    }

    private func buildMoreAction(cards: [LCard]) -> (() -> Void)? {
        let isExternalTarget: (String) -> Bool = { target in
            let t = target.trimmingCharacters(in: .whitespacesAndNewlines)
            return t.hasPrefix("url:") || t.hasPrefix("http://") || t.hasPrefix("https://")
        }
        let allowExternalBrowser = def.kind == "DONATIONS" || def.kind.hasPrefix("CONCERTS")

        if let moreTarget = def.moreTarget, !moreTarget.isEmpty,
           allowExternalBrowser || !isExternalTarget(moreTarget) || cards.isEmpty {
            return { store.openTarget(target: moreTarget, title: resolvedTitle) }
        }
        if let blockTarget = block.target, !blockTarget.isEmpty,
           allowExternalBrowser || !isExternalTarget(blockTarget) || cards.isEmpty {
            return { store.openTarget(target: blockTarget, title: resolvedTitle) }
        }
        let hasSuppressedExternalTarget =
            (def.moreTarget.map(isExternalTarget) == true) || (block.target.map(isExternalTarget) == true)
        if def.more || hasSuppressedExternalTarget || (cards.count > 6 && !isWaveBlock && def.kind != "DONATIONS") {
            let gridCards = cards.map { c in
                Card(
                    title: c.title,
                    subtitle: c.subtitle,
                    year: "",
                    likes: c.likes,
                    covers: c.covers,
                    round: c.round,
                    explicit: c.explicit,
                    target: c.target,
                    kind: c.kind,
                    lines: KotlinPair(first: "" as NSString, second: "" as NSString)
                )
            }
            return { store.openGrid(title: resolvedTitle, cards: gridCards, target: "") }
        }
        return nil
    }
}

// MARK: - New Release Card (Item 16 — matches reference screenshot 3 & Kotlin NewReleaseCard)

private struct NewReleaseCardView: View {
    let card: LCard
    let zoomID: String
    let onOpen: () -> Void
    let onPlay: () -> Void

    private var artistPhoto: String? {
        card.covers.first(where: { !$0.isEmpty })
    }

    private var albumCover: String? {
        if card.covers.count > 1, !card.covers[1].isEmpty {
            return card.covers[1]
        }
        return artistPhoto
    }

    private var barColor: Color {
        if let rgb = card.bg ?? card.bg2 {
            let r = Double(rgb.r) / 255.0
            let g = Double(rgb.g) / 255.0
            let b = Double(rgb.b) / 255.0
            let luminance = 0.299 * r + 0.587 * g + 0.114 * b
            let scale = luminance > 0.42 ? (0.36 / luminance) : 1.0
            return Color(red: r * scale, green: g * scale, blue: b * scale)
        }
        return Color(red: 0.29, green: 0.25, blue: 0.22)
    }

    var body: some View {
        let cardWidth: CGFloat = 248
        let circleSize: CGFloat = 188

        ZStack(alignment: .bottomTrailing) {
            Button(action: onOpen) {
                ZStack(alignment: .top) {
                    // Large circular artist photo with overlaid artist name
                    ZStack(alignment: .bottom) {
                        CoverArtView(
                            uri: artistPhoto,
                            size: circleSize,
                            isCircle: true,
                            placeholderIcon: "person.fill"
                        )

                        LinearGradient(
                            colors: [.clear, .black.opacity(0.76)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                        .frame(height: 92)

                        if !card.subtitle.isEmpty {
                            Text(card.subtitle)
                                .font(.title3.weight(.bold))
                                .foregroundStyle(.white)
                                .multilineTextAlignment(.center)
                                .lineLimit(1)
                                .padding(.horizontal, 18)
                                .padding(.bottom, 22)
                        }
                    }
                    .frame(width: circleSize, height: circleSize)
                    .clipShape(Circle())
                    .frame(maxWidth: .infinity, alignment: .center)

                    // Colored bottom album bar overlapping the bottom edge of the circle
                    HStack(spacing: 12) {
                        CoverArtView(uri: albumCover, size: 60, cornerRadius: 10)

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 4) {
                                Text(card.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                    .lineLimit(1)

                                if card.explicit {
                                    Text("E")
                                        .font(.system(size: 8, weight: .bold))
                                        .padding(.horizontal, 3)
                                        .padding(.vertical, 1)
                                        .background(Color.white.opacity(0.22), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                        .foregroundStyle(.white)
                                }
                            }

                            if !card.sub2.isEmpty {
                                Text(card.sub2)
                                    .font(.caption)
                                    .foregroundStyle(.white.opacity(0.78))
                                    .lineLimit(1)
                            }
                        }

                        Spacer(minLength: 4)

                        // Reserve trailing space for the sibling play button
                        Color.clear
                            .frame(width: 38, height: 38)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 11)
                    .frame(width: cardWidth, height: 82)
                    .background(barColor, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .frame(maxHeight: .infinity, alignment: .bottom)
                }
                .frame(width: cardWidth, height: circleSize + 64)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button(action: onPlay) {
                Image(systemName: "play.fill")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(barColor)
                    .frame(width: 38, height: 38)
                    .background(Color.white, in: Circle())
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .padding(.trailing, 12)
            .padding(.bottom, 22)
        }
        .frame(width: cardWidth, height: circleSize + 64)
        .matchedZoomSource(id: zoomID)
    }
}

#if DEBUG
private struct LandingPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview()

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                LandingView(
                    title: session.strings.navTrends,
                    skeletonId: "main",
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

#Preview("Landing — Trends") {
    LandingPreviewHost()
}
#endif
