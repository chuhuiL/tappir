import CoreGraphics
import Foundation
import ImageIO
import PhoneKit
import UniformTypeIdentifiers

/// Works on the CPU only: iOS takes the graphics chip away from an app that is not in front.
enum Pictures {
    private static func thumbnail(_ png: Data, side: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(png as CFData, nil) else { return nil }
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: side,
                                        kCGImageSourceCreateThumbnailWithTransform: true]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    @Sendable static func shrink(_ png: Data) -> LinkPicture? {
        guard let image = thumbnail(png, side: 1024) else { return nil }
        let jpeg = NSMutableData()
        guard let target = CGImageDestinationCreateWithData(jpeg, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(target, image, [kCGImageDestinationLossyCompressionQuality: 0.8] as CFDictionary)
        guard CGImageDestinationFinalize(target) else { return nil }
        return LinkPicture(jpeg: jpeg as Data, width: image.width, height: image.height)
    }

    /// A number for how the screen looks from afar. The clock and the dots of the status bar don't count.
    @Sendable static func digest(_ png: Data) -> UInt64 {
        let width = 24, height = 52
        var gray = [UInt8](repeating: 0, count: width * height)
        guard let image = thumbnail(png, side: 208), let context = CGContext(data: &gray, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
                                      space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return 0 }
        context.interpolationQuality = .medium
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        var hash: UInt64 = 0xcbf2_9ce4_8422_2325
        for value in gray.dropFirst(width * 4) { hash = (hash ^ UInt64(value >> 4)) &* 0x100_0000_01b3 }
        return hash
    }
}
