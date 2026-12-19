import SwiftUI
import SwiftData
import NaturalLanguage
import Translation

@Model final class Entry {
    var date: Date
    var key: Data
    var text: String
    var label: String
    var engine: String
    var answer: String
    var saved: Bool
    var recent: Bool

    init(_ reading: Reading, route: Route, key: Data, output: String) {
        date = Date()
        self.key = key
        text = reading.text
        label = reading.word ?? reading.text
        engine = route.engine.rawValue + (route.model.isEmpty ? "" : " · " + route.model)
        answer = output
        saved = false
        recent = true
    }
}

@Model final class Meter {
    var name: String
    var input: Int
    var output: Int
    var cost: Double
    init(name: String) {
        self.name = name
        input = 0
        output = 0
        cost = 0
    }
}

struct CacheKey: Codable {
    let query: Reading
    let route: Route

    func bytes() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try encoder.encode(self)
    }
}

struct ResultCard {
    let entry: Entry
    let engine: Engine
    let backup: Bool
    let cached: Bool
}

extension Preferences {
    var locale: Locale { interface == "system" ? .autoupdatingCurrent : Locale(identifier: interface) }
    var scheme: ColorScheme? { Self.scheme(theme) }
    static func scheme(_ value: String) -> ColorScheme? {
        switch value {
        case "light": return .light
        case "dark": return .dark
        default: return nil
        }
    }
    func resolve(_ text: String) -> String {
        if source != "auto" { return source }
        return NLLanguageRecognizer.dominantLanguage(for: text)?.rawValue ?? "en"
    }
    func make(_ text: String, _ range: NSRange?, _ mode: ReadingMode) -> Reading {
        Reading(text: text, wordRange: range, mode: mode, source: resolve(text), target: targetCode,
                style: mode == .passage ? style : "", preference: mode == .passage ? note : "")
    }
}

@MainActor final class Library: ObservableObject {
    static func load() -> Preferences {
        guard let data = Vault.defaults.data(forKey: "reader"),
              let stored = try? JSONDecoder().decode(Preferences.self, from: data) else { return Preferences() }
        return stored
    }
    @Published var prefs = Library.load() {
        didSet { if let data = try? JSONEncoder().encode(prefs) { Vault.defaults.set(data, forKey: "reader") } }
    }
    let container: ModelContainer
    private var db: ModelContext { container.mainContext }
    private var resumeAt: [Route: Date] = [:]

    init() throws {
        let config = ModelConfiguration(groupContainer: .identifier(Vault.group), cloudKitDatabase: .none)
        container = try ModelContainer(for: Entry.self, Meter.self, configurations: config)
    }

    func clear(_ entries: [Entry], favorites: Bool) throws {
        for entry in entries {
            if favorites { entry.saved = false } else { entry.recent = false }
            if !entry.saved && !entry.recent { db.delete(entry) }
        }
        try db.save()
    }

