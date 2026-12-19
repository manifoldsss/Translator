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
    @Environment(\.horizontalSizeClass) private var size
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
            Group {
                if let draft { editor(draft) }
                else if let image = shownImage, size == .regular && query != nil {
                    HStack(spacing: 0) {
                        canvas(image)
                        Divider()
                        details.frame(width: 370)
                    }
                } else if query != nil { details }
                else if let image = shownImage { canvas(image) }
                else if let error { Text(error) }
                else { ProgressView() }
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
                        Button("Translate") { applySelected() }.disabled(selected.isEmpty)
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
        } catch { self.error = error.localizedDescription }
    }

    private func canvas(_ image: CGImage) -> some View {
        VStack(spacing: 6) {
            if let error { Text(error).foregroundStyle(.secondary).font(.callout) }
            else if page == nil { ProgressView("Recognizing text…") }
            else { Text(correction ? "Tap lines to add or remove them." : "Tap a paragraph or comment.").font(.callout).foregroundStyle(.secondary) }
            GeometryReader { geo in
                let scale = min(geo.size.width / CGFloat(image.width), geo.size.height / CGFloat(image.height))
                let w = CGFloat(image.width) * scale
                let h = CGFloat(image.height) * scale
                ZStack(alignment: .topLeading) {
                    Image(decorative: image, scale: 1).resizable().frame(width: w, height: h)
                    ForEach(highlights) { line in
                        let active = selected.contains(line.id)
                        RoundedRectangle(cornerRadius: 3)
                            .fill(active ? tint.opacity(0.24) : Color.clear)
                            .stroke(tint.opacity(active ? 0.8 : 0.35), lineWidth: 1)
                            .frame(width: line.rect.width * scale, height: line.rect.height * scale)
                            .offset(x: line.rect.minX * scale, y: line.rect.minY * scale)
                    }
                }
                .frame(width: w, height: h)
                .contentShape(Rectangle())
                .onTapGesture { p in
                    guard scale > 0, let page else { return }
                    let point = CGPoint(x: p.x / scale, y: p.y / scale)
                    if correction {
                        let choices = highlights.filter { $0.rect.insetBy(dx: -4 / scale, dy: -5 / scale).contains(point) }
                        if let hit = choices.min(by: { abs($0.rect.midY - point.y) < abs($1.rect.midY - point.y) }) {
                            if !selected.insert(hit.id).inserted { selected.remove(hit.id) }
                        }
                    } else if let i = page.hit(point, tolerance: 10 / scale) {
                        choose(i)
                        anchor = page.items[i].lines.min {
                            abs($0.rect.midY - point.y) < abs($1.rect.midY - point.y)
                        }?.id
                    } else { error = String(localized: "Tap closer to the text.") }
                }
                .position(x: geo.size.width / 2, y: geo.size.height / 2)
            }
            if correction, !store.prefs.engine.offline {
                Button("Check selection with AI", systemImage: "wand.and.stars") { checking = true }
                    .disabled(checking)
                Text("Only after a tap. The current online provider receives nearby lines.")
                    .font(.caption).foregroundStyle(.secondary)
                if checking { ProgressView() }
            } else if let page {
                Menu("Recognized paragraphs", systemImage: "list.bullet") {
                    ForEach(page.items.indices, id: \.self) { i in
                        Button(String(page.items[i].text.prefix(60))) { choose(i) }
                    }
                }.disabled(correction)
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
    private func restore() {
        checking = false
        selected = previousLines
        query = beforeCorrection
    }

    private func applySelected() {
        guard let page else { return }
        checking = false
        let groups = page.items.flatMap(\.groups).map { $0.filter { selected.contains($0.id) } }.filter { !$0.isEmpty }
        let extra = page.excluded.filter { selected.contains($0.id) }.map { [$0] }
        let joined = (groups + extra).sorted { $0[0].rect.midY < $1[0].rect.midY }
        correction = false
        read(Passage(groups: joined).text)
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
        guard !text.isEmpty else { return }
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
                            Button("Adjust selection") {
                                previousLines = selected
                                beforeCorrection = query
                                correction = true
                                query = nil
                            }
                            Spacer()
                            Button("Next") { choose(index + 1) }.disabled(index + 1 == page.items.count)
                        }.font(.subheadline)
                    }
                }.padding(20).frame(maxWidth: 680, alignment: .leading)
            }.frame(maxWidth: .infinity)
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
    case ServiceIssue.login: return String(localized: "Sign in to ChatGPT and choose a model in Settings.")
    case ServiceIssue.unsupportedPair: return String(localized: "This language pair is unavailable. Choose another engine or language.")
    case ServiceIssue.mainAppRequired: return String(localized: "Google offline is available in the main app. Choose Apple here for offline translation.")
    case ServiceIssue.missingPack: return String(localized: "Download the required language packs in the main app first.")
    case ServiceIssue.rejected(let code), ServiceIssue.unavailable(let code, _): return "HTTP \(code)"
    case ServiceIssue.incomplete, ServiceIssue.truncated: return String(localized: "Incomplete response. Try again.")
    default: return error.localizedDescription
    }
}
