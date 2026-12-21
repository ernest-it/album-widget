import SwiftUI
import WidgetKit

/// Shows a photo behind a fixed frame; drag and pinch to choose what the widget shows.
/// The photo itself isn't changed.
struct CropView: View {
    let photo: Photo
    let initial: Crop?
    /// Called with the chosen area, or nil to show the whole photo again.
    let onSave: (Crop?) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var image: UIImage?
    @State private var failed = false
    /// Width divided by height of the frame, matching the widget's shape.
    @State private var aspect: CGFloat = 1
    /// How far in the photo is zoomed; 1 means it only just fills the frame.
    @State private var zoom: CGFloat?
    /// The spot of the photo at the middle of the frame, as fractions of its size.
    @State private var center: CGPoint?
    @State private var zoomAtStart: CGFloat?
    @State private var centerAtStart: CGPoint?

    var body: some View {
        VStack(spacing: 0) {
            Text("Drag and pinch to choose what the widget shows.\nThe photo itself isn't changed.")
                .font(.footnote)
                .multilineTextAlignment(.center)
                .foregroundStyle(.secondary)
                .padding(12)
            GeometryReader { geo in
                if let image {
                    editor(image, in: geo.size)
                } else {
                    Group {
                        if failed { Text("Couldn't load the photo").foregroundStyle(.secondary) } else { ProgressView() }
                    }
                    .frame(width: geo.size.width, height: geo.size.height)
                }
            }
            HStack {
                Button("Cancel") { dismiss() }
                Spacer()
                Button("Whole photo") {
                    onSave(nil)
                    dismiss()
                }
                Spacer()
                Button("Done") {
                    if let image { onSave(crop(of: image)) }
                    dismiss()
                }
                .bold()
                .disabled(image == nil)
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 14)
        }
        .background(.black)
        .preferredColorScheme(.dark)
        .task {
            aspect = await Self.widgetAspect()
            if let (data, _) = try? await URLSession.shared.data(from: photo.sized(1600)),
               let loaded = UIImage(data: data) {
                image = loaded
            } else {
                failed = true
            }
        }
    }

    private func editor(_ image: UIImage, in area: CGSize) -> some View {
        let frame = frameSize(in: area)
        let layout = CropLayout(image: image.size, frame: frame, aspect: aspect, initial: initial)
        let zoom = layout.clamp(zoom: self.zoom ?? layout.startZoom)
        let center = layout.clamp(center: self.center ?? layout.startCenter, zoom: zoom)
        let shown = layout.shownSize(zoom: zoom)

        return ZStack {
            Image(uiImage: image)
                .resizable()
                .frame(width: shown.width, height: shown.height)
                .offset(x: (0.5 - center.x) * shown.width, y: (0.5 - center.y) * shown.height)
            // Dim everything outside the frame.
            Path { path in
                path.addRect(CGRect(origin: .zero, size: area))
                path.addRect(CGRect(
                    x: (area.width - frame.width) / 2, y: (area.height - frame.height) / 2,
                    width: frame.width, height: frame.height))
            }
            .fill(Color.black.opacity(0.7), style: FillStyle(eoFill: true))
            Rectangle()
                .stroke(Color.white, lineWidth: 2)
                .frame(width: frame.width, height: frame.height)
        }
        .frame(width: area.width, height: area.height)
        .clipped()
        .contentShape(Rectangle())
        .gesture(
            DragGesture()
                .onChanged { drag in
                    let start = centerAtStart ?? center
                    centerAtStart = start
                    self.zoom = zoom
                    self.center = layout.clamp(
                        center: CGPoint(
                            x: start.x - drag.translation.width / shown.width,
                            y: start.y - drag.translation.height / shown.height),
                        zoom: zoom)
                }
                .onEnded { _ in centerAtStart = nil }
        )
        .simultaneousGesture(
            MagnificationGesture()
                .onChanged { amount in
                    let start = zoomAtStart ?? zoom
                    zoomAtStart = start
                    let next = layout.clamp(zoom: start * amount)
                    self.zoom = next
                    self.center = layout.clamp(center: center, zoom: next)
                }
                .onEnded { _ in zoomAtStart = nil }
        )
    }

    private func frameSize(in area: CGSize) -> CGSize {
        let width = max(min(area.width - 48, (area.height - 48) * aspect), 1)
        return CGSize(width: width, height: width / aspect)
    }

    /// The area inside the frame right now. Zoom and centre are saved in a shape that doesn't
    /// depend on the screen, so any frame of the right proportions gives the same answer.
    private func crop(of image: UIImage) -> Crop {
        let frame = CGSize(width: aspect, height: 1)
        let layout = CropLayout(image: image.size, frame: frame, aspect: aspect, initial: initial)
        let zoom = layout.clamp(zoom: self.zoom ?? layout.startZoom)
        let center = layout.clamp(center: self.center ?? layout.startCenter, zoom: zoom)
        let shown = layout.shownSize(zoom: zoom)
        let width = frame.width / shown.width
        let height = frame.height / shown.height
        return Crop(
            x: Double(max(center.x - width / 2, 0)), y: Double(max(center.y - height / 2, 0)),
            width: Double(min(width, 1)), height: Double(min(height, 1)))
    }

    /// The shape of the widget on the Home Screen, or square if none is placed.
    private static func widgetAspect() async -> CGFloat {
        let placed: [WidgetInfo] = await withCheckedContinuation { done in
            WidgetCenter.shared.getCurrentConfigurations { result in
                done.resume(returning: (try? result.get()) ?? [])
            }
        }
        switch placed.first(where: { $0.kind == Shared.widgetKind })?.family {
        case .systemMedium: return 2.13
        case .systemLarge: return 0.95
        default: return 1
        }
    }
}

/// The sums behind the crop screen: how big the photo is drawn and how far it may move.
private struct CropLayout {
    let image: CGSize
    let frame: CGSize
    let aspect: CGFloat
    let initial: Crop?

    /// The scale at which the photo only just fills the frame.
    private var fill: CGFloat { max(frame.width / image.width, frame.height / image.height) }

    func shownSize(zoom: CGFloat) -> CGSize {
        CGSize(width: image.width * fill * zoom, height: image.height * fill * zoom)
    }

    /// Opens on the saved crop, centred, even if the widget's shape changed since.
    var startZoom: CGFloat {
        guard let initial, initial.width > 0, initial.height > 0 else { return 1 }
        let scale = max(
            frame.width / (CGFloat(initial.width) * image.width),
            frame.height / (CGFloat(initial.height) * image.height))
        return scale / fill
    }

    var startCenter: CGPoint {
        guard let initial else { return CGPoint(x: 0.5, y: 0.5) }
        return CGPoint(x: initial.x + initial.width / 2, y: initial.y + initial.height / 2)
    }

    func clamp(zoom: CGFloat) -> CGFloat { min(max(zoom, 1), 8) }

    /// Stops the photo from leaving a gap inside the frame.
    func clamp(center: CGPoint, zoom: CGFloat) -> CGPoint {
        let shown = shownSize(zoom: zoom)
        let halfW = min(frame.width / shown.width / 2, 0.5)
        let halfH = min(frame.height / shown.height / 2, 0.5)
        return CGPoint(
            x: min(max(center.x, halfW), 1 - halfW),
            y: min(max(center.y, halfH), 1 - halfH))
    }
}
