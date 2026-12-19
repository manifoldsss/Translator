import SwiftUI
import SwiftData
import CoreImage

struct ReaderInput: Identifiable {
    let id = UUID()
    var text: String?
    var image: CGImage?
    var saved: Reading?
    var existing: Entry?
}

struct ReaderView: View {
    let input: ReaderInput
    @EnvironmentObject private var store: Library
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var zoomCommand = 0
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var page: Page?
    @State private var index: Int?
    @State private var query: Reading?
    @State private var error: String?
    @State private var draft: String?
    @State private var correction = false
    @State private var anchor: Int?
    @State private var checking = false
    @State private var selected: Set<Int> = []
    @State private var override: Engine?
    @State private var retry = UUID()
    @State private var refresh = false
    @State private var orientation = 0
    @State private var shownImage: CGImage?
    var close: (() -> Void)?

    private var tint: Color { scheme == .dark ? Color(red: 0.53, green: 0.85, blue: 0.72) : Color(red: 0.04, green: 0.41, blue: 0.31) }

    var body: some View {
        NavigationStack {
            GeometryReader { geo in
                let wide = geo.size.width >= 740 && !typeSize.isAccessibilitySize
                HStack(spacing: 0) {
                    if let draft { editor(draft) }
                    else {
                        if let image = shownImage, query == nil || wide {
                            canvas(image)
                            if query != nil { Divider() }
                        }
                        if query != nil {
                            details.frame(width: shownImage != nil && wide ? min(540, geo.size.width * 0.46) : nil)
                        } else if shownImage == nil {
                            if let error { Text(error) }
                            else { ProgressView() }
                        }
                    }
                }.frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .navigationTitle(correction ? "Adjust selection" : "WordLens")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if draft != nil {
                        Button("Cancel") { draft = nil }
                    } else if correction {
                        Button("Cancel") { correction = false; restore() }
                    } else if let q = query, q.mode == .examples {
                        Button("Definition", systemImage: "chevron.left") { change(q.text, q.wordRange, .dictionary) }
                    } else if let q = query, q.wordRange != nil && q.word != q.text {
                        Button("Original", systemImage: "chevron.left") { change(q.text, nil, .passage) }
                    } else if input.image != nil && query != nil {
                        Button("Image", systemImage: "photo") { query = nil; index = nil }
                    }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    if correction {
                        Button("Translate") { applySelected() }.disabled(selected.isEmpty || checking)
                    } else if query == nil && input.image != nil {
                        Button("Rotate", systemImage: "rotate.right") { orientation = (orientation + 1) % 4 }
                    }
                    Button("Appearance", systemImage: scheme == .dark ? "sun.max" : "moon") {
                        store.prefs.card = scheme == .dark ? "light" : "dark"
                    }
                    Button("Close", systemImage: "xmark") { if let close { close() } else { dismiss() } }
                }
            }
        }
        .tint(tint)
        .preferredColorScheme(Preferences.scheme(store.prefs.card) ?? store.prefs.scheme)
        .task(id: orientation) { await load() }
    }

    private func load() async {
        if let saved = input.saved { query = saved; return }
        if let text = input.text { read(text); return }
        guard let image = input.image else { return }
        selected.removeAll()
        index = nil
        anchor = nil
        page = nil
        error = nil
        let turn = orientation
        let source = store.prefs.source
        let picture = await Task.detached(priority: .userInitiated) {
            guard turn != 0 else { return image }
            let rotated = CIImage(cgImage: image).oriented([.up, .right, .down, .left][turn])
            return CIContext().createCGImage(rotated, from: rotated.extent) ?? image
        }.value
        guard !Task.isCancelled else { return }
        shownImage = picture
        do {
            let parsed = try await Task.detached(priority: .userInitiated) {
                try Page(lines: Recognition.lines(in: picture, source: source), height: CGFloat(picture.height))
            }.value
            guard !Task.isCancelled else { return }
            page = parsed
            if parsed.items.isEmpty { error = String(localized: "No readable text. Try rotating the image.") }
        } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
    }

    private func canvas(_ image: CGImage) -> some View {
        VStack(spacing: 6) {
            HStack {
                Group {
                    if let error { Text(error).foregroundStyle(.secondary).font(.callout) }
                    else if page == nil { ProgressView("Recognizing text…") }
                    else { Text(correction ? "Tap lines to add or remove them." : "Tap a paragraph or comment.").font(.callout).foregroundStyle(.secondary) }
                }
                Spacer()
                Button("Zoom or fit", systemImage: "magnifyingglass") { zoomCommand += 1 }
                    .labelStyle(.iconOnly).frame(minWidth: 44, minHeight: 44)
            }
            ImageCanvas(image: image, lines: highlights, selected: selected, tint: tint,
                        zoomCommand: zoomCommand, onPick: pick)
            if correction, !store.prefs.engine.offline, anchor != nil, beforeCorrection != nil {
                Button("Check selection with AI", systemImage: "wand.and.stars") { checking = true }
                    .disabled(checking)
                Text("Only after a tap. The current online provider receives nearby lines.")
                    .font(.caption).foregroundStyle(.secondary)
                if checking { ProgressView() }
            } else if let page, !correction, page.items.isEmpty, !page.excluded.isEmpty {
                Button("Adjust selection") { adjust() }
            } else if let page, !correction {
                Menu("Recognized paragraphs", systemImage: "list.bullet") {
                    ForEach(page.items.indices, id: \.self) { i in
                        Button(String(page.items[i].text.prefix(60))) { choose(i) }
                    }
                }
            }
        }.padding(12)
        .task(id: checking) {
            guard checking else { return }
            defer { checking = false }
            guard let page, let anchor, let beforeCorrection,
                  let request = Correction(page: page, anchor: anchor) else { return }
            do {
                let ids = try await store.suggest(request, for: beforeCorrection)
                guard !Task.isCancelled && correction else { return }
                selected = ids
                error = nil
            } catch { if !Task.isCancelled { self.error = message(error) } }
        }
    }

    private func pick(_ point: CGPoint, scale: CGFloat) {
        guard let page else { return }
        if correction {
            guard !checking else { return }
            let choices = highlights.filter { $0.rect.insetBy(dx: -4 / scale, dy: -5 / scale).contains(point) }
            if let hit = choices.min(by: { abs($0.rect.midY - point.y) < abs($1.rect.midY - point.y) }) {
                if !selected.insert(hit.id).inserted { selected.remove(hit.id) }
                error = nil
            }
        } else if let i = page.hit(point, tolerance: 10 / scale) {
            choose(i)
            anchor = page.items[i].lines.min {
                abs($0.rect.midY - point.y) < abs($1.rect.midY - point.y)
            }?.id
        } else { error = String(localized: "Tap closer to the text.") }
    }

    private var highlights: [TextLine] {
        guard let page else { return [] }
        if correction { return page.items.flatMap(\.lines) + page.excluded }
        return page.items.flatMap(\.lines).filter { selected.contains($0.id) }
    }

    private func editor(_ text: String) -> some View {
        VStack {
            TextEditor(text: Binding(get: { draft ?? "" }, set: { draft = $0 })).font(.body)
            Button("Translate") { draft = nil; read(text) }
                .buttonStyle(.borderedProminent).disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }.padding()
    }

    @State private var beforeCorrection: Reading?
    @State private var previousLines: Set<Int> = []
    private func adjust() {
        error = nil
        previousLines = selected
        beforeCorrection = query
        correction = true
        query = nil
    }

    private func restore() {
        checking = false
        error = nil
        selected = previousLines
        query = beforeCorrection
    }

    private func applySelected() {
        guard let page else { return }
        checking = false
        let text = page.selection(selected)
        if anchor.map(selected.contains) != true {
            index = page.items.firstIndex { $0.lines.contains { selected.contains($0.id) } }
            anchor = index.flatMap { page.items[$0].lines.first { selected.contains($0.id) }?.id }
        }
        correction = false
        error = nil
        read(text)
    }

    private func choose(_ i: Int) {
        guard let page, page.items.indices.contains(i) else { return }
        index = i
        anchor = page.items[i].id
        error = nil
        correction = false
        selected = Set(page.items[i].lines.map(\.id))
        read(page.items[i].text)
    }

    private func read(_ raw: String) {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { error = String(localized: "Share text or a screenshot."); return }
        let word = WordTokens.single(text)
        change(text, word, word == nil ? .passage : .dictionary)
    }

    private func change(_ text: String, _ range: NSRange?, _ mode: ReadingMode) {
        override = nil
        refresh = false
        query = store.prefs.make(text, range, mode)
    }

    @ViewBuilder private var details: some View {
        if let q = query {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if let word = q.word {
                        if q.source == "en" {
                            Pronunciation(word: word, online: !(override ?? historyEngine ?? store.prefs.engine).offline)
                        } else { Text(word).font(.title.bold()) }
                        if q.mode == .examples { Text("More examples").font(.headline).foregroundStyle(tint) }
                    } else {
                        Text("Original · Tap a word").font(.subheadline.bold()).foregroundStyle(tint)
                        WordText(text: q.text) { range in change(q.text, range, .dictionary) }
                        Divider()
                        Text("Translation").font(.subheadline.bold()).foregroundStyle(tint)
                    }
                    AnswerView(query: q, engine: override, existing: q == input.saved && override == nil ? input.existing : nil,
                               change: change, refresh: $refresh)
                        .id(AnswerID(query: q, engine: override, retry: retry))
                    ViewThatFits(in: .horizontal) {
                        HStack { actions(q) }
                        VStack(alignment: .leading) { actions(q) }
                    }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                    if let index, let page {
                        HStack {
                            Button("Previous") { choose(index - 1) }.disabled(index == 0)
                            Spacer()
                            Button("Adjust selection") { adjust() }
                            Spacer()
                            Button("Next") { choose(index + 1) }.disabled(index + 1 == page.items.count)
                        }.font(.subheadline)
                    } else if page != nil {
                        Button("Adjust selection") { adjust() }
                    }
                }.padding(20).frame(maxWidth: 680, alignment: .leading)
            }.frame(maxWidth: .infinity).id(q)
        }
    }

    private var historyEngine: Engine? {
        guard let data = input.existing?.key else { return nil }
        return (try? JSONDecoder().decode(CacheKey.self, from: data))?.route.engine
    }

    @ViewBuilder private func actions(_ q: Reading) -> some View {
        Button("Edit original") { draft = q.text }
        Menu("Translate again") {
            ForEach(Engine.available.filter { q.mode != .examples || !$0.offline }, id: \.self) { e in
                Button(e.rawValue) { override = e; refresh = true; retry = UUID() }
            }
        }
    }
}

