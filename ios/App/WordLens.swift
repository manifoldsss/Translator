import SwiftUI
import SwiftData
import PhotosUI
import UniformTypeIdentifiers

private enum ReadingDrop: Transferable {
    case screenshot(CGImage)
    case text(String)

    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(importedContentType: .image) { data in
            guard let image = Recognition.image(data) else { throw ServiceIssue.invalid }
            return Self.screenshot(image)
        }
        ProxyRepresentation(importing: { (value: String) in Self.text(value) })
    }
}

@main struct WordLens: App {
    private let library = Result { try Library() }

    var body: some Scene {
        WindowGroup {
            switch library {
            case .success(let store):
                Workspace(store: store).modelContainer(store.container).environmentObject(store)
            case .failure(let error):
                ContentUnavailableView("Unable to open library", systemImage: "externaldrive.badge.exclamationmark",
                                       description: Text(error.localizedDescription))
            }
        }
    }
}

struct Workspace: View {
    @ObservedObject var store: Library
    #if canImport(ScreenCaptureKit)
    @StateObject private var capture = Capture()
    @State private var away = false
    #endif
    @Environment(\.scenePhase) private var phase
    @State private var input: ReaderInput?
    @State private var last: CGImage?
    @State private var tab = 0
    @State private var error: String?
    @State private var photo: PhotosPickerItem?

