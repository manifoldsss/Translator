import XCTest
@testable import ReaderCore

final class StreamingTests: XCTestCase {
    func testDeltasAndUsage() throws {
        var stream = Streaming()
        try stream.accept(#"data: {"choices":[{"delta":{"content":"Hello"}}]}"#, plan: false)
        XCTAssertThrowsError(try stream.final())
        try stream.accept(#"data: {"choices":[{"delta":{"content":"!"},"finish_reason":"stop"}]}"#, plan: false)
        try stream.accept(#"data: {"choices":[],"usage":{"prompt_tokens":8,"completion_tokens":2}}"#, plan: false)
        XCTAssertEqual(try stream.final().text, "Hello!")
        XCTAssertEqual(stream.answer.input, 8)
    }

    func testResponsesAndCutoff() throws {
        var stream = Streaming()
        try stream.accept(#"data: {"type":"response.output_text.delta","delta":"hi"}"#, plan: true)
        try stream.accept("data: [DONE]", plan: true)
        XCTAssertThrowsError(try stream.final())
        try stream.accept(#"data: {"type":"response.completed","response":{"usage":{"input_tokens":3}}}"#, plan: true)
        XCTAssertEqual(try stream.final().input, 3)
        var bad = Streaming()
        try bad.parse(Data(#"{"choices":[{"message":{"content":"half"},"finish_reason":"length"}]}"#.utf8), plan: false, whole: true)
        XCTAssertThrowsError(try bad.final()) { XCTAssertEqual($0 as? ServiceIssue, .truncated) }
    }

    func testEndpoints() {
        XCTAssertNil(Provider(base: "http://example.com").endpoint)
        XCTAssertNil(Provider(base: "https://secret@example.com").endpoint)
        XCTAssertEqual(Provider().endpoint?.path, "/v1/chat/completions")
    }
}
