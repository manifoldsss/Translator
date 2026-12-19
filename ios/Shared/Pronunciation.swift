import SwiftUI
import AVFoundation
import CryptoKit

private struct Clip {
    let audio: Data
    let source: URL
}

private actor Recordings {
    static let shared = Recordings()
    private lazy var uk: [String: String] = {
        guard let file = Bundle.main.url(forResource: "uk-recordings", withExtension: "tsv"),
              let text = try? String(contentsOf: file, encoding: .utf8) else { return [:] }
        var result = [String: String]()
        for row in text.split(whereSeparator: \.isNewline) {
            let parts = row.split(separator: "\t")
            if parts.count == 3 { result[String(parts[0])] = String(parts[1]) }
        }
        return result
    }()

    func clip(_ word: String, british: Bool, online: Bool) async -> Clip? {
        let key = word.lowercased().replacingOccurrences(of: "’", with: "'")
        guard key.count < 65, key.range(of: #"^[a-z]+(?:['-][a-z]+)*$"#, options: .regularExpression) != nil else { return nil }
        let name = british ? (uk[key] ?? "En-uk-\(key).ogg") : "En-us-\(key).ogg"
        guard let page = URL(string: "https://commons.wikimedia.org/wiki/File:" + name) else { return nil }
        let folder = URL.cachesDirectory.appendingPathComponent("Recordings", isDirectory: true)
        let file = folder.appendingPathComponent(name + ".clip")
        let fm = FileManager.default
        if let data = try? Data(contentsOf: file) {
            try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
            return Clip(audio: data, source: page)
        }
        guard online else { return nil }
        // The hash only identifies a Commons storage bucket. Request their MP3 transcode for Ogg.
        let prefix = String(format: "%02x", Insecure.MD5.hash(data: Data(name.utf8)).first ?? 0)
        let bucket = "\(prefix.prefix(1))/\(prefix)/\(name)"
        let resource = name.hasSuffix(".wav") ? bucket : "transcoded/\(bucket)/\(name).mp3"
        guard let url = URL(string: "https://upload.wikimedia.org/wikipedia/commons/" + resource) else { return nil }
        var request = URLRequest(url: url, timeoutInterval: 4)
        request.setValue("WordLens/0.9.1 (https://github.com/manifoldsss/Translator)", forHTTPHeaderField: "User-Agent")
        do {
            let (data, response) = try await Transport.session.data(for: request)
            try Task.checkCancellation()
            guard (response as? HTTPURLResponse)?.statusCode == 200, data.count < 524288,
                  response.mimeType?.hasPrefix("audio/") == true else { return nil }
            try? fm.createDirectory(at: folder, withIntermediateDirectories: true)
            try? data.write(to: file, options: .atomic)
            let files = (try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
            if files.count > 128 {
                let oldest = files.map { ($0, (try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) }
                    .sorted { $0.1 > $1.1 }.dropFirst(128)
                for (old, _) in oldest { try? fm.removeItem(at: old) }
            }
            return Clip(audio: data, source: page)
        } catch { return nil }
    }
}

@MainActor private final class Speaker: ObservableObject {
    @Published var clips = [String: Clip]()
    @Published var status: LocalizedStringKey?
    @Published var missing = false
    private var loads: [String: Task<Clip?, Never>] = [:]
    private var playback: Task<Void, Never>?
    private var player: AVAudioPlayer?
    private let speech = AVSpeechSynthesizer()
    let accents = ["en-US", "en-GB"]

    func prepare(_ word: String, online: Bool) async {
        stop()
        clips.removeAll()
        for accent in accents {
            loads[accent] = Task { await Recordings.shared.clip(word, british: accent == "en-GB", online: online) }
        }
        for (accent, task) in loads {
            let clip = await task.value
            guard !Task.isCancelled else { return }
            clips[accent] = clip
        }
    }

    func stop() {
        loads.values.forEach { $0.cancel() }
        loads.removeAll()
        playback?.cancel()
        player?.stop()
        speech.stopSpeaking(at: .immediate)
        status = nil
        missing = false
    }

    func play(_ word: String, accent: String) {
        playback?.cancel()
        speech.stopSpeaking(at: .immediate)
        player?.stop()
        missing = false
        status = "Loading voice…"
        playback = Task {
            let clip = await loads[accent]?.value
            guard !Task.isCancelled else { return }
            if let clip, let recording = try? AVAudioPlayer(data: clip.audio), recording.duration <= 10, recording.play() {
                player = recording
                status = nil
                return
            }
            guard let voice = AVSpeechSynthesisVoice.speechVoices().filter({ $0.language == accent })
                .max(by: { $0.quality.rawValue < $1.quality.rawValue }) else {
                status = "Accent unavailable on this device."
                missing = true
                return
            }
            let spoken = AVSpeechUtterance(string: word)
            spoken.voice = voice
            speech.speak(spoken)
            status = "On-device voice"
        }
    }
}

struct Pronunciation: View {
    let word: String
    let online: Bool
    @StateObject private var speaker = Speaker()
    @State private var expanded = false

    var body: some View {
        VStack(alignment: .leading) {
            HStack {
                Text(word).font(.title.bold()).frame(maxWidth: .infinity, alignment: .leading)
                ForEach(speaker.accents, id: \.self) { accent in
                    Button { speaker.play(word, accent: accent) } label: {
                        HStack(spacing: 3) {
                            Text(accent == "en-US" ? "US" : "UK")
                            Image(systemName: "speaker.wave.2.fill")
                        }.frame(minWidth: 44, minHeight: 44)
                    }
                }
                Button { expanded.toggle() } label: {
                    Image(systemName: "questionmark.circle").foregroundStyle(.secondary).frame(width: 32, height: 44)
                }.accessibilityLabel("Audio sources and licenses")
            }
            if let text = speaker.status { Text(text).font(.caption).foregroundStyle(.secondary) }
            if speaker.missing && online {
                Link("Cambridge Dictionary", destination: URL(string: "https://dictionary.cambridge.org/pronunciation/english/")!.appendingPathComponent(word))
            }
            if expanded {
                Text("Recordings from Wikimedia Commons. Each file page lists its author and license.").font(.footnote)
                ForEach(speaker.accents, id: \.self) { accent in
                    if let clip = speaker.clips[accent] {
                        Link(destination: clip.source) { Text(accent + " · ") + Text("Credits and license") }
                    }
                }
            }
        }.task(id: "\(word) \(online)") { await speaker.prepare(word, online: online) }
        .onDisappear { speaker.stop() }
    }
}
