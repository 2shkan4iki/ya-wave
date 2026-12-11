import SwiftUI
import Shared

struct MediaCardView: View {
    let title: String
    let subtitle: String
    let covers: [String]
    var isCircle: Bool = false
    var isLikes: Bool = false
    var explicit: Bool = false
    var width: CGFloat = 152
    var zoomID: String? = nil
    let onTap: () -> Void

    @Environment(\.prepareZoomSource) private var prepareZoomSource

    private var resolvedZoomID: String {
        if let zoomID, !zoomID.isEmpty {
            return zoomID
        }
        return "media:\(isCircle ? "circle" : "rect"):\(title):\(subtitle):\(covers.first ?? "")"
    }

    var body: some View {
        Button {
            prepareZoomSource?(resolvedZoomID)
            onTap()
        } label: {
            VStack(alignment: isCircle ? .center : .leading, spacing: 8) {
                if isCircle {
                    CoverArtView(
                        uri: covers.first,
                        size: width,
                        isCircle: true,
                        placeholderIcon: "person.fill"
                    )
                } else {
                    CollageCoverView(
                        covers: covers,
                        size: width,
                        cornerRadius: 14,
                        isLikes: isLikes
                    )
                }

                VStack(alignment: isCircle ? .center : .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        if explicit {
                            Text("E")
                                .font(.system(size: 8, weight: .bold))
                                .padding(.horizontal, 3)
                                .padding(.vertical, 1)
                                .background(Color.secondary.opacity(0.22), in: RoundedRectangle(cornerRadius: 3, style: .continuous))
                                .foregroundStyle(.secondary)
                        }
                    }

                    if !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .frame(width: width, alignment: isCircle ? .center : .leading)
            }
            .matchedZoomSource(id: resolvedZoomID)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

extension MediaCardView {
    init(card: Card, width: CGFloat = 152, onTap: @escaping () -> Void) {
        self.init(
            title: card.title,
            subtitle: card.subtitle.isEmpty ? card.year : card.subtitle,
            covers: card.covers,
            isCircle: card.round,
            isLikes: TargetHelpersKt.isLikesTarget(target: card.target, playlistKind: nil),
            explicit: card.explicit,
            width: width,
            zoomID: card.target.isEmpty ? nil : "card:\(card.target):\(card.title)",
            onTap: onTap
        )
    }

    init(album: Album, width: CGFloat = 152, onTap: @escaping () -> Void) {
        let subtitle = album.artists.isEmpty
            ? (album.year.map { "\($0.int32Value)" } ?? "")
            : album.artists
        self.init(
            title: album.title,
            subtitle: subtitle,
            covers: album.cover.map { [$0] } ?? [],
            isCircle: false,
            isLikes: false,
            explicit: album.about?.explicit ?? false,
            width: width,
            zoomID: album.id.isEmpty ? nil : "album:\(album.id)",
            onTap: onTap
        )
    }

    init(playlist: Playlist, width: CGFloat = 152, onTap: @escaping () -> Void) {
        self.init(
            title: playlist.title,
            subtitle: playlist.owner,
            covers: playlist.covers,
            isCircle: false,
            isLikes: TargetHelpersKt.isLikesTarget(
                target: ApiTarget.shared.playlist(uid: playlist.uid, kind: playlist.kind),
                playlistKind: playlist.kind
            ),
            explicit: false,
            width: width,
            zoomID: "playlist:\(playlist.uid):\(playlist.kind)",
            onTap: onTap
        )
    }

    init(artist: Artist, width: CGFloat = 128, onTap: @escaping () -> Void) {
        self.init(
            title: artist.name,
            subtitle: "",
            covers: artist.cover.map { [$0] } ?? [],
            isCircle: true,
            isLikes: false,
            explicit: false,
            width: width,
            zoomID: artist.id.isEmpty ? nil : "artist:\(artist.id)",
            onTap: onTap
        )
    }
}

#if DEBUG
#Preview("Media Cards") {
    let cards = IosPreviewFixtures.shared.sampleCards()
    return ScrollView(.horizontal, showsIndicators: false) {
        HStack(alignment: .top, spacing: 14) {
            ForEach(Array(cards.enumerated()), id: \.offset) { _, card in
                MediaCardView(card: card, onTap: {})
            }
        }
        .padding(20)
    }
    .preferredColorScheme(.dark)
}
#endif
