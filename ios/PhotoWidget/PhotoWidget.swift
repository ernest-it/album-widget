import SwiftUI
import UIKit
import WidgetKit

struct PhotoEntry: TimelineEntry {
    let date: Date
    let image: UIImage?
}

struct PhotoProvider: TimelineProvider {
    func placeholder(in context: Context) -> PhotoEntry {
        PhotoEntry(date: .now, image: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (PhotoEntry) -> Void) {
        completion(current())
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<PhotoEntry>) -> Void) {
        // The app reloads the widget whenever the user lands on a new photo,
        // so the widget never needs to refresh on its own.
        completion(Timeline(entries: [current()], policy: .never))
    }

    private func current() -> PhotoEntry {
        PhotoEntry(date: .now, image: UIImage(contentsOfFile: Shared.widgetImageURL.path))
    }
}

struct PhotoWidgetView: View {
    let entry: PhotoEntry

    var body: some View {
        Group {
            if entry.image == nil {
                Text("Tap to choose an album")
                    .font(.footnote)
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
            } else {
                Color.clear
            }
        }
        .containerBackground(for: .widget) {
            if let image = entry.image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Color(white: 0.12)
            }
        }
    }
}

@main
struct PhotoWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Shared.widgetKind, provider: PhotoProvider()) { entry in
            PhotoWidgetView(entry: entry)
        }
        .configurationDisplayName("Album Photo")
        .description("Shows the photo you last viewed in your album.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
        .contentMarginsDisabled()
    }
}
