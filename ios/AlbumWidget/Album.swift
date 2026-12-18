import Foundation
import UIKit
import WidgetKit

struct Photo: Codable, Identifiable, Equatable {
    let id: String
    let url: String
    let width: Int
    let height: Int

    /// Google serves any size when a size suffix is appended to the base link.
    func sized(_ maxPx: Int) -> URL { URL(string: "\(url)=w\(maxPx)-h\(maxPx)")! }
}

struct AlbumError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// Holds the album link, its photo list, and which photo the user last landed on.
@MainActor
final class Album: ObservableObject {
    @Published private(set) var photos: [Photo] = []
    @Published private(set) var title: String?

    private let defaults = Shared.defaults
    private var listURL: URL { Shared.folder.appendingPathComponent("photos.json") }
    private var widgetTask: Task<Void, Never>?

    var link: String? { defaults.string(forKey: "albumUrl") }

    init() {
        title = defaults.string(forKey: "albumTitle")
        if let data = try? Data(contentsOf: listURL),
           let saved = try? JSONDecoder().decode([Photo].self, from: data) {
            photos = saved
        }
    }

    var currentID: String? {
        if let id = defaults.string(forKey: "currentId"), photos.contains(where: { $0.id == id }) {
            return id
        }
        let index = min(max(defaults.integer(forKey: "currentIndex"), 0), max(photos.count - 1, 0))
        return photos.indices.contains(index) ? photos[index].id : nil
    }

    /// Remembers the photo the user is on and puts it on the widget.
    func land(on id: String) {
        guard let index = photos.firstIndex(where: { $0.id == id }) else { return }
        defaults.set(id, forKey: "currentId")
        defaults.set(index, forKey: "currentIndex")
        let photo = photos[index]
        widgetTask?.cancel()
        widgetTask = Task {
            guard let (data, _) = try? await URLSession.shared.data(from: photo.sized(1000)),
                  !Task.isCancelled,
                  let image = UIImage(data: data),
                  let jpeg = image.jpegData(compressionQuality: 0.9) else { return }
            try? jpeg.write(to: Shared.widgetImageURL, options: .atomic)
            WidgetCenter.shared.reloadTimelines(ofKind: Shared.widgetKind)
        }
    }

    func clear() {
        widgetTask?.cancel()
        for key in ["albumUrl", "albumTitle", "currentId", "currentIndex"] {
            defaults.removeObject(forKey: key)
        }
        try? FileManager.default.removeItem(at: listURL)
        try? FileManager.default.removeItem(at: Shared.widgetImageURL)
        photos = []
        title = nil
        WidgetCenter.shared.reloadTimelines(ofKind: Shared.widgetKind)
    }

    /// Downloads the shared album page and saves its photo list.
    func sync(link input: String) async throws {
        let link = try Self.normalize(input)
        var request = URLRequest(url: link, timeoutInterval: 30)
        request.setValue(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36",
            forHTTPHeaderField: "User-Agent")
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if status == 404 { throw AlbumError(message: "Album not found. The link may have been turned off.") }
        if status != 200 { throw AlbumError(message: "Google Photos returned an error (\(status)).") }
        let html = String(decoding: data, as: UTF8.self)

        let found = Self.parse(html)
        if found.isEmpty {
            throw AlbumError(message: "No photos found. Check that link sharing is turned on for this album.")
        }
        let name = Self.title(in: html)
        try? JSONEncoder().encode(found).write(to: listURL, options: .atomic)
        defaults.set(link.absoluteString, forKey: "albumUrl")
        defaults.set(name, forKey: "albumTitle")
        title = name
        if found != photos { photos = found }
    }

    // MARK: - Reading the share page

    static func normalize(_ input: String) throws -> URL {
        // People often paste the whole "Check out this album: <link>" share text.
        let pattern = #"https://(photos\.app\.goo\.gl|photos\.google\.com)/\S+"#
        guard let range = input.range(of: pattern, options: .regularExpression),
              let url = URL(string: String(input[range])) else {
            throw AlbumError(message: "That doesn't look like a Google Photos share link.")
        }
        return url
    }

    static func parse(_ html: String) -> [Photo] {
        let pattern = #"\["(AF1Qip[\w-]+)",\["(https://lh3\.googleusercontent\.com/[\w/-]+)",(\d+),(\d+)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        let text = html as NSString
        var seen = Set<String>()
        var result: [Photo] = []
        for match in regex.matches(in: html, range: NSRange(location: 0, length: text.length)) {
            let id = text.substring(with: match.range(at: 1))
            guard seen.insert(id).inserted else { continue }
            result.append(Photo(
                id: id,
                url: text.substring(with: match.range(at: 2)),
                width: Int(text.substring(with: match.range(at: 3))) ?? 0,
                height: Int(text.substring(with: match.range(at: 4))) ?? 0))
        }
        return result
    }

    static func title(in html: String) -> String? {
        guard let start = html.range(of: "<title>"),
              let end = html.range(of: "</title>", range: start.upperBound..<html.endIndex) else { return nil }
        var name = String(html[start.upperBound..<end.lowerBound])
        if name.hasSuffix(" - Google Photos") { name.removeLast(" - Google Photos".count) }
        return name.trimmingCharacters(in: .whitespaces)
    }
}
