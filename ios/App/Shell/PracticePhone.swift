import PhoneKit
import SwiftUI

/// Shows the practice phone exactly as the model sees it: both look at the same drawing.
struct PracticePhone: View {
    let link: DemoLink
    let status: TaskStatus
    let stop: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                VStack(alignment: .leading) {
                    Text("Practice phone").font(.headline)
                    Text(status.words).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                Button("Stop", systemImage: "stop.fill", role: .destructive, action: stop).buttonStyle(.borderedProminent)
            }
            TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                let screen = link.phone.screen
                GeometryReader { area in
                    Image(uiImage: PagePainter.image(of: screen))
                        .resizable()
                        .clipShape(.rect(cornerRadius: 28))
                        .contentShape(.rect)
                        .onTapGesture { place in link.ownerTapped(LinkPoint(place.x / area.size.width, place.y / area.size.height)) }
                        .accessibilityLabel(Text(verbatim: screen.nodes.map(\.text).filter { !$0.isEmpty }.joined(separator: ", ")))
                }
                .aspectRatio(PagePainter.size.width / PagePainter.size.height, contentMode: .fit)
            }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(.background)
    }
}

/// Draws a page of the practice phone.
enum PagePainter {
    static let size = CGSize(width: 390, height: 844)

    static func image(of screen: LinkScreen, scale: CGFloat = 2) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { context in draw(screen, in: context.cgContext) }
    }

    /// 1024 pixels on the long side, which models read well.
    static func picture(of screen: LinkScreen) async -> LinkPicture? {
        let picture = await MainActor.run { image(of: screen, scale: 1024 / size.height) }
        guard let jpeg = picture.jpegData(compressionQuality: 0.8) else { return nil }
        return LinkPicture(jpeg: jpeg, width: Int(picture.size.width * picture.scale), height: Int(picture.size.height * picture.scale))
    }

    private static func draw(_ screen: LinkScreen, in context: CGContext) {
        UIColor(white: 0.95, alpha: 1).setFill()
        context.fill(CGRect(origin: .zero, size: size))
        for node in screen.nodes where node.window == 0 { draw(node) }
        if screen.windows.contains(where: { $0.kind == .keyboard }) {
            UIColor(white: 0.82, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: size.height * 0.62, width: size.width, height: size.height * 0.38))
        }
        guard screen.windows.contains(where: { $0.kind == .dialog }) else { return }
        UIColor(white: 0, alpha: 0.35).setFill()
        context.fill(CGRect(origin: .zero, size: size))
        UIColor.white.setFill()
        UIBezierPath(roundedRect: frame(LinkBox(0.1, 0.33, 0.9, 0.59)), cornerRadius: 20).fill()
        for node in screen.nodes where node.window == 1 { draw(node) }
    }

    private static func frame(_ box: LinkBox) -> CGRect {
        CGRect(x: box.left * size.width, y: box.top * size.height, width: box.width * size.width, height: box.height * size.height)
    }

    private static func draw(_ node: LinkNode) {
        let frame = frame(node.box)
        var text = node.text, color = UIColor.black, align = NSTextAlignment.left
        switch node.kind {
        case .list: return
        case .title: align = .center
        case .button:
            color = .systemBlue
            align = .center
            fill(frame, .white)
        case .input:
            fill(frame, .white)
            if node.focused {
                UIColor.systemBlue.setStroke()
                UIBezierPath(roundedRect: frame.insetBy(dx: 1, dy: 1), cornerRadius: 12).stroke()
            }
            if text.isEmpty { text = node.hint; color = .lightGray }
        default: fill(frame, .white)
        }
        if let on = node.checked {
            let track = CGRect(x: frame.maxX - 66, y: frame.midY - 15, width: 50, height: 30)
            (on ? UIColor.systemGreen : UIColor.lightGray).setFill()
            UIBezierPath(roundedRect: track, cornerRadius: 15).fill()
            UIColor.white.setFill()
            UIBezierPath(ovalIn: CGRect(x: on ? track.maxX - 28 : track.minX + 2, y: track.minY + 2, width: 26, height: 26)).fill()
        }
        let style = NSMutableParagraphStyle()
        style.alignment = align
        style.lineBreakMode = .byTruncatingTail
        let font = UIFont.systemFont(ofSize: 18, weight: node.kind == .title ? .semibold : .regular)
        let line = CGRect(x: frame.minX + 14, y: frame.midY - font.lineHeight / 2, width: frame.width - (node.checked == nil ? 28 : 90), height: font.lineHeight)
        (text as NSString).draw(in: line, withAttributes: [.font: font, .foregroundColor: color, .paragraphStyle: style])
    }

    private static func fill(_ frame: CGRect, _ color: UIColor) {
        color.setFill()
        UIBezierPath(roundedRect: frame, cornerRadius: 12).fill()
    }
}
