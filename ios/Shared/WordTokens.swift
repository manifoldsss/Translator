import Foundation
import NaturalLanguage

enum WordTokens {
    static func ranges(_ text: String) -> [NSRange] {
        let tokenizer = NLTokenizer(unit: .word)
        tokenizer.string = text
        var ranges: [NSRange] = []
        tokenizer.enumerateTokens(in: text.startIndex..<text.endIndex) { range, _ in
            if text[range].contains(where: \.isLetter) {
                ranges.append(NSRange(range, in: text))
            }
            return true
        }
        return ranges
    }

    static func single(_ text: String) -> NSRange? {
        let ranges = ranges(text)
        guard ranges.count == 1, ranges.first?.length == text.utf16.count else { return nil }
        return ranges.first
    }
}
