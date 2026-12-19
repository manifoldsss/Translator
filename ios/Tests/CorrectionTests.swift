import XCTest
import CoreGraphics
@testable import ReaderCore

final class CorrectionTests: XCTestCase {
    func testGuardrails() throws {
        let content = ["@abc · 3h", "We can read", "all of it", "Reply", "@def · 2h", "private"]
        let lines = content.enumerated().map { i, s in TextLine(id: i, text: s, rect: CGRect(x: 22, y: i * 30, width: 180, height: 21)) }
        let page = Page(lines: lines, height: 580)
        let request = try XCTUnwrap(Correction(page: page, anchor: 1))
        XCTAssertEqual(request.lines.map(\.id), [1, 2])
        XCTAssertThrowsError(try request.validate(#"{"line_ids":[2]}"#))
        XCTAssertThrowsError(try request.validate(#"{"line_ids":[1,5]}"#))
        XCTAssertEqual(try request.validate(#"{"line_ids":[1,2]}"#), Set([1,2]))
    }
}
