import ImageIO
import CoreGraphics
import Foundation
import Vision
#if os(macOS) || targetEnvironment(simulator)
import CoreML
import CoreImage
#endif

enum Recognition {
    static func image(_ data: Data) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        return CGImageSourceCreateThumbnailAtIndex(source, 0, [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: 3200
        ] as CFDictionary)
    }

    static func lines(in image: CGImage, source: String) throws -> [TextLine] {
        do { return try recognize(image, source: source, level: .accurate) }
        catch {
            // Some devices cannot initialize the full recognition model. Keep the
            // compact recognizer as an on-device fallback, never upload the image.
            try Task.checkCancellation()
            return try recognize(image, source: source, level: .fast)
        }
    }

    private static func recognize(_ image: CGImage, source: String, level: VNRequestTextRecognitionLevel) throws -> [TextLine] {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = level
        request.usesLanguageCorrection = level == .accurate
        var options = [VNImageOption: Any]()
        #if os(macOS) || targetEnvironment(simulator)
        // Hosted test runners can expose no Metal device. Leave real iPads on automatic scheduling.
        options[.ciContext] = CIContext(options: [.useSoftwareRenderer: true])
        for device in MLComputeDevice.allComputeDevices {
            if case .cpu = device { request.setComputeDevice(device, for: .main); break }
        }
        #endif
        let supported = (try? request.supportedRecognitionLanguages()) ?? []
        let first = supported.first { $0 == source } ?? supported.first { $0.prefix(2) == source.prefix(2) }
        if let first { request.recognitionLanguages = [first] + ["en-US", "zh-Hans"].filter { $0 != first && supported.contains($0) } }
        else { request.automaticallyDetectsLanguage = true }
        try VNImageRequestHandler(cgImage: image, options: options).perform([request])
        return (request.results ?? []).enumerated().compactMap { id, observation in
            guard let best = observation.topCandidates(1).first else { return nil }
            let rect = pixelRect(observation.boundingBox, width: image.width, height: image.height)
            return TextLine(id: id, text: best.string, rect: rect)
        }
    }

    static func pixelRect(_ normalized: CGRect, width: Int, height: Int) -> CGRect {
        let box = VNImageRectForNormalizedRect(normalized, width, height)
        return CGRect(x: box.minX, y: CGFloat(height) - box.maxY, width: box.width, height: box.height)
    }
}
