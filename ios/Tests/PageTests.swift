import XCTest
import CoreGraphics
@testable import ReaderCore

final class PageTests: XCTestCase {
    func page(_ entries: [(String, Int, Int, Int)]) -> Page {
        Page(lines: entries.enumerated().map { id, e in
            TextLine(id: id, text: e.0, rect: CGRect(x: e.1, y: e.2, width: e.3, height: 20))
        }, height: 800)
    }

    func testPostBoundaryAndSpacing() {
        let p = page([("T @test · 25 Nov", 50, 10, 160), ("Hi.", 50, 40, 110),
                      ("New tools", 50, 70, 120), ("Tell us!", 50, 130, 100),
                      ("3.6K", 50, 167, 45), ("778", 160, 167, 40),
                      ("T @test · 24 Nov", 50, 209, 140), ("Another", 50, 240, 120)])
        XCTAssertEqual(p.items.map(\.text), ["Hi. New tools\n\nTell us!", "Another"])
        XCTAssertEqual(p.hit(CGPoint(x: 70, y: 138), tolerance: 8), 0)
        XCTAssertNil(p.hit(CGPoint(x: 56, y: 170), tolerance: 90))
    }

    func testTightReplies() {
        let p = page([("View 76 more replies", 50, 0, 190), ("jeremy 7w", 50, 50, 90),
                      ("Time to check", 50, 79, 165), ("on the", 50, 104, 110),
                      ("113K", 250, 105, 50), ("kitty", 50, 129, 47), ("Reply", 50, 160, 50),
                      ("View 40 more replies", 60, 200, 180), ("Caesar", 50, 246, 70), ("Respect", 50, 276, 85)])
        XCTAssertEqual(p.items.map(\.text), ["Time to check on the kitty", "Respect"])
        XCTAssertEqual(p.hit(CGPoint(x: 60, y: 101), tolerance: 8), 0)
    }

    func testColumnsAndFragments() {
        let p = page([("Bold", 0, 1, 50), ("heading", 57, 0, 80), ("Other", 270, 0, 90),
                      ("text.", 0, 30, 80), ("lane", 270, 30, 60), ("Next", 0, 86, 80)])
        XCTAssertTrue(p.items.map(\.text).contains("Bold heading text."))
        XCTAssertTrue(p.items.map(\.text).contains("Other lane"))
        XCTAssertEqual(p.items.count, 3)
    }

    func testLongAndList() {
        let p = page([("One", 10, 20, 80), ("• Two", 10, 50, 110), ("• Three", 10, 80, 120)])
        XCTAssertEqual(p.items.count, 3)
        let q = page((0..<21).map { ("Line \($0).", 50, 30 * $0, 170) })
        XCTAssertEqual(q.items.first?.lines.count, 21)
        XCTAssertNil(q.hit(CGPoint(x: 900, y: 20), tolerance: 10))
    }
}