    var body: some View {
        TabView(selection: $tab) {
            Tab("Read", systemImage: "text.viewfinder", value: 0) {
                Home(input: $input, photo: $photo, last: $last) { tab = 3 }
                    #if canImport(ScreenCaptureKit)
                    .environmentObject(capture)
                    #endif
            }
            Tab("History", systemImage: "clock.arrow.circlepath", value: 1) {
                Archive(favorites: false, input: $input)
            }
            Tab("Vocabulary", systemImage: "bookmark", value: 2) {
                Archive(favorites: true, input: $input)
            }
            Tab("Settings", systemImage: "gearshape", value: 3) {
                SettingsView()
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .tint(Color("AccentColor"))
        .preferredColorScheme(store.prefs.scheme)
        .fullScreenCover(item: $input) { item in ReaderView(input: item) }
        .environment(\.locale, store.prefs.locale)
        .task(id: photo) {
            guard let item = photo else { return }
            do {
                guard let data = try await item.loadTransferable(type: Data.self),
                      let picture = await Task.detached(operation: { Recognition.image(data) }).value else { throw ServiceIssue.invalid }
                try Task.checkCancellation()
                photo = nil
                input = ReaderInput(image: picture)
            } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
        }
        .onChange(of: phase) { _, new in
            if new == .active { store.prefs = Library.load() }
            #if canImport(ScreenCaptureKit)
            guard capture.running else { return }
            if new == .background {
                away = true
                last = nil
            } else if away && (new == .inactive || new == .active) {
                // Snapshot on return, before the reader covers the target application.
                away = false
                Task {
                    let frame = await capture.snapshot()
                    if capture.running && !away { last = frame }
                }
            }
            #endif
        }
        #if canImport(ScreenCaptureKit)
        .onChange(of: capture.running) { _, active in
            if !active { away = false; last = nil }
        }
        #endif
        .alert("Import failed", isPresented: Binding(get: { error != nil }, set: { _ in error = nil })) {
            Button("OK") { error = nil }
        } message: { Text(error ?? "") }
    }
}

private struct Home: View {
    @EnvironmentObject private var store: Library
    #if canImport(ScreenCaptureKit)
    @EnvironmentObject private var capture: Capture
    #endif
    @Binding var input: ReaderInput?
    @Binding var photo: PhotosPickerItem?
    @Binding var last: CGImage?
    let openSettings: () -> Void
    @State private var text = ""
    @FocusState private var editing: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if (store.prefs.engine == .api && store.prefs.main.model.isEmpty) ||
                        (store.prefs.engine == .plan && store.prefs.planModel.isEmpty) {
                        Button(action: openSettings) {
                            Label("Choose a model or set up offline translation", systemImage: "gearshape")
                                .multilineTextAlignment(.leading)
                        }.buttonStyle(.bordered)
                    }
                    HStack {
                        LanguageMenu(source: true)
                        Spacer()
                        Button("Swap languages", systemImage: "arrow.left.arrow.right") {
                            let source = store.prefs.source, target = store.prefs.targetCode
                            store.prefs.source = target
                            store.prefs.target = source
                        }.labelStyle(.iconOnly).disabled(store.prefs.source == "auto")
                        Spacer()
                        LanguageMenu(source: false)
                    }.font(.headline)
                    #if canImport(ScreenCaptureKit)
                    VStack(alignment: .leading, spacing: 14) {
                        Label("Read the screen", systemImage: "viewfinder").font(.title2.bold())
                        if capture.running {
                            Text("Switch to your reading app, then return here. Or keep this window beside the text and capture now.")
                            if let image = last {
                                Button("Read previous screen", systemImage: "rectangle.on.rectangle") {
                                    input = ReaderInput(image: image)
                                    last = nil
                                }.buttonStyle(.borderedProminent)
                            }
                            Button("Capture now", systemImage: "camera.viewfinder") {
                                Task {
                                    if let image = await capture.snapshot() {
                                        capture.issue = nil
                                        input = ReaderInput(image: image)
                                    }
                                    else { capture.issue = "No frame yet. Try again." }
                                }
                            }.buttonStyle(.bordered)
                            Button("Stop screen capture", systemImage: "stop.circle", role: .destructive) { capture.stop() }
                        } else {
                            Text("Choose the full display to read other apps. OCR runs on this device. No recording is saved.")
                                .foregroundStyle(.secondary)
                            Button("Start screen capture", systemImage: "rectangle.dashed.badge.record") { capture.begin() }
                                .buttonStyle(.borderedProminent).disabled(capture.pending)
                            if capture.pending { Button("Cancel") { capture.stop() } }
                        }
                        if let issue = capture.issue { Text(issue).foregroundStyle(.red).font(.footnote) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).padding(22)
                    .background(.tint.opacity(0.09), in: RoundedRectangle(cornerRadius: 24))
                    #endif
                    VStack(alignment: .leading, spacing: 10) {
                        PhotosPicker(selection: $photo, matching: .images) {
                            Label("Read a screenshot", systemImage: "photo.on.rectangle")
                        }.buttonStyle(.bordered)
                        Text("Or drag an image here from another window.").font(.footnote).foregroundStyle(.secondary)
                    }
                    Divider()
                    Text("Text").font(.headline)
                    TextField("Type, paste or drop text here", text: $text, axis: .vertical)
                        .lineLimit(4...12).focused($editing).padding(16)
                        .background(.quaternary.opacity(0.6), in: RoundedRectangle(cornerRadius: 18))
                    HStack {
                        PasteButton(payloadType: String.self) { if let first = $0.first { text = first } }
                        Spacer()
                        Button("Translate", systemImage: "arrow.up.right") {
                            editing = false
                            input = ReaderInput(text: text)
                        }.disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                            .buttonStyle(.borderedProminent)
                    }
                    Text("Online translation sends the selected text and word context to your provider. English lookup requests the word from Wikimedia Commons.")
                        .font(.footnote).foregroundStyle(.secondary)
                }.padding(22).frame(maxWidth: 690)
            }.navigationTitle("WordLens").scrollDismissesKeyboard(.interactively)
            .dropDestination(for: ReadingDrop.self) { items, _ in
                guard input == nil, let item = items.first else { return false }
                switch item {
                case .screenshot(let image):
                    editing = false
                    input = ReaderInput(image: image)
                case .text(let value):
                    guard !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
                    text = value
                    editing = true
                }
                return true
            }
        }
    }
}

struct LanguageMenu: View {
    let source: Bool
    @EnvironmentObject private var store: Library
    var body: some View {
        Picker(source ? "From" : "To", selection: source ? $store.prefs.source : $store.prefs.target) {
            if source { Text("Detect language").tag("auto") }
            else { Text("System language").tag("system") }
            ForEach(Preferences.languages, id: \.self) { code in
                Text(store.prefs.locale.localizedString(forIdentifier: code) ?? code).tag(code)
            }
        }.pickerStyle(.menu)
    }
}
