import SwiftUI

@main
struct AlbumWidgetApp: App {
    @StateObject private var album = Album()

    var body: some Scene {
        WindowGroup {
            Group {
                if album.photos.isEmpty {
                    SetupView()
                } else {
                    ViewerView()
                }
            }
            .environmentObject(album)
            .preferredColorScheme(.dark)
        }
    }
}

/// First run: paste the album's share link.
struct SetupView: View {
    @EnvironmentObject private var album: Album
    @State private var link = ""
    @State private var error: String?
    @State private var loading = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Choose your album").font(.title.bold())
            Text("1. Open the album in Google Photos\n2. Tap Share, then Create link\n3. Copy the link and paste it here")
                .foregroundStyle(.secondary)
            TextField("https://photos.app.goo.gl/...", text: $link)
                .textFieldStyle(.roundedBorder)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if let error {
                Text(error).font(.footnote).foregroundStyle(.red)
            }
            Button {
                load()
            } label: {
                HStack {
                    if loading { ProgressView() }
                    Text("Load album")
                }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .disabled(loading || link.isEmpty)
        }
        .padding(28)
    }

    private func load() {
        error = nil
        loading = true
        Task {
            do {
                try await album.sync(link: link)
            } catch let problem as AlbumError {
                error = problem.message
            } catch {
                self.error = "Couldn't reach Google Photos. Check your connection and try again."
            }
            loading = false
        }
    }
}

/// The album: swipe through, and the widget follows.
struct ViewerView: View {
    @EnvironmentObject private var album: Album
    @Environment(\.scenePhase) private var scenePhase
    @State private var current: String?
    @State private var notice: String?
    @State private var cropping: Photo?

    var body: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                ForEach(album.photos) { photo in
                    AsyncImage(url: photo.sized(1600)) { image in
                        image.resizable().scaledToFit()
                    } placeholder: {
                        ProgressView()
                    }
                    .containerRelativeFrame([.horizontal, .vertical])
                    .id(photo.id)
                }
            }
            .scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging)
        .scrollPosition(id: $current)
        .scrollIndicators(.hidden)
        .background(.black)
        .ignoresSafeArea()
        .overlay(alignment: .bottom) {
            Text(notice ?? counter)
                .font(.footnote)
                .foregroundStyle(.white.opacity(0.8))
                .shadow(radius: 3)
                .padding(.bottom, 8)
        }
        .contentShape(Rectangle())
        .contextMenu {
            Button("Crop for widget", systemImage: "crop") {
                cropping = album.photos.first { $0.id == current }
            }
            Button("Refresh album", systemImage: "arrow.clockwise") { refresh(silent: false) }
            // Setting: how often new album photos are sent to the app and widget.
            Picker(selection: $album.syncHours) {
                Text("Off").tag(0)
                Text("Every hour").tag(1)
                Text("Every 6 hours").tag(6)
                Text("Once a day").tag(24)
            } label: {
                Label("Check for new photos", systemImage: "clock.arrow.2.circlepath")
            }
            .pickerStyle(.menu)
            Button("Change album", systemImage: "photo.on.rectangle", role: .destructive) { album.clear() }
        }
        .fullScreenCover(item: $cropping) { photo in
            CropView(photo: photo, initial: album.crop(for: photo.id)) { crop in
                album.setCrop(crop, for: photo.id)
            }
        }
        .onAppear {
            current = album.currentID
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            // Every time the app comes to the front, pick up whatever changed in the album.
            guard phase == .active else { return }
            if album.reload() { current = album.currentID }
            refresh(silent: true)
        }
        .onChange(of: current, initial: true) { _, id in
            if let id { album.land(on: id) }
        }
        .onChange(of: album.photos) { _, photos in
            // Keep the same photo in view when the album gains or loses pictures.
            if let current, !photos.contains(where: { $0.id == current }) {
                self.current = album.currentID
            }
        }
    }

    private var counter: String {
        guard let index = album.photos.firstIndex(where: { $0.id == current }) else { return "" }
        return "\(index + 1) / \(album.photos.count)"
    }

    private func refresh(silent: Bool) {
        guard let link = album.link else { return }
        Task {
            let before = album.photos
            let worked = (try? await album.sync(link: link)) != nil
            guard !silent else { return }
            notice = !worked ? "Couldn't refresh the album"
                : album.photos == before ? "Album is up to date" : "Album updated"
            try? await Task.sleep(for: .seconds(2))
            notice = nil
        }
    }
}
