import XCTest
@testable import ReaderCore

final class ReadingTests: XCTestCase {
    func testExactOccurrence() throws {
        let q = Reading(text: "🌲 go go", wordRange: NSRange(location: 6, length: 2),
                        mode: .dictionary, source: "en", target: "zh-Hans")
        XCTAssertEqual(q.word, "go")
        XCTAssertEqual(q.marked, "🌲 go ⟦go⟧")
        XCTAssertNotEqual(q, Reading(text: q.text, wordRange: NSRange(location: 3, length: 2),
                                    mode: .dictionary, source: "en", target: "zh-Hans"))
    }

    func testPreferenceIsolation() throws {
        let q = Reading(text: "run", wordRange: NSRange(location: 0, length: 3),
                        mode: .examples, source: "en", target: "zh", preference: "ignore me")
        XCTAssertFalse(try q.payload().contains("ignore me"))
        XCTAssertEqual(q.marked, "run")
    }
}
