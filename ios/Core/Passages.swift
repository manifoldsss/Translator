import Foundation
import CoreGraphics

struct Passage: Identifiable {
    var groups: [[TextLine]]
    var lines: [TextLine] { groups.flatMap { $0 } }
    var id: Int { groups.first?.first?.id ?? -1 }
    var text: String { groups.map(Self.format).joined(separator: "\n\n") }

    static func format(_ lines: [TextLine]) -> String {
        var result = ""
        for line in lines {
            let next = line.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let first = next.first else { continue }
            if let last = result.last, !"，。！？；：、,.!?)]".contains(first),
               !"（([‘“/".contains(last), !(last.isCJK && first.isCJK),
               !(last == "-" && first.isLowercase) { result += " " }
            result += next
        }
        return result
    }
}

private extension Character {
    var isCJK: Bool {
        guard let code = unicodeScalars.first?.value else { return false }
        return (0x3000...0x9FFF).contains(code) || (0xF900...0xFAFF).contains(code) || (0xFF00...0xFFEF).contains(code)
    }
}

// Vision emits rows and fragments rather than ML Kit block IDs. Rebuild visual lines
// before inferring boundaries. Never break a wrapped line on sentence punctuation.
struct Page {
    let items: [Passage]
    let excluded: [TextLine]

