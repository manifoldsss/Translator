import SwiftUI
import SwiftData

struct Archive: View {
    let favorites: Bool
    @Binding var input: ReaderInput?
    @EnvironmentObject private var store: Library
    @Query private var entries: [Entry]
    @State private var search = ""
    @State private var confirm = false
    @State private var failure: String?

    init(favorites: Bool, input: Binding<ReaderInput?>) {
        self.favorites = favorites
        _input = input
        let saved = #Predicate<Entry> { $0.saved }
        let recent = #Predicate<Entry> { $0.recent }
        _entries = Query(filter: favorites ? saved : recent, sort: \Entry.date, order: .reverse)
    }

    var body: some View {
        NavigationStack {
            let matches = entries.filter { search.isEmpty || $0.text.localizedCaseInsensitiveContains(search) || $0.answer.localizedCaseInsensitiveContains(search) }
            List {
                if let failure { Text(failure).foregroundStyle(.red) }
                ForEach(matches) { entry in
                    Button {
                        if let key = try? JSONDecoder().decode(CacheKey.self, from: entry.key) {
                            input = ReaderInput(saved: key.query, existing: entry)
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(entry.label).font(.headline).lineLimit(2)
                            Text(entry.answer).lineLimit(3).foregroundStyle(.secondary)
                            HStack {
                                Text(entry.engine)
                                Spacer()
                                Text(entry.date, style: .date)
                            }.font(.caption).foregroundStyle(.tertiary)
                        }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                    }.buttonStyle(.plain)
                    .swipeActions {
                        Button("Delete", role: .destructive) { remove([entry]) }
                    }
                }
            }
            .overlay {
                if matches.isEmpty { ContentUnavailableView("No entries", systemImage: favorites ? "bookmark" : "clock") }
            }
            .navigationTitle(favorites ? "Vocabulary" : "History")
            .searchable(text: $search)
            .toolbar {
                if !favorites {
                    NavigationLink { Usage() } label: { Label("Usage", systemImage: "chart.bar") }
                }
                Button("Clear", systemImage: "trash") { confirm = true }.disabled(entries.isEmpty)
            }
            .confirmationDialog("Remove all entries from this list?", isPresented: $confirm, titleVisibility: .visible) {
                Button("Clear", role: .destructive) { remove(entries) }
            }
        }
    }

    private func remove(_ items: [Entry]) {
        do { try store.clear(items, favorites: favorites) }
        catch { failure = error.localizedDescription }
    }
}

struct Usage: View {
    @Query(sort: \Meter.name) private var meters: [Meter]
    var body: some View {
        List {
            Section("Estimated cost · API only") {
                Text(meters.reduce(0) { $0 + $1.cost }, format: .currency(code: "USD").precision(.fractionLength(6))).font(.title.monospacedDigit())
            }
            ForEach(meters) { m in
                Section(m.name) {
                    LabeledContent("Input tokens", value: m.input.formatted())
                    LabeledContent("Output tokens", value: m.output.formatted())
                    if m.name.hasPrefix("API") {
                        Text(m.cost, format: .currency(code: "USD").precision(.fractionLength(6)))
                    }
                }
            }
            Text("Based on reported token counts and saved prices at query time. Cached results are free.").foregroundStyle(.secondary)
        }.navigationTitle("Usage")
    }
}
