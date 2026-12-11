import SwiftUI
import Nuke
import NukeUI
import Shared

enum CoverImagePipeline {
    static let configureOnce: Void = {
        let dataCache = try? DataCache(name: "com.yawave.ios.cover-cache")
        dataCache?.sizeLimit = 256 * 1024 * 1024

        let imageCache = ImageCache.shared
        imageCache.costLimit = 100 * 1024 * 1024
        imageCache.countLimit = 400

        ImagePipeline.shared = ImagePipeline {
            $0.dataCache = dataCache
            $0.imageCache = imageCache
            $0.dataCachePolicy = .automatic
        }
    }()
}

enum CoverURLResolver {
    static func resolve(_ raw: String?, pixelSize: Int) -> URL? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty else {
            return nil
        }
        let resolvedString: String
        if trimmed.contains("%%") {
            resolvedString = ApiModelsKt.pic(uri: trimmed, size: Int32(max(pixelSize, 100)))
        } else if trimmed.hasPrefix("https://") || trimmed.hasPrefix("http://") {
            resolvedString = trimmed
        } else if trimmed.hasPrefix("//") {
            resolvedString = "https:\(trimmed)"
        } else {
            resolvedString = "https://\(trimmed)"
        }
        return URL(string: resolvedString)
    }
}

struct CoverArtView: View {
    let uri: String?
    let size: CGFloat
    var cornerRadius: CGFloat = 10
    var isCircle: Bool = false
    var isLikes: Bool = false
    var placeholderIcon: String = "music.note"

    private var requestPixelSize: Int {
        Int((size * 2.5).rounded(.up))
    }

    var body: some View {
        let _ = CoverImagePipeline.configureOnce
        Group {
            if isLikes && (uri?.isEmpty ?? true) {
                likesGradientView
            } else if let url = CoverURLResolver.resolve(uri, pixelSize: requestPixelSize) {
                LazyImage(url: url) { state in
                    if let image = state.image {
                        image
                            .resizable()
                            .aspectRatio(contentMode: .fill)
                    } else if isLikes {
                        likesGradientView
                    } else {
                        placeholderView
                    }
                }
            } else {
                placeholderView
            }
        }
        .frame(width: size, height: size)
        .clipShape(clipShape)
    }

    private var clipShape: AnyShape {
        if isCircle {
            AnyShape(Circle())
        } else {
            AnyShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        }
    }

    private var placeholderView: some View {
        ZStack {
            Color.secondary.opacity(0.18)
            Image(systemName: placeholderIcon)
                .font(.system(size: max(14, size * 0.34), weight: .medium))
                .foregroundStyle(.secondary)
        }
    }

    private var likesGradientView: some View {
        ZStack {
            LinearGradient(
                colors: [
                    Color(red: 0.62, green: 0.35, blue: 0.98),
                    Color(red: 0.95, green: 0.31, blue: 0.56),
                ],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            Image(systemName: "heart.fill")
                .font(.system(size: max(16, size * 0.42), weight: .semibold))
                .foregroundStyle(.white)
        }
    }
}

struct CollageCoverView: View {
    let covers: [String]
    let size: CGFloat
    var cornerRadius: CGFloat = 12
    var isLikes: Bool = false

    var body: some View {
        if covers.count >= 4 && !isLikes {
            let half = size / 2
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    CoverArtView(uri: covers[0], size: half, cornerRadius: 0)
                    CoverArtView(uri: covers[1], size: half, cornerRadius: 0)
                }
                HStack(spacing: 0) {
                    CoverArtView(uri: covers[2], size: half, cornerRadius: 0)
                    CoverArtView(uri: covers[3], size: half, cornerRadius: 0)
                }
            }
            .frame(width: size, height: size)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        } else {
            CoverArtView(
                uri: covers.first,
                size: size,
                cornerRadius: cornerRadius,
                isLikes: isLikes
            )
        }
    }
}

/// Overlapping diagonal duo avatars (top-right behind, bottom-left front with cutout ring), Item 24.
struct DuoAvatarsView: View {
    let covers: [String]
    let size: CGFloat
    var cutoutColor: Color = Color(uiColor: .systemBackground)
    var placeholderIcon: String = "person.fill"

    var body: some View {
        let avatarSize = size * 0.64
        let borderWidth = max(2, size * 0.045)
        let firstCover = covers.first
        let secondCover = covers.count > 1 ? covers[1] : covers.first

        ZStack {
            // Back avatar (top-right)
            CoverArtView(
                uri: secondCover,
                size: avatarSize,
                isCircle: true,
                placeholderIcon: placeholderIcon
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)

            // Front avatar (bottom-left) with cutout ring
            CoverArtView(
                uri: firstCover,
                size: avatarSize,
                isCircle: true,
                placeholderIcon: placeholderIcon
            )
            .overlay(
                Circle()
                    .stroke(cutoutColor, lineWidth: borderWidth)
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
        }
        .frame(width: size, height: size)
    }
}

#if DEBUG
#Preview("Cover & Collage Variants") {
    VStack(spacing: 24) {
        HStack(spacing: 24) {
            VStack(spacing: 8) {
                CoverArtView(uri: nil, size: 112, cornerRadius: 16)
                Text("Square")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            VStack(spacing: 8) {
                CoverArtView(
                    uri: nil,
                    size: 112,
                    isCircle: true,
                    placeholderIcon: "person.fill"
                )
                Text("Circle")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }

        HStack(spacing: 24) {
            VStack(spacing: 8) {
                CoverArtView(uri: nil, size: 112, cornerRadius: 16, isLikes: true)
                Text("Likes")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            VStack(spacing: 8) {
                CollageCoverView(covers: ["", "", "", ""], size: 112, cornerRadius: 16)
                Text("2x2 Collage")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }
    .padding(24)
    .preferredColorScheme(.dark)
}
#endif
