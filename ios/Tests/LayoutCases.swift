import Foundation
import CoreGraphics
import XCTest
@testable import ReaderCore

final class LayoutCases: XCTestCase {
    func page(_ rows: [String]) -> Page {
        let boxes: [TextLine] = rows.enumerated().compactMap { id, text in
            guard !text.isEmpty else { return nil }
            let x = text.hasPrefix("    ") ? 105 : 50
            return TextLine(id: id, text: text.trimmingCharacters(in: .whitespaces),
                            rect: CGRect(x: x, y: 30 * id, width: 360, height: 20))
        }
        return Page(lines: boxes, height: 720)
    }

    func testShortCommentsAndMetadata() {
        let p = page(["907 comments", "", "Caesar", "looks like a security nightmare...",
                      "11-09 Reply", "View 54 replies", "", "obvious", "can your phone still work",
                      "", "", "2d Reply", "View 12 replies", "Axel", "Apple already had this hand gesture"])
        XCTAssertEqual(p.items.map(\.text), ["looks like a security nightmare...", "can your phone still work", "Apple already had this hand gesture"])
    }

    func testIndentedYouTube() {
        let p = page(["Comments", "More replies", "@captain · 3w ago", "Only for Hardik Pandya", "13K", "",
                      "    @reader · 3w ago", "    I am from Bangladesh.", "    This for hardik pandya", "    176", "    4 replies"])
        XCTAssertEqual(p.items.map(\.text), ["Only for Hardik Pandya", "I am from Bangladesh. This for hardik pandya"])
    }

    func testContinuousLongArticle() {
        let p = page(["A full sentence.", "Still the same paragraph.", "", "Next one.", "Even if it ends short", "now."])
        XCTAssertEqual(p.items.map(\.text), ["A full sentence. Still the same paragraph.", "Next one. Even if it ends short now."])
    }

    func testNoInventedSpaces() {
        XCTAssertEqual(page(["阅读这段", "文字。", "Use well-", "known words."]).items.first?.text,
                       "阅读这段文字。 Use well-known words.")
    }

    func testNoMetricLossInArticle() {
        XCTAssertEqual(page(["Version", "2026", "was released."]).items.first?.text, "Version 2026 was released.")
    }

    func testLongPostDoesNotAbsorbNextItem() {
        let p = page(["Name @name · 1h", "Start here", "", "Next paragraph"] + Array(repeating: "More text", count: 19) + ["23K", "Name @name · 1h", "New post"])
        XCTAssertEqual(p.items.count, 3)
        XCTAssertEqual(p.items.last?.text, "New post")
    }
}
