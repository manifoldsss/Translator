import XCTest
import SwiftData
@testable import ReaderCore

final class LibraryTests: XCTestCase {
    @MainActor func testRefreshKeepsBookmarkAndCountsOnlyRequests() async throws {
        var calls = 0
        let store = try Library(inMemory: true) { _, _, _, _ in
            calls += 1
            if calls == 3 { throw ServiceIssue.incomplete }
            return Answer(text: "result \(calls)", input: 50, output: 10)
        }
        store.prefs.main.inputPrice = 4
        store.prefs.main.outputPrice = 6
        let query = store.prefs.make("test", NSRange(location: 0, length: 4), .dictionary)
        let initial = try await store.perform(query) { _ in }
        initial.entry.saved = true
        let hit = try await store.perform(query) { _ in }
        XCTAssertTrue(hit.cached)
        XCTAssertEqual(calls, 1)
        let fresh = try await store.perform(query, force: .api, refresh: true) { _ in }
        XCTAssertEqual(fresh.entry.answer, "result 2")
        XCTAssertTrue(fresh.entry.saved)
        do {
            _ = try await store.perform(query, force: .api, refresh: true) { _ in }
            XCTFail("An incomplete answer cannot replace the previous one")
        } catch ServiceIssue.incomplete {}
        let replay = try await store.perform(query) { _ in }
        XCTAssertEqual(replay.entry.answer, "result 2")
        let db = store.container.mainContext
        XCTAssertEqual(try db.fetchCount(FetchDescriptor<Entry>()), 1)
        let meter = try XCTUnwrap(db.fetch(FetchDescriptor<Meter>()).first)
        XCTAssertEqual(meter.cost, 0.00052, accuracy: 1e-8)
        XCTAssertEqual(meter.input, 100)
    }

    @MainActor func testHistoryRollsOverWithoutDeletingSavedWord() async throws {
        let store = try Library(inMemory: true) { q, _, _, _ in Answer(text: q.text) }
        let db = store.container.mainContext
        for i in 0...100 {
            let query = store.prefs.make("item \(i)", nil, .passage)
            let result = try await store.perform(query) { _ in }
            if i == 0 { result.entry.saved = true }
        }
        let recent = try db.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.recent }))
        let saved = try db.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.saved }))
        XCTAssertEqual(recent.count, 100)
        XCTAssertEqual(saved.map(\.text), ["item 0"])
        XCTAssertFalse(try XCTUnwrap(saved.first).recent)
        try store.clear(recent, favorites: false)
        XCTAssertEqual(try db.fetchCount(FetchDescriptor<Entry>()), 1)
        try store.clear(saved, favorites: true)
        XCTAssertEqual(try db.fetchCount(FetchDescriptor<Entry>()), 0)
    }

    @MainActor func testTemporaryFailureOnlyAndPrimaryRetry() async throws {
        var calls: [String] = []
        let store = try Library(inMemory: true) { query, route, _, _ in
            calls.append(route.model)
            if query.text == "invalid" { throw ServiceIssue.rejected(401) }
            if calls.count == 1 { throw ServiceIssue.unavailable(429, 300) }
            return Answer(text: route.model)
        }
        store.prefs.main.model = "first"
        store.prefs.backups = [Provider(model: "second")]
        store.prefs.automatic = true
        let a = store.prefs.make("content", nil, .passage)
        let b = store.prefs.make("another", nil, .passage)
        let backup = try await store.perform(a) { _ in }
        XCTAssertTrue(backup.backup)
        _ = try await store.perform(b) { _ in }
        let first = try await store.perform(a, retryPrimary: true) { _ in }
        XCTAssertFalse(first.backup)
        do {
            _ = try await store.perform(store.prefs.make("invalid", nil, .passage)) { _ in }
            XCTFail("Do not forward after a credential error")
        } catch ServiceIssue.rejected(401) {}
        XCTAssertEqual(calls, ["first", "second", "second", "first", "first"])
    }

    @MainActor func testCacheSeparatesContextsModelsAndLanguages() async throws {
        var calls = 0
        let store = try Library(inMemory: true) { _, _, _, _ in
            calls += 1
            return Answer(text: "call \(calls)")
        }
        store.prefs.target = "zh-Hans"
        store.prefs.main.model = "first"
        let initial = store.prefs.make("go go", NSRange(location: 0, length: 2), .dictionary)
        let second = store.prefs.make("go go", NSRange(location: 3, length: 2), .dictionary)
        _ = try await store.perform(initial) { _ in }
        _ = try await store.perform(second) { _ in }
        store.prefs.target = "ja"
        _ = try await store.perform(store.prefs.make(initial.text, initial.wordRange, .dictionary)) { _ in }
        store.prefs.main.model = "other"
        _ = try await store.perform(initial) { _ in }
        store.prefs.main.model = "first"
        let hit = try await store.perform(initial) { _ in }
        XCTAssertEqual(hit.entry.answer, "call 1")
        XCTAssertEqual(calls, 4)
    }

    func testScriptsAndTokenRanges() {
        XCTAssertEqual(Offline.convertScript("学习", target: "zh-Hant"), "學習")
        XCTAssertEqual(Offline.convertScript("學習", target: "zh-Hans"), "学习")
        XCTAssertNil(WordTokens.single("two words"))
        XCTAssertEqual(WordTokens.single("read"), NSRange(location: 0, length: 4))
        XCTAssertEqual(WordTokens.ranges("🌲 go go").last, NSRange(location: 6, length: 2))
    }
}
