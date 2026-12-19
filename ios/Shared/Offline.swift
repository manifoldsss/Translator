import Foundation
import Translation
#if canImport(MLKitTranslate)
@preconcurrency import MLKitTranslate
import MLKitCommon
#endif

enum TranslationService {
    static func token(_ engine: Engine, _ provider: Provider) async throws -> String {
        if engine == .plan { return try await Plan.shared.access() }
        return String(decoding: Vault.read(provider.id.uuidString) ?? Data(), as: UTF8.self)
    }

    static func translate(_ query: Reading, _ route: Route, _ provider: Provider,
                          _ preview: @escaping LLM.Preview) async throws -> Answer {
        if !route.engine.offline {
            let key = try await token(route.engine, provider)
            return try await LLM.run(query, route: route, key: key, preview: preview)
        }
        let input = query.word ?? query.text
        if query.source == query.target { return Answer(text: input) }
        if route.engine == .google {
            return Answer(text: try await Offline.translate(input, from: query.source, to: query.target))
        }
        let source = Locale.Language(identifier: query.source)
        let target = Locale.Language(identifier: query.target)
        switch await LanguageAvailability().status(from: source, to: target) {
        case .installed: break
        case .supported: throw ServiceIssue.missingPack
        default: throw ServiceIssue.unsupportedPair
        }
        let session = TranslationSession(installedSource: source, target: target)
        let answer = try await session.translate(input)
        return Answer(text: answer.targetText)
    }
}

enum Offline {
    #if canImport(MLKitTranslate)
    static func language(_ code: String) throws -> TranslateLanguage {
        guard Preferences.languages.contains(code) else { throw ServiceIssue.missingPack }
        return TranslateLanguage(rawValue: String(code.prefix(2)))
    }

    static func installed(_ code: String) -> Bool {
        guard let lang = try? language(code) else { return false }
        return lang == .english || ModelManager.modelManager().downloadedTranslateModels.contains { $0.language == lang }
    }
    #endif

    static func translate(_ text: String, from: String, to: String) async throws -> String {
        #if canImport(MLKitTranslate)
        let source = try language(from), target = try language(to)
        if source == target { return convertScript(text, target: to) }
        guard installed(from), installed(to) else { throw ServiceIssue.missingPack }
        let translator = Translator.translator(options: TranslatorOptions(sourceLanguage: source, targetLanguage: target))
        var paragraphs: [String] = []
        for line in text.components(separatedBy: "\n") {
            try Task.checkCancellation()
            if line.isEmpty { paragraphs.append(""); continue }
            let part: String = try await withCheckedThrowingContinuation { continuation in
                translator.translate(line) { [translator] result, error in
                    _ = translator
                    if let result { continuation.resume(returning: result) }
                    else { continuation.resume(throwing: error ?? ServiceIssue.missingPack) }
                }
            }
            paragraphs.append(part)
        }
        let result = paragraphs.joined(separator: "\n")
        return to == "zh-Hant" ? convertScript(result, target: to) : result
        #else
        throw ServiceIssue.mainAppRequired
        #endif
    }

    // ML Kit exposes one Chinese model for both writing systems.
    static func convertScript(_ text: String, target: String) -> String {
        guard target == "zh-Hans" || target == "zh-Hant" else { return text }
        return text.applyingTransform(StringTransform("Hans-Hant"), reverse: target == "zh-Hans") ?? text
    }
}
