import XCTest
import SwiftUI
import SwiftData
@testable import WordLens

final class ReaderTests: XCTestCase {
    func testBothInterfacesShipWithMatchingStrings() throws {
        let resources = try XCTUnwrap(Bundle.main.resourceURL)
        func labels(_ language: String) throws -> [String: String] {
            let url = resources.appendingPathComponent(language + ".lproj/Localizable.strings")
            let data = try Data(contentsOf: url)
            let values = try PropertyListSerialization.propertyList(from: data, format: nil)
            return try XCTUnwrap(values as? [String: String])
        }
        let english = try labels("en")
        let chinese = try labels("zh-Hans")
        XCTAssertEqual(Set(english.keys), Set(chinese.keys))
        XCTAssertEqual(chinese["Translation"], "译文")
        XCTAssertEqual(chinese["Adjust selection"], "调整选区")
        XCTAssertFalse(chinese.values.contains(""))
    }

    @MainActor func testReaderMakesOneRequestAcrossWindowSizes() async throws {
        var calls = 0
        let store = try Library(inMemory: true) { query, _, _, preview in
            calls += 1
            preview("A short")
            return Answer(text: "A short translation")
        }
        let input = ReaderInput(text: "A walk above the clouds.")
        let reader = ReaderView(input: input).environmentObject(store).modelContainer(store.container)
        let controller = UIHostingController(rootView: reader)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }
        for width in [1024, 390, 834] {
            controller.view.frame = CGRect(x: 0, y: 0, width: width, height: 700)
            controller.view.layoutIfNeeded()
            for _ in 0..<50 {
                if try store.container.mainContext.fetchCount(FetchDescriptor<Entry>()) > 0 { break }
                try await Task.sleep(for: .milliseconds(40))
            }
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertEqual(calls, 1)
        let entry = try XCTUnwrap(store.container.mainContext.fetch(FetchDescriptor<Entry>()).first)
        XCTAssertEqual(entry.answer, "A short translation")
    }

    @MainActor func testCanvasFitsPansAndResizes() throws {
        let view = ImageCanvas.CanvasScrollView(frame: CGRect(x: 0, y: 0, width: 500, height: 700))
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 500, height: 1000))
        let image = try XCTUnwrap(renderer.image { $0.fill(CGRect(x: 0, y: 0, width: 500, height: 1000)) }.cgImage)
        view.configure(image: image, zoomCommand: 0)
        view.layoutIfNeeded()
        XCTAssertEqual(view.contentSize.height, 700, accuracy: 1)
        let picture = try XCTUnwrap(view.viewForZooming(in: view))
        XCTAssertEqual(picture.center.x, 250, accuracy: 1)
        view.zoomScale = view.minimumZoomScale * 2
        view.contentOffset = CGPoint(x: 70, y: 200)
        view.layoutIfNeeded()
        let focus = view.convert(CGPoint(x: view.bounds.midX, y: view.bounds.midY), to: picture)
        view.frame.size = CGSize(width: 380, height: 700)
        view.layoutIfNeeded()
        let adjusted = view.convert(CGPoint(x: view.bounds.midX, y: view.bounds.midY), to: picture)
        XCTAssertEqual(focus.x, adjusted.x, accuracy: 3)
        XCTAssertEqual(focus.y, adjusted.y, accuracy: 3)
        XCTAssertEqual(view.zoomScale, view.minimumZoomScale * 2, accuracy: 0.01)
    }
}
