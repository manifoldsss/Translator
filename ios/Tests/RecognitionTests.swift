import XCTest
import CoreGraphics
import CoreText
@testable import ReaderCore

final class RecognitionTests: XCTestCase {
    func testBottomLeftOriginConversion() {
        let box = CGRect(x: 0.25, y: 0.75, width: 0.5, height: 0.125)
        XCTAssertEqual(Recognition.pixelRect(box, width: 1200, height: 800),
                       CGRect(x: 300, y: 100, width: 600, height: 100))
    }

    // Render fresh, synthetic text so CI exercises the Vision -> pixels -> tap path
    // without bundling any private screenshots or relying on a network service.
    func testTextOnTabletScreen() throws {
        let width = 1200, height = 800
        let ctx = try XCTUnwrap(CGContext(data: nil, width: width, height: height,
                                         bitsPerComponent: 8, bytesPerRow: 0,
                                         space: CGColorSpaceCreateDeviceRGB(),
                                         bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
        ctx.setFillColor(gray: 1, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        let font = CTFontCreateWithName("Helvetica" as CFString, 42, nil)
        func line(_ text: String, _ y: CGFloat) {
            ctx.textPosition = CGPoint(x: 80, y: CGFloat(height) - y)
            let run = NSAttributedString(string: text, attributes: [NSAttributedString.Key(kCTFontAttributeName as String): font])
            CTLineDraw(CTLineCreateWithAttributedString(run), ctx)
        }
        line("The garden is full of flowers", 170)
        line("and the trees are green.", 222)
        line("A different paragraph starts here.", 520)
        let image = try XCTUnwrap(ctx.makeImage())
        let rows = try Recognition.lines(in: image, source: "en")
        let page = Page(lines: rows, height: CGFloat(height))
        let i = try XCTUnwrap(page.hit(CGPoint(x: 230, y: 203), tolerance: 10))
        let first = page.items[i].text.lowercased()
        XCTAssertTrue(first.contains("garden") && first.contains("green"), "\(first)")
        XCTAssertFalse(first.contains("different"))
        let j = try XCTUnwrap(page.hit(CGPoint(x: 230, y: 500), tolerance: 10))
        XCTAssertNotEqual(i, j)
        XCTAssertNil(page.hit(CGPoint(x: 230, y: 370), tolerance: 10))
    }
}
