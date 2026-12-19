import Foundation

enum Engine: String, Codable, CaseIterable {
    case api = "API", plan = "ChatGPT", google = "Google", apple = "Apple"
    var offline: Bool { self == .apple || self == .google }
    static var available: [Engine] {
        #if APP_EXTENSION || targetEnvironment(simulator)
        return [.api, .plan, .apple]
        #else
        return allCases
        #endif
    }
}

struct Provider: Codable, Equatable, Identifiable {
    var id = UUID()
    var base = "https://api.openai.com/v1"
    var model = ""
    var inputPrice = 2.0
    var outputPrice = 8.0
    var endpoint: URL? {
        guard let url = URL(string: base), url.scheme == "https", url.host?.isEmpty == false, url.user == nil,
              url.password == nil, url.query == nil, url.fragment == nil else { return nil }
        return url.path.hasSuffix("/chat/completions") ? url : url.appendingPathComponent("chat/completions")
    }
}

struct Route: Hashable, Codable {
    var engine: Engine
    var model: String
    var base = ""
}

struct Preferences: Codable, Equatable {
    var engine = Engine.api
    var source = "en", target = "system"
    var style = "natural", note = ""
    var main = Provider()
    var backups: [Provider] = []
    var planModel = ""
    var automatic = false
    var returnToPrimary = true
    var offlineBackup = false
    var interface = "system", theme = "system", card = "system"
    var targetCode: String {
        if target != "system" { return target }
        return Locale.preferredLanguages.compactMap { language in
            let code = String(language.prefix(2))
            if code == "zh" { return language.contains("Hant") ? "zh-Hant" : "zh-Hans" }
            return Self.languages.contains(code) ? code : nil
        }.first ?? "zh-Hans"
    }
    static let languages = "en zh-Hans zh-Hant ja ko fr de es it pt ru ar hi th vi id nl pl tr uk sv fi da el he hu ms ro cs ca bg hr sk ta te bn fa ur sw tl gu kn lv lt mr no mt sq be eo et ga gl is ka mk sl af cy".components(separatedBy: " ")
}

struct Answer {
    var text = ""
    var input = 0, output = 0
}

enum ServiceIssue: Error, Equatable {
    case unsupportedPair, noModels, revocationUnconfirmed
    case unavailable(Int, TimeInterval?), rejected(Int), invalid, truncated, setup, missingPack, login, incomplete, mainAppRequired
}

struct Streaming {
    var answer = Answer()
    var complete = false
    var truncated = false

    mutating func accept(_ line: String, plan: Bool) throws {
        guard line.hasPrefix("data:") else { return }
        let payload = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        if payload.isEmpty { return }
        if payload == "[DONE]" {
            if !plan { complete = true }
            return
        }
        try parse(Data(payload.utf8), plan: plan)
    }

    mutating func parse(_ data: Data, plan: Bool, whole: Bool = false) throws {
        guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw ServiceIssue.invalid }
        let response = object["response"] as? [String: Any] ?? object
        if let usage = response["usage"] as? [String: Any] {
            answer.input = usage[plan ? "input_tokens" : "prompt_tokens"] as? Int ?? 0
            answer.output = usage[plan ? "output_tokens" : "completion_tokens"] as? Int ?? 0
        }
        if let detail = response["error"] as? [String: Any] {
            if plan {
                switch detail["code"] as? String {
                case "subscription_sharing_usage_limit_exceeded": throw ServiceIssue.unavailable(429, nil)
                case "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable":
                    throw ServiceIssue.unavailable(503, nil)
                case "subscription_sharing_user_not_eligible": throw ServiceIssue.rejected(403)
                default: break
                }
            }
            throw ServiceIssue.invalid
        }
        if plan {
            switch object["type"] as? String {
            case "response.output_text.delta": answer.text += object["delta"] as? String ?? ""
            case "response.completed": complete = true
            case "response.incomplete": throw ServiceIssue.incomplete
            case "response.failed", "error": throw ServiceIssue.invalid
            default: break
            }
        } else if let choice = (object["choices"] as? [[String: Any]])?.first {
            let delta = choice[whole ? "message" : "delta"] as? [String: Any]
            answer.text += delta?["content"] as? String ?? ""
            if let reason = choice["finish_reason"] as? String, !reason.isEmpty {
                guard reason == "stop" || reason == "length" else { throw ServiceIssue.incomplete }
                truncated = reason == "length"
                complete = true
            }
            if whole { complete = true }
        }
    }

    func final() throws -> Answer {
        if truncated { throw ServiceIssue.truncated }
        guard complete else { throw ServiceIssue.incomplete }
        var result = answer
        result.text = result.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if result.text.isEmpty { throw ServiceIssue.invalid }
        return result
    }
}
