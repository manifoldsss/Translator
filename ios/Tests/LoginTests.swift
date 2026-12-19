import XCTest
@testable import ReaderCore

final class LoginTests: XCTestCase {
    private let request = "GET /auth/callback?state=sample&code=a%2Bb HTTP/1.1\r\nHost: 127.0.0.1:19001\r\n\r\n"

    func testSplitCallback() throws {
        var reply = LoginReply()
        let bytes = Data(request.utf8)
        XCTAssertNil(try reply.receive(bytes.prefix(21), port: 19001, state: "sample"))
        let fields = try reply.receive(bytes.dropFirst(21), port: 19001, state: "sample")
        XCTAssertEqual(fields?["code"], "a+b")
    }

    func testRejectsMismatchedCallback() {
        for invalid in ["state=other", "state=sample&state=sample"] {
            var reply = LoginReply()
            let text = request.replacingOccurrences(of: "state=sample", with: invalid)
            XCTAssertThrowsError(try reply.receive(Data(text.utf8), port: 19001, state: "sample"))
        }
        var reply = LoginReply()
        XCTAssertThrowsError(try reply.receive(Data(request.utf8), port: 19002, state: "sample"))
    }

    func testModelLabelsAndVisibility() throws {
        let models = try PlanModel.catalog(["models": [
            ["slug": "z", "display_name": "Quick", "visibility": "list"],
            ["slug": "hidden", "visibility": "hide"],
            ["slug": "a", "visibility": "list"],
            ["slug": "z", "visibility": "list"]
        ]])
        XCTAssertEqual(models.map(\.id), ["z", "a"])
        XCTAssertEqual(models.map(\.title), ["Quick", "a"])
        XCTAssertThrowsError(try PlanModel.catalog(["models": []]))
    }
}
