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
        XCTAssertEqual(Provider(base: "https://example.org/v1/chat/completions").endpoint?.path, "/v1/chat/completions")
    }

    func testSubscriptionLimitsDuringStream() throws {
        var stream = Streaming()
        try stream.accept(#"data: {"type":"response.output_text.delta","delta":"partial"}"#, plan: true)
        let limit = #"data: {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}}"#
        XCTAssertThrowsError(try stream.accept(limit, plan: true)) { error in
            XCTAssertEqual(error as? ServiceIssue, .unavailable(429, nil))
        }
        XCTAssertThrowsError(try stream.final())
        let denied = #"data: {"choices":[{"delta":{"content":"part"},"finish_reason":"content_filter"}]}"#
        XCTAssertThrowsError(try stream.accept(denied, plan: false))
    }

    func testParameterRetriesAreBounded() throws {
        let url = try XCTUnwrap(Provider().endpoint)
        var options = ChatOptions(endpoint: url, budget: 512)
        XCTAssertEqual(options.fields["max_completion_tokens"] as? Int, 512)
        XCTAssertNil(options.fields["temperature"])
        XCTAssertTrue(options.adapt(to: "unsupported max_completion_tokens"))
        XCTAssertFalse(options.adapt(to: "unsupported max_tokens"))
        XCTAssertEqual(options.fields["max_tokens"] as? Int, 512)
        XCTAssertTrue(options.adapt(to: "unknown stream_options"))
        XCTAssertFalse(options.adapt(to: "unknown stream_options"))
        XCTAssertTrue(options.fields["stream"] as? Bool == true)
        XCTAssertTrue(options.adapt(to: "no stream"))
        XCTAssertNil(options.fields["stream"])
        XCTAssertFalse(options.adapt(to: "no stream"))
        XCTAssertFalse(options.adapt(to: "invalid model"))
    }
}
