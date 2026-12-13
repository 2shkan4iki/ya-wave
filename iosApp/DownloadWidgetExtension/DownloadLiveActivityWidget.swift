import ActivityKit
import SwiftUI
import WidgetKit

@main
struct DownloadWidgetBundle: WidgetBundle {
    var body: some Widget {
        DownloadLiveActivityWidget()
    }
}

struct DownloadLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: DownloadActivityAttributes.self) { context in
            LockScreenDownloadView(state: context.state)
                .activityBackgroundTint(Color.black.opacity(0.88))
                .activitySystemActionForegroundColor(Color.green)
                .widgetURL(URL(string: "yandexmusic://offline"))
        } dynamicIsland: { context in
            let state = context.state
            let clampedProgress = min(max(state.progress, 0.0), 1.0)
            let percent = Int((clampedProgress * 100.0).rounded())

            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: state.isFinished ? "checkmark.circle.fill" : "arrow.down.circle.fill")
                        .font(.title2)
                        .foregroundStyle(Color.green)
                        .padding(.leading, 4)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 2) {
                        Text("\(percent)%")
                            .font(.headline.monospacedDigit())
                            .foregroundStyle(.white)
                        Text("\(state.completedCount)/\(state.totalCount)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    .padding(.trailing, 4)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 6) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(displayTitle(for: state))
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                            if let subtitle = displaySubtitle(for: state) {
                                Text(subtitle)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                        ProgressView(value: clampedProgress)
                            .progressViewStyle(.linear)
                            .tint(.green)
                    }
                    .padding(.horizontal, 4)
                    .padding(.bottom, 4)
                }
            } compactLeading: {
                Image(systemName: state.isFinished ? "checkmark.circle.fill" : "arrow.down.circle.fill")
                    .foregroundStyle(.green)
            } compactTrailing: {
                if state.isFinished {
                    Image(systemName: "checkmark")
                        .font(.caption2.weight(.bold))
                        .foregroundStyle(.green)
                } else {
                    Text("\(percent)%")
                        .font(.caption2.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.green)
                }
            } minimal: {
                ZStack {
                    Circle()
                        .stroke(Color.green.opacity(0.25), lineWidth: 2)
                    Circle()
                        .trim(from: 0, to: clampedProgress)
                        .stroke(Color.green, style: StrokeStyle(lineWidth: 2, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                    Image(systemName: state.isFinished ? "checkmark" : "arrow.down")
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.green)
                }
                .padding(2)
            }
            .widgetURL(URL(string: "yandexmusic://offline"))
            .keylineTint(Color.green)
        }
    }
}

private struct LockScreenDownloadView: View {
    let state: DownloadActivityAttributes.ContentState

    var body: some View {
        let clampedProgress = min(max(state.progress, 0.0), 1.0)
        let percent = Int((clampedProgress * 100.0).rounded())

        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Image(systemName: state.isFinished ? "checkmark.circle.fill" : "arrow.down.circle.fill")
                    .font(.title2)
                    .foregroundStyle(Color.green)

                VStack(alignment: .leading, spacing: 2) {
                    Text(displayTitle(for: state))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    if let subtitle = displaySubtitle(for: state) {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 8)

                VStack(alignment: .trailing, spacing: 2) {
                    Text("\(percent)%")
                        .font(.subheadline.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.white)
                    Text("\(state.completedCount) / \(state.totalCount)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }

            ProgressView(value: clampedProgress)
                .progressViewStyle(.linear)
                .tint(.green)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
    }
}

private func displayTitle(for state: DownloadActivityAttributes.ContentState) -> String {
    if state.isFinished {
        if state.totalCount <= 1 && !state.trackTitle.isEmpty {
            return state.trackTitle
        }
        return "Загрузка завершена"
    }
    if !state.trackTitle.isEmpty {
        return state.trackTitle
    }
    return "Скачивание..."
}

private func displaySubtitle(for state: DownloadActivityAttributes.ContentState) -> String? {
    if state.isFinished {
        if state.totalCount > 1 {
            return "Скачано \(state.completedCount) из \(state.totalCount)"
        }
        if !state.trackArtist.isEmpty {
            return "\(state.trackArtist) • Загрузка завершена"
        }
        return "Загрузка завершена"
    }
    return state.trackArtist.isEmpty ? nil : state.trackArtist
}
