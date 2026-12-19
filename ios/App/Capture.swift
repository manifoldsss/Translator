#if canImport(ScreenCaptureKit)
import SwiftUI
import ScreenCaptureKit
import CoreImage

// Keep only the most recent valid screen buffer. No audio, video file or photo-library write.
private final class LatestFrame: NSObject, SCStreamOutput, @unchecked Sendable {
    private let lock = NSLock()
    private var buffer: CVPixelBuffer?
    private let renderer = CIContext(options: [.cacheIntermediates: false])

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer,
                of type: SCStreamOutputType) {
        guard type == .screen, sample.isValid, let pixels = sample.imageBuffer else { return }
        lock.withLock { buffer = pixels }
    }

    func snapshot() async -> CGImage? {
        // Pin the current frame before yielding. The next callback can already
        // contain our own window when returning from the background.
        guard let pixels = lock.withLock({ buffer }) else { return nil }
        return await Task.detached(priority: .userInitiated) { [renderer] in
            let input = CIImage(cvPixelBuffer: pixels)
            return renderer.createCGImage(input, from: input.extent)
        }.value
    }
}

@MainActor final class Capture: NSObject, ObservableObject, SCContentSharingPickerObserver, SCStreamDelegate {
    @Published private(set) var running = false
    @Published private(set) var pending = false
    @Published var issue: LocalizedStringKey?
    private let picker = SCContentSharingPicker.shared
    private let output = DispatchQueue(label: "app.wordlens.frame")
    private var stream: SCStream?
    private var frames: LatestFrame?
    private var attempt = UUID()

    func begin() {
        guard !running && !pending else { return }
        issue = nil
        pending = true
        picker.add(self)
        var config = SCContentSharingPickerConfiguration()
        config.showsMicrophoneControl = false
        picker.defaultConfiguration = config
        picker.isActive = true
        picker.present()
    }

    func stop() {
        let old = stream
        attempt = UUID()
        stream = nil
        frames = nil
        running = false
        pending = false
        picker.remove(self)
        picker.isActive = false
        Task { try? await old?.stopCapture() }
    }

    func snapshot() async -> CGImage? {
        let id = attempt
        guard let frames else { return nil }
        let image = await frames.snapshot()
        return id == attempt ? image : nil
    }

    private func start(_ filter: SCContentFilter) async {
        guard pending || running else { return }
        let id = UUID()
        attempt = id
        let old = stream
        stream = nil
        frames = nil
        running = false
        pending = true
        try? await old?.stopCapture()
        guard attempt == id else { return }
        let config = SCStreamConfiguration()
        config.capturesAudio = false
        let sink = LatestFrame()
        let next = SCStream(filter: filter, configuration: config, delegate: self)
        stream = next
        do {
            try next.addStreamOutput(sink, type: .screen, sampleHandlerQueue: output)
            try await next.startCapture()
            guard attempt == id else { try? await next.stopCapture(); return }
            frames = sink
            running = true
            pending = false
        } catch {
            guard attempt == id else { return }
            stop()
            issue = "\(error.localizedDescription)"
        }
    }

    nonisolated func contentSharingPicker(_ picker: SCContentSharingPicker, didUpdateWith filter: SCContentFilter, for stream: SCStream?) {
        Task { @MainActor in await start(filter) }
    }

    nonisolated func contentSharingPicker(_ picker: SCContentSharingPicker, didCancelFor stream: SCStream?) {
        Task { @MainActor in if pending && !running { stop() } }
    }

    nonisolated func contentSharingPickerStartDidFailWithError(_ error: Error) {
        Task { @MainActor in stop(); issue = "\(error.localizedDescription)" }
    }

    nonisolated func stream(_ stream: SCStream, didStopWithError error: Error) {
        Task { @MainActor in
            guard stream === self.stream else { return }
            stop()
            issue = "\(error.localizedDescription)"
        }
    }
}
#endif
