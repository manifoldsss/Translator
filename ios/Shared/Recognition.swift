import ImageIO
import CoreGraphics
import Foundation
import Vision
#if os(macOS) || targetEnvironment(simulator)
import CoreML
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
        let request = VNRecognizeTextRequest()
        #if os(macOS) || targetEnvironment(simulator)
        // Hosted test runners can expose no Metal device. Leave real iPads on automatic scheduling.
        for device in MLComputeDevice.allComputeDevices {
            if case .cpu = device { request.setComputeDevice(device, for: .main); break }
        }
        #endif
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = true
        let supported = (try? request.supportedRecognitionLanguages()) ?? []
        let first = supported.first { $0 == source } ?? supported.first { $0.prefix(2) == source.prefix(2) }
        if let first { request.recognitionLanguages = [first] + ["en-US", "zh-Hans"].filter { $0 != first && supported.contains($0) } }
        else { request.automaticallyDetectsLanguage = true }
        try VNImageRequestHandler(cgImage: image).perform([request])
        return (request.results ?? []).enumerated().compactMap { id, observation in
            guard let best = observation.topCandidates(1).first else { return nil }
            let box = VNImageRectForNormalizedRect(observation.boundingBox, image.width, image.height)
            let rect = CGRect(x: box.minX, y: CGFloat(image.height) - box.maxY, width: box.width, height: box.height)
            return TextLine(id: id, text: best.string, rect: rect)
        }
    }
}
