import Foundation
import UIKit

struct Photo: Codable, Identifiable, Equatable {
    let id: String
    let url: String
    let width: Int
    let height: Int

    /// Google serves any size when a size suffix is appended to the base link.
    func sized(_ maxPx: Int) -> URL { URL(string: "\(url)=w\(maxPx)-h\(maxPx)")! }
}

/// The part of a photo the widget shows, as fractions of the photo's width and height.
/// It only changes the widget's picture; the photo itself is never altered.
struct Crop: Equatable {
    var x: Double
    var y: Double
    var width: Double
    var height: Double
}

struct AlbumError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// The saved album: its link, photo list, and the photo the user last landed on.
/// Both the app and the widget read and write it.
enum AlbumStore {
    private static var defaults: UserDefaults { Shared.defaults }
    private static var listURL: URL { Shared.folder.appendingPathComponent("photos.json") }

    static var link: String? { defaults.string(forKey: "albumUrl") }
    static var title: String? { defaults.string(forKey: "albumTitle") }

    /// How often to look for new photos in the background, in hours. 0 turns it off.
    static var syncHours: Int {
        get { defaults.object(forKey: "syncHours") as? Int ?? 1 }
        set { defaults.set(newValue, forKey: "syncHours") }
    }

    static func photos() -> [Photo] {
        guard let data = try? Data(contentsOf: listURL),
              let saved = try? JSONDecoder().decode([Photo].self, from: data) else { return [] }
        return saved
    }

    static func currentID(in photos: [Photo]) -> String? {
        if let id = defaults.string(forKey: "currentId"), photos.contains(where: { $0.id == id }) {
            return id
        }
        let index = min(max(defaults.integer(forKey: "currentIndex"), 0), max(photos.count - 1, 0))
        return photos.indices.contains(index) ? photos[index].id : nil
    }

    static func setCurrent(_ id: String, in photos: [Photo]) {
        guard let index = photos.firstIndex(where: { $0.id == id }) else { return }
        defaults.set(id, forKey: "currentId")
        defaults.set(index, forKey: "currentIndex")
    }

    static func crop(for id: String) -> Crop? {
        guard let all = defaults.dictionary(forKey: "crops"),
              let v = all[id] as? [Double], v.count == 4 else { return nil }
        return Crop(x: v[0], y: v[1], width: v[2], height: v[3])
    }

    static func setCrop(_ crop: Crop?, for id: String) {
        var all = defaults.dictionary(forKey: "crops") ?? [:]
        all[id] = crop.map { [$0.x, $0.y, $0.width, $0.height] }
        defaults.set(all, forKey: "crops")
    }

    static func clear() {
        for key in ["albumUrl", "albumTitle", "currentId", "currentIndex", "lastSync", "crops"] {
            defaults.removeObject(forKey: key)
        }
        try? FileManager.default.removeItem(at: listURL)
        try? FileManager.default.removeItem(at: Shared.widgetImageURL)
    }

    /// Downloads the shared album page and saves its photo list.
    @discardableResult
    static func sync(link input: String) async throws -> [Photo] {
        let link = try normalize(input)
        var request = URLRequest(url: link, timeoutInterval: 30)
        request.setValue(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36",
            forHTTPHeaderField: "User-Agent")
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if status == 404 { throw AlbumError(message: "Album not found. The link may have been turned off.") }
        if status != 200 { throw AlbumError(message: "Google Photos returned an error (\(status)).") }
        let html = String(decoding: data, as: UTF8.self)

        let found = parse(html)
        if found.isEmpty {
            throw AlbumError(message: "No photos found. Check that link sharing is turned on for this album.")
        }
        try? JSONEncoder().encode(found).write(to: listURL, options: .atomic)
        defaults.set(link.absoluteString, forKey: "albumUrl")
        defaults.set(title(in: html), forKey: "albumTitle")
        defaults.set(Date().timeIntervalSince1970, forKey: "lastSync")
        return found
    }

    /// Saves the picture the widget shows. Returns false if it couldn't be downloaded.
    @discardableResult
    static func saveWidgetImage(for photo: Photo) async -> Bool {
        let crop = Self.crop(for: photo.id)
        // A cropped photo is fetched larger, so the part that is kept stays sharp.
        let px = crop.map { min(Int(1000 / max($0.width, $0.height, 0.01)), 2000) } ?? 1000
        guard let (data, _) = try? await URLSession.shared.data(from: photo.sized(px)),
              !Task.isCancelled,
              var image = UIImage(data: data) else { return false }
        if let crop { image = cut(image, to: crop) }
        guard let jpeg = image.jpegData(compressionQuality: 0.9) else { return false }
        return (try? jpeg.write(to: Shared.widgetImageURL, options: .atomic)) != nil
    }

    private static func cut(_ image: UIImage, to crop: Crop) -> UIImage {
        let area = CGRect(
            x: crop.x * image.size.width, y: crop.y * image.size.height,
            width: max(crop.width * image.size.width, 1), height: max(crop.height * image.size.height, 1))
        let format = UIGraphicsImageRendererFormat()
        format.scale = image.scale
        format.opaque = true
        return UIGraphicsImageRenderer(size: area.size, format: format).image { _ in
            image.draw(at: CGPoint(x: -area.minX, y: -area.minY))
        }
    }

    // MARK: - Checking for new photos while the app is closed

    /// When the widget should next look at the album, or nil if that is turned off.
    static var nextCheck: Date? {
        guard syncHours > 0, link != nil else { return nil }
        let last = Date(timeIntervalSince1970: defaults.double(forKey: "lastSync"))
        return max(last.addingTimeInterval(Double(syncHours) * 3600), Date().addingTimeInterval(15 * 60))
    }

    /// Reads the album again if it is time to. If photos were added, the widget moves to
    /// the newest one; if the photo it was showing is gone, it moves to one that still exists.
    static func checkIfDue() async {
        guard syncHours > 0, let link else { return }
        let last = defaults.double(forKey: "lastSync")
        guard Date().timeIntervalSince1970 - last >= Double(syncHours) * 3600 - 60 else { return }

        let before = photos()
        guard let shown = currentID(in: before),
              let after = try? await sync(link: link) else { return }
        let known = Set(before.map(\.id))
        guard let target = after.last(where: { !known.contains($0.id) })
                ?? after.first(where: { $0.id == currentID(in: after) }),
              target.id != shown else { return }
        if await saveWidgetImage(for: target) {
            setCurrent(target.id, in: after)
        }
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
