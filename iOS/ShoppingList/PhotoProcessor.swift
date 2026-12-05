import UIKit

/// Prepares photos for upload: upright, no metadata (EXIF/GPS), within the
/// server limits (photo 10 MB, thumbnail 200 KB).
enum PhotoProcessor {
    static func prepare(_ image: UIImage) -> (full: Data, thumb: Data)? {
        guard let full = encode(image, maxSide: 1600, quality: 0.8, limit: 4_500_000),
              let thumb = encode(image, maxSide: 320, quality: 0.7, limit: 180_000) else {
            return nil
        }
        return (full, thumb)
    }

    private static func encode(_ image: UIImage, maxSide: CGFloat, quality: CGFloat, limit: Int) -> Data? {
        var side = maxSide
        var currentQuality = quality
        for _ in 0..<8 {
            let scaled = resized(image, maxSide: side)
            if let data = scaled.jpegData(compressionQuality: currentQuality), data.count <= limit {
                return data
            }
            currentQuality = max(0.3, currentQuality - 0.1)
            side *= 0.85
        }
        return nil
    }

    private static func resized(_ image: UIImage, maxSide: CGFloat) -> UIImage {
        let size = image.size
        let longest = max(size.width, size.height)
        guard longest > 0 else { return image }
        let scale = min(1, maxSide / longest)
        let target = CGSize(width: max(1, (size.width * scale).rounded()),
                            height: max(1, (size.height * scale).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: target, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: target))
        }
    }
}