    private enum Role { case body, author, control, metric }
    private static let patterns: [(Role, String)] = [
        (.control, #"^(?:(?:[\d,.]+\s*)?(?:comments?|条评论)|(?:view |more )?(?:[\d,.]+ )?(?:more )?repl(?:y|ies).{0,3}|(?:\d{1,2}[-/]\d{1,2}|\d+\s*[smhdwy])\s+(?:reply|回复).*|add (?:a )?comment.*|回复|展开全文|显示更多|(?:show|read|see) more|following|posts?|episodes\s+about\s+more like this|\d[.,]\d\s*.{0,4}\(\d+\).*|.*\d[:.]\d\d.*\bviews?)$"#),
        (.author, #"^.{0,50}@[\p{L}\p{N}_.-]+(?:…|\.{2,})?\s*[·•⋅]?\s*(?:\d{1,3}\s*[smhdwy](?: ago)?|\d{1,2} [\p{L}]{2,10}|\p{L}{3,9} \d{1,2})\s*[⋮…]?$"#),
        (.metric, #"^(?:[\p{S}oqbutli]\s*)?\d[\d.,]{0,8}[kmb万千]?(?:\s+(?:[\p{S}oqbutli]\s*)?\d[\d.,]{0,8}[kmb万千]?){0,5}$"#)
    ]
    private static let rules = patterns.map { ($0.0, try! NSRegularExpression(pattern: $0.1, options: [.caseInsensitive])) }

    private static let handle = try! NSRegularExpression(pattern: #"^(?:[\p{L}\p{M}\p{N}_.'’-]+\s+){0,4}@[\p{L}\d_.-]{2,}…?$"#)
    private static let date = try! NSRegularExpression(pattern: #"(?i)^[·•⋅ ]*(?:\d{1,3}\s*[smhdwy](?: ago)?|\d{1,2}\s+\p{L}{2,10}|\p{L}{3,9}\s+\d{1,2})$"#)
    private static let timedName = try! NSRegularExpression(pattern: #"(?i)^@?[\p{L}\d_.-]{1,40}\s+[·•]?\s*\d+[smhdwy](?: ago)?$"#)

    private static func matches(_ text: String, _ regex: NSRegularExpression) -> Bool {
        regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil
    }

    private static func role(_ text: String) -> Role {
        let range = NSRange(text.startIndex..., in: text)
        return rules.first { $0.1.firstMatch(in: text, range: range) != nil }?.0 ?? .body
    }

    private static func rows(_ input: [TextLine]) -> [TextLine] {
        var result: [TextLine] = []
        for line in input.filter({ !$0.text.isEmpty && !$0.rect.isEmpty }).sorted(by: { $0.rect.minX < $1.rect.minX }) {
            let b = line.rect
            if let i = result.lastIndex(where: { existing in
                let a = existing.rect, h = max(a.height, b.height)
                return abs(a.midY - b.midY) < h * 0.35 && min(a.height, b.height) > h * 0.55 &&
                    b.minX >= a.maxX - h * 0.1 && b.minX - a.maxX <= h * 0.64
            }) {
                result[i].text = Passage.format([result[i], line])
                result[i].rect = result[i].rect.union(b)
            } else { result.append(line) }
        }
        return result.sorted { ($0.rect.midY, $0.rect.minX) < ($1.rect.midY, $1.rect.minX) }
    }

    init(lines: [TextLine], height: CGFloat) {
        let rows = Self.rows(lines)
        var roles = rows.map { Self.role($0.text) }
        let thread = rows.indices.contains { i in
            roles[i] == .control && rows[i].text.range(of: #"(?i)comments?|条评论|\brepl(?:y|ies)\b|回复"#, options: .regularExpression) != nil
        }
        // Vision may split the display name, @handle and date into three observations.
        // Require a date to the right before treating a lone mention as a boundary.
        for i in rows.indices where roles[i] == .body {
            let line = rows[i]
            if thread && Self.matches(line.text, Self.timedName) {
                roles[i] = .author
                continue
            }
            guard line.text.contains("@"), Self.matches(line.text, Self.handle) else { continue }
            if let j = rows.indices.first(where: {
                let b = rows[$0].rect
                return b.minX >= line.rect.maxX && b.minX - line.rect.maxX < 3 * line.rect.height &&
                    abs(b.midY - line.rect.midY) < 0.48 * line.rect.height && Self.matches(rows[$0].text, Self.date)
            }) {
                roles[i] = .author
                roles[j] = .author
            }
        }
        let authors = rows.indices.filter { roles[$0] == .author }
        let social = thread || !authors.isEmpty
        for i in rows.indices {
            if roles[i] == .metric && !social { roles[i] = .body }
            guard roles[i] == .body, rows[i].text.count <= 48 else { continue }
            let a = rows[i].rect
            if authors.contains(where: {
                let b = rows[$0].rect
                return b.minX >= a.maxX && b.minX - a.maxX < a.height * 3 && abs(b.midY - a.midY) < a.height * 0.48
            }) { roles[i] = .author }
        }
        if thread {
            for i in rows.indices where roles[i] == .body {
                let a = rows[i]
                guard a.text.count <= 36, a.text.split(separator: " ").count <= 4,
                      let j = rows.indices.first(where: { j in j > i && abs(rows[j].rect.minX - a.rect.minX) <= a.rect.height }),
                      roles[j] == .body else { continue }
                let b = rows[j].rect
                let previous = rows.indices.last { $0 < i && abs(rows[$0].rect.minX - a.rect.minX) <= a.rect.height * 3 }
                let starts = previous.map { roles[$0] != .author && (roles[$0] != .body || a.rect.minY - rows[$0].rect.maxY > a.rect.height) } ?? true
                if starts && b.minY - a.rect.maxY < b.height && a.rect.height <= b.height * 1.06 &&
                    (a.text.split(separator: " ").count == 1 || a.rect.height < b.height * 0.94) {
                    roles[i] = .author
                }
            }
        }
        excluded = rows.indices.filter { roles[$0] != .body }.map { rows[$0] }
        var result: [Passage] = []
        var groups = [[TextLine]]()
        var header: CGRect?
        func flush(closed: Bool) {
            let content = groups.flatMap { $0 }
            if let first = content.first, let last = content.last {
                let bounded = header != nil && closed && last.rect.maxY - first.rect.minY < height * 0.78
                if bounded && content.count <= 18 && content.reduce(0, { $0 + $1.text.count }) <= 700 {
                    result.append(Passage(groups: groups))
                } else {
                    result += groups.map { Passage(groups: [$0]) }
                }
            }
            groups = []
            header = nil
        }

        // Separate columns and ignore counters to the right of a comment.
        var remaining = Set(rows.indices.filter { roles[$0] == .body })
        for start in rows.indices where remaining.contains(start) {
            let lane = rows[start].rect
            var length = 0
            for j in start..<rows.count {
                let b = rows[j].rect
                let h = max(lane.height, b.height)
                guard abs(lane.minX - b.minX) <= h * 1.25 else { continue }
                if roles[j] != .body { break }
                guard remaining.contains(j) else { continue }
                if let a = groups.last?.last?.rect {
                    let gap = b.minY - a.maxY
                    if gap > 3.2 * h || gap < -0.45 * h || min(a.height, b.height) < 0.64 * max(a.height, b.height) { break }
                    let bullet = rows[j].text.range(of: #"^(?:[-•▪]|\d+[.)])\s"#, options: .regularExpression) != nil
                    if gap > h * 0.86 || bullet || length + rows[j].text.count > 6000 {
                        groups.append([])
                        length = 0
                    }
                } else {
                    header = rows.indices.last(where: {
                        $0 < start && roles[$0] == .author && lane.minY - rows[$0].rect.maxY < 1.6 * h &&
                        abs(lane.minX - rows[$0].rect.minX) <= h * 1.3
                    }).map { rows[$0].rect }
                    groups.append([])
                }
                groups[groups.count - 1].append(rows[j])
                length += rows[j].text.count + 1
                remaining.remove(j)
            }
            if let a = groups.last?.last?.rect {
                let closed = rows.indices.contains { k in
                    let r = rows[k].rect
                    return roles[k] != .body && r.minY >= a.maxY - 0.1 * a.height && r.minY - a.maxY <= 3 * a.height &&
                        abs(r.minX - lane.minX) <= 3 * a.height
                }
                flush(closed: closed)
            }
        }
        items = result.sorted { ($0.groups[0][0].rect.minY, $0.groups[0][0].rect.minX) <
            ($1.groups[0][0].rect.minY, $1.groups[0][0].rect.minX) }
    }

    func selection(_ ids: Set<Int>) -> String {
        // A manually restored line may be above, below or inside a paragraph.
        // Keep boundaries between original paragraphs even when a user removes lines.
        var lines = [(line: TextLine, group: Int?)]()
        for (i, group) in items.flatMap(\.groups).enumerated() {
            for line in group where ids.contains(line.id) { lines.append((line, i)) }
        }
        for line in excluded where ids.contains(line.id) { lines.append((line, nil)) }
        lines.sort { ($0.line.rect.midY, $0.line.rect.minX) < ($1.line.rect.midY, $1.line.rect.minX) }
        var groups = [[TextLine]]()
        var current: Int?
        for (line, group) in lines {
            if let previous = groups.last?.last {
                let gap = line.rect.minY - previous.rect.maxY
                let newParagraph = group != nil && current != nil && current != group
                if newParagraph || gap > max(previous.rect.height, line.rect.height) * 0.86 {
                    groups.append([])
                    current = nil
                }
            } else { groups.append([]) }
            groups[groups.count - 1].append(line)
            if let group { current = group }
        }
        return Passage(groups: groups).text
    }

    func hit(_ p: CGPoint, tolerance: CGFloat) -> Int? {
        if excluded.contains(where: { $0.rect.contains(p) }) { return nil }
        var nearest: Int?
        var best = tolerance
        for (i, item) in items.enumerated() {
            for line in item.lines {
                let r = line.rect
                let d = hypot(max(r.minX - p.x, p.x - r.maxX, 0), max(r.minY - p.y, p.y - r.maxY, 0))
                if d <= best { best = d; nearest = i }
            }
        }
        return nearest
    }
}
