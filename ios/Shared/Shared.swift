import Foundation

/// Storage both the app and the widget can reach.
enum Shared {
    static let groupID = "group.com.albumwidget.app"
    static let widgetKind = "PhotoWidget"

    static var defaults: UserDefaults {
        UserDefaults(suiteName: groupID) ?? .standard
    }

    static var folder: URL {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: groupID)
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    /// The picture the widget shows: the photo the user last landed on.
    static var widgetImageURL: URL { folder.appendingPathComponent("widget.jpg") }
}
