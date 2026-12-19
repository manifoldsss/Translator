import Foundation
#if canImport(MLKitTranslate)
@preconcurrency import MLKitTranslate
import MLKitCommon
#endif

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
        if source == target { return text }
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
        return paragraphs.joined(separator: "\n")
        #else
        throw ServiceIssue.mainAppRequired
        #endif
    }
}