private struct AnswerID: Hashable {
    let query: Reading
    let engine: Engine?
    let retry: UUID
}

private struct WordText: View {
    let text: String
    let choose: (NSRange) -> Void

    var body: some View {
        var result = AttributedString(text)
        for r in WordTokens.ranges(text) {
            if let range = Range(r, in: result) {
                result[range].link = URL(string: "wordlens://lookup/\(r.location)/\(r.length)")
                result[range].foregroundColor = .primary
            }
        }
        return Text(result).font(.title3).lineSpacing(5)
            .environment(\.openURL, OpenURLAction { url in
                let parts = url.pathComponents
                guard url.scheme == "wordlens", parts.count == 3, let i = Int(parts[1]), let n = Int(parts[2]) else { return .discarded }
                choose(NSRange(location: i, length: n))
                return .handled
            })
    }
}

private struct AnswerView: View {
    let query: Reading
    let engine: Engine?
    let existing: Entry?
    let change: (String, NSRange?, ReadingMode) -> Void
    @Binding var refresh: Bool
    @EnvironmentObject private var store: Library
    @State private var card: ResultCard?
    @State private var preview = ""
    @State private var problem: String?
    @State private var retry = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let card {
                if card.backup {
                    Button("Retry primary") { retry += 1 }
                }
                Text(card.entry.answer).font(.title3).lineSpacing(4).textSelection(.enabled)
                HStack {
                    Text(card.entry.engine)
                    if card.cached { Label("Cached", systemImage: "clock.arrow.circlepath") }
                }.font(.caption).foregroundStyle(.secondary)
                HStack {
                    if query.mode == .dictionary && !card.engine.offline {
                        Button("More examples") { change(query.text, query.wordRange, .examples) }
                    }
                    if query.wordRange != nil {
                        Button(card.entry.saved ? "Saved" : "Save word", systemImage: card.entry.saved ? "bookmark.fill" : "bookmark") {
                            card.entry.saved.toggle()
                            try? store.container.mainContext.save()
                        }
                    }
                }.font(.subheadline.bold())
            } else if let problem {
                Text(problem).foregroundStyle(.secondary)
                if (engine ?? store.prefs.engine) == .plan {
                    Link("ChatGPT usage", destination: URL(string: "https://chatgpt.com/settings/usage")!)
                }
                Button("Retry") { retry += 1 }
            } else if !preview.isEmpty {
                Text(preview).font(.title3).lineSpacing(4)
            } else { ProgressView("Translating…") }
        }.task(id: retry) {
            if let existing, let key = try? JSONDecoder().decode(CacheKey.self, from: existing.key) {
                card = ResultCard(entry: existing, engine: key.route.engine, backup: false, cached: true)
                return
            }
            card = nil
            preview = ""
            problem = nil
            do {
                let requested = refresh
                refresh = false
                let result = try await store.perform(query, force: engine, refresh: requested || retry > 0,
                                                     retryPrimary: retry > 0) { preview = $0 }
                if !Task.isCancelled { card = result }
            } catch {
                guard !Task.isCancelled else { return }
                problem = message(error)
            }
        }
    }
}

