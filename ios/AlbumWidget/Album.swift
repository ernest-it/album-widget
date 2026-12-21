import Foundation
import WidgetKit

/// The app's view of the saved album. The saved copy itself lives in `AlbumStore`,
/// which the widget shares.
@MainActor
final class Album: ObservableObject {
    @Published private(set) var photos: [Photo] = AlbumStore.photos()
    @Published private(set) var title: String? = AlbumStore.title
    @Published var syncHours: Int = AlbumStore.syncHours {
        didSet {
            guard syncHours != oldValue else { return }
            AlbumStore.syncHours = syncHours
            // The widget does the background checking, so it needs to hear about the new pace.
            WidgetCenter.shared.reloadTimelines(ofKind: Shared.widgetKind)
        }
    }

    private var widgetTask: Task<Void, Never>?

    var link: String? { AlbumStore.link }
    var currentID: String? { AlbumStore.currentID(in: photos) }

    /// Remembers the photo the user is on and puts it on the widget.
    func land(on id: String) {
        guard let photo = photos.first(where: { $0.id == id }) else { return }
        AlbumStore.setCurrent(id, in: photos)
        widgetTask?.cancel()
        widgetTask = Task {
            guard await AlbumStore.saveWidgetImage(for: photo), !Task.isCancelled else { return }
            WidgetCenter.shared.reloadTimelines(ofKind: Shared.widgetKind)
        }
    }

    func crop(for id: String) -> Crop? { AlbumStore.crop(for: id) }

    /// Chooses which part of a photo the widget shows. Pass nil to show the whole photo.
    func setCrop(_ crop: Crop?, for id: String) {
        AlbumStore.setCrop(crop, for: id)
        land(on: id)
    }

    func clear() {
        widgetTask?.cancel()
        AlbumStore.clear()
        photos = []
        title = nil
        WidgetCenter.shared.reloadTimelines(ofKind: Shared.widgetKind)
    }

    /// Downloads the shared album page and saves its photo list.
    func sync(link: String) async throws {
        let found = try await AlbumStore.sync(link: link)
        title = AlbumStore.title
        if found != photos { photos = found }
    }

    /// Picks up a photo list the widget saved while the app was closed.
    /// Returns true if it differs from what the app was showing.
    func reload() -> Bool {
        let saved = AlbumStore.photos()
        guard !saved.isEmpty, saved != photos else { return false }
        photos = saved
        title = AlbumStore.title
        return true
    }
}
