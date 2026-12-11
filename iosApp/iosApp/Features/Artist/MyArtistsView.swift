import SwiftUI
import Shared

struct MyArtistsView: View {
    let uiState: AppUiState
    let store: AppStore
    let strings: AppStrings

    private var page: MyArtistsUiState {
        uiState.myArtists
    }

    private var topArtists: [TopArtist] {
        uiState.collection.data?.topArtists ?? []
    }

    private var topFive: [TopArtist] {
        Array(topArtists.prefix(5))
    }

    private var remainingArtists: [Artist] {
        var seen = Set(topFive.map { $0.artist.id })
        var out: [Artist] = []
        for extra in topArtists.dropFirst(5) {
            if seen.insert(extra.artist.id).inserted {
                out.append(extra.artist)
            }
        }
        for artist in page.artists {
            if seen.insert(artist.id).inserted {
                out.append(artist)
            }
        }
        return out
    }

    var body: some View {
        Group {
            if page.loading && topArtists.isEmpty && page.artists.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if topArtists.isEmpty && page.artists.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "person.2")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(page.error ?? strings.noFavoriteArtists)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding(32)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 24) {
                        if !topFive.isEmpty {
                            topArtistsSection
                        }

                        if !remainingArtists.isEmpty {
                            likedArtistsSection
                        }
                    }
                    .padding(.vertical, 14)
                }
            }
        }
        .navigationTitle(strings.favoriteArtists)
        .navigationBarTitleDisplayMode(.large)
    }

    // MARK: - Top 5 Carousel

    private var topArtistsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(strings.yourMonthTop)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(Array(topFive.enumerated()), id: \.offset) { idx, top in
                        let rank = top.position > 0 ? Int(top.position) : (idx + 1)
                        let isFirst = idx == 0 || rank == 1

                        Button {
                            store.navigate(route: AppRouteArtist(id: top.artist.id))
                        } label: {
                            VStack(spacing: 8) {
                                CoverArtView(
                                    uri: top.artist.cover,
                                    size: 104,
                                    isCircle: true,
                                    placeholderIcon: "person.fill"
                                )

                                HStack(spacing: 4) {
                                    Text("\(rank)")
                                        .font(.subheadline.weight(.bold).monospacedDigit())
                                        .foregroundStyle(.primary)

                                    rankTrendIcon(isFirst: isFirst, progress: top.progress)
                                }

                                Text(top.artist.name)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)

                                if top.seconds > 0 {
                                    Text(Fmt.shared.listenTime(secs: top.seconds))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                            .frame(width: 112)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }

    @ViewBuilder
    private func rankTrendIcon(isFirst: Bool, progress: String) -> some View {
        if isFirst {
            Image(systemName: "crown.fill")
                .font(.caption)
                .foregroundStyle(Color.accentColor)
        } else if progress == "up" {
            Image(systemName: "arrow.up.right")
                .font(.caption2.weight(.bold))
                .foregroundStyle(.green)
        } else if progress == "down" {
            Image(systemName: "arrow.down.right")
                .font(.caption2.weight(.bold))
                .foregroundStyle(.red)
        } else if progress == "new" {
            Image(systemName: "sparkle")
                .font(.caption2.weight(.bold))
                .foregroundStyle(Color.accentColor)
        } else {
            Image(systemName: "minus")
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
    }

    // MARK: - Liked Artists List

    private var likedArtistsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(strings.youLiked)
                .font(.title3.weight(.bold))
                .padding(.horizontal, 16)

            VStack(spacing: 0) {
                ForEach(Array(remainingArtists.enumerated()), id: \.offset) { idx, artist in
                    Button {
                        store.navigate(route: AppRouteArtist(id: artist.id))
                    } label: {
                        HStack(spacing: 14) {
                            CoverArtView(
                                uri: artist.cover,
                                size: 54,
                                isCircle: true,
                                placeholderIcon: "person.fill"
                            )

                            VStack(alignment: .leading, spacing: 3) {
                                Text(artist.name)
                                    .font(.body.weight(.medium))
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)

                                if !artist.genres.isEmpty {
                                    Text(artist.genres.prefix(3).joined(separator: " · "))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }

                            Spacer()

                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    if idx < remainingArtists.count - 1 {
                        Divider()
                            .padding(.leading, 84)
                    }
                }
            }
        }
    }
}

#if DEBUG
private struct MyArtistsPreviewHost: View {
    @StateObject private var session = AppSessionViewModel.preview(isPlaying: true, withTrack: true)

    var body: some View {
        NavigationStack {
            if let uiState = session.uiState, let store = session.appStore {
                MyArtistsView(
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

#Preview("My Artists") {
    MyArtistsPreviewHost()
}
#endif