func message(_ error: Error) -> String {
    switch error {
    case ServiceIssue.setup: return String(localized: "Check your HTTPS endpoint, model and key in Settings.")
    case ServiceIssue.noModels: return String(localized: "No models are available for this account.")
    case ServiceIssue.revocationUnconfirmed: return String(localized: "Signed out locally. Check connected apps in ChatGPT settings to confirm disconnection.")
    case ServiceIssue.unavailable(429, _): return String(localized: "Usage or rate limit reached. Try later or choose another engine.")
    case ServiceIssue.invalid: return String(localized: "Unable to read this result. Please try again.")
    case ServiceIssue.login: return String(localized: "Sign in to ChatGPT and choose a model in Settings.")
    case ServiceIssue.unsupportedPair: return String(localized: "This language pair is unavailable. Choose another engine or language.")
    case ServiceIssue.mainAppRequired: return String(localized: "Google offline is available in the main app. Choose Apple here for offline translation.")
    case ServiceIssue.missingPack: return String(localized: "Download the required language packs in the main app first.")
    case ServiceIssue.rejected(let code), ServiceIssue.unavailable(let code, _): return "HTTP \(code)"
    case ServiceIssue.incomplete, ServiceIssue.truncated: return String(localized: "Incomplete response. Try again.")
    default: return error.localizedDescription
    }
}