    func perform(_ query: Reading, force: Engine? = nil, retryPrimary: Bool = false,
                 preview: @escaping LLM.Preview) async throws -> ResultCard {
        let settings = prefs
        let primary = force ?? settings.engine
        var routes: [(Engine, Provider)] = [(primary, settings.main)]
        if force == nil && settings.automatic && !primary.offline {
            routes += settings.backups.map { (.api, $0) }
            if settings.offlineBackup && Engine.available.contains(.google) { routes.append((.google, settings.main)) }
        }
        var failure: Error = ServiceIssue.setup
        for (index, option) in routes.enumerated() {
            try Task.checkCancellation()
            let (engine, provider) = option
            let route = Route(engine: engine, model: engine.offline ? "" : engine == .plan ? settings.planModel : provider.model,
                              base: engine == .api ? provider.base : "")
            let key = try CacheKey(query: query, route: route).bytes()
            var request = FetchDescriptor<Entry>(predicate: #Predicate { $0.key == key })
            request.fetchLimit = 1
            if let entry = try db.fetch(request).first {
                entry.date = Date()
                entry.recent = true
                try trim()
                return ResultCard(entry: entry, engine: engine, backup: index > 0, cached: true)
            }
            if index == 0 && routes.count > 1 && !retryPrimary && (resumeAt[route] ?? .distantPast) > Date() { continue }
            do {
                let answer: Answer
                if engine.offline {
                    let input = query.word ?? query.text
                    if engine == .apple {
                        let source = Locale.Language(identifier: query.source)
                        let target = Locale.Language(identifier: query.target)
                        guard await LanguageAvailability().status(from: source, to: target) == .installed else {
                            throw ServiceIssue.missingPack
                        }
                        let session = TranslationSession(installedSource: source, target: target)
                        answer = Answer(text: try await session.translate(input).targetText)
                    } else {
                        answer = Answer(text: try await Offline.translate(input, from: query.source, to: query.target))
                    }
                } else {
                    let key: String
                    if engine == .plan { key = try await Plan.shared.access() }
                    else { key = String(decoding: Vault.read(provider.id.uuidString) ?? Data(), as: UTF8.self) }
                    answer = try await LLM.run(query, route: route, key: key, preview: preview)
                }
                try Task.checkCancellation()
                resumeAt[route] = nil
                let entry = Entry(query, route: route, key: key, output: answer.text)
                db.insert(entry)
                if !engine.offline { try meter(answer, route, provider) }
                try trim()
                return ResultCard(entry: entry, engine: engine, backup: index > 0, cached: false)
            } catch {
                try Task.checkCancellation()
                let delay: TimeInterval
                switch error {
                case ServiceIssue.unavailable(let code, let seconds): delay = seconds ?? (code == 429 ? 900 : 60)
                case let e as URLError where [.notConnectedToInternet, .timedOut, .cannotConnectToHost, .cannotFindHost].contains(e.code): delay = 60
                default: throw error
                }
                guard index + 1 < routes.count else { throw error }
                if index == 0 {
                    resumeAt[route] = settings.returnToPrimary ? Date().addingTimeInterval(delay) : .distantFuture
                }
                failure = error
                preview("")
            }
        }
        throw failure
    }

    private func meter(_ answer: Answer, _ route: Route, _ provider: Provider) throws {
        let name = route.engine.rawValue + " · " + route.model + (route.base.isEmpty ? "" : " · " + route.base)
        let meters = try db.fetch(FetchDescriptor<Meter>(predicate: #Predicate { $0.name == name }))
        let meter = meters.first ?? Meter(name: name)
        if meters.isEmpty { db.insert(meter) }
        meter.input += answer.input
        meter.output += answer.output
        if route.engine == .api {
            meter.cost += (Double(answer.input) * provider.inputPrice + Double(answer.output) * provider.outputPrice) / 1_000_000
        }
    }

    func suggest(_ request: Correction, for query: Reading) async throws -> Set<Int> {
        let engine = prefs.engine, provider = prefs.main
        guard !engine.offline else { throw ServiceIssue.setup }
        let route = Route(engine: engine, model: engine == .plan ? prefs.planModel : provider.model,
                          base: engine == .api ? provider.base : "")
        let token: String
        if engine == .plan { token = try await Plan.shared.access() }
        else { token = String(decoding: Vault.read(provider.id.uuidString) ?? Data(), as: UTF8.self) }
        let answer = try await LLM.run(query, route: route, key: token, correction: request) { _ in }
        try meter(answer, route, provider)
        try db.save()
        return try request.validate(answer.text)
    }

    private func trim() throws {
        var request = FetchDescriptor<Entry>(predicate: #Predicate { $0.recent },
                                             sortBy: [SortDescriptor(\.date, order: .reverse)])
        request.fetchOffset = 100
        try clear(db.fetch(request), favorites: false)
    }
}
