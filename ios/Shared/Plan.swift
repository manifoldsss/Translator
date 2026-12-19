import Foundation
import Security

enum Vault {
    static let group = "group.app.wordlens.reader"
    static var defaults: UserDefaults { UserDefaults(suiteName: group) ?? .standard }

    private static func query(_ id: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "app.wordlens.reader",
         kSecAttrAccessGroup as String: group, kSecAttrAccount as String: id]
    }

    static func read(_ id: String) -> Data? {
        var attrs = query(id)
        attrs[kSecReturnData as String] = true
        var item: CFTypeRef?
        guard SecItemCopyMatching(attrs as CFDictionary, &item) == errSecSuccess else { return nil }
        return item as? Data
    }

    static func write(_ id: String, _ value: Data?) throws {
        var attrs = query(id)
        if let value {
            let change = [kSecValueData as String: value]
            let status = SecItemUpdate(attrs as CFDictionary, change as CFDictionary)
            if status == errSecSuccess { return }
            guard status == errSecItemNotFound else { throw ServiceIssue.setup }
            attrs[kSecValueData as String] = value
            attrs[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            guard SecItemAdd(attrs as CFDictionary, nil) == errSecSuccess else { throw ServiceIssue.setup }
        } else {
            let status = SecItemDelete(attrs as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else { throw ServiceIssue.setup }
        }
    }
}

struct Profile: Codable {
    var client, subject, token, refresh: String
    var expires: Date

    init(client: String, subject: String, response: [String: Any], old: Profile? = nil) throws {
        let scopes = (response["scope"] as? String)?.split(separator: " ")
        guard let token = response["access_token"] as? String, !token.isEmpty,
              let refresh = response["refresh_token"] as? String ?? old?.refresh, !refresh.isEmpty,
              let ttl = response["expires_in"] as? Double, ttl > 0,
              (response["token_type"] as? String ?? "Bearer").lowercased() == "bearer",
              (scopes == nil && old != nil) || (scopes?.contains("chatgpt.tokens.use.direct") == true &&
                scopes?.contains("resource.invoke") == true) else { throw ServiceIssue.login }
        self.client = client
        self.subject = subject
        self.token = token
        self.refresh = refresh
        self.expires = Date().addingTimeInterval(ttl)
    }
}

struct PlanModel: Identifiable {
    let id: String
    let title: String

    static func catalog(_ raw: [String: Any]) throws -> [Self] {
        let rows = raw["models"] as? [[String: Any]] ?? []
        var seen = Set<String>()
        let choices = rows.compactMap { row -> PlanModel? in
            guard row["visibility"] as? String == "list", let slug = row["slug"] as? String,
                  !slug.isEmpty, seen.insert(slug).inserted else { return nil }
            let label = row["display_name"] as? String ?? ""
            return PlanModel(id: slug, title: label.isEmpty ? slug : label)
        }
        guard !choices.isEmpty else { throw ServiceIssue.noModels }
        return choices
    }
}

actor Plan {
    static let shared = Plan()
    static let api = "https://api.openai.com/v1"
    static let auth = "https://auth.openai.com"
    private var pending: Task<String, Error>?

    static var profile: Profile? {
        guard let data = Vault.read("plan") else { return nil }
        return try? JSONDecoder().decode(Profile.self, from: data)
    }

    static func fetch(_ url: String, form: [String: String]? = nil, key: String? = nil) async throws -> [String: Any] {
        var request = URLRequest(url: URL(string: url)!, timeoutInterval: 25)
        if let key { request.setValue("Bearer " + key, forHTTPHeaderField: "Authorization") }
        if let form {
            request.httpMethod = "POST"
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            let encoded = form.map { name, value in
                name + "=" + (value.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")
            }.joined(separator: "&")
            request.httpBody = Data(encoded.utf8)
        }
        let (data, response) = try await Transport.session.data(for: request)
        guard let status = (response as? HTTPURLResponse)?.statusCode else { throw ServiceIssue.invalid }
        if status == 429 || status >= 500 { throw ServiceIssue.unavailable(status, nil) }
        guard (200...299).contains(status) else { throw ServiceIssue.rejected(status) }
        if data.isEmpty { return [:] }
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw ServiceIssue.invalid }
        return json
    }

    func access(rejected: String? = nil) async throws -> String {
        if let pending { return try await pending.value }
        guard let old = Self.profile else { throw ServiceIssue.login }
        if old.expires.timeIntervalSinceNow > 90 && old.token != rejected { return old.token }
        let task = Task {
            let reply = try await Self.fetch(Self.auth + "/api/accounts/oauth/token", form: [
                "client_id": old.client, "grant_type": "refresh_token", "resource": Self.api, "refresh_token": old.refresh
            ])
            let updated = try Profile(client: old.client, subject: old.subject, response: reply, old: old)
            guard Self.profile?.refresh == old.refresh else { throw ServiceIssue.login }
            try Vault.write("plan", JSONEncoder().encode(updated))
            return updated.token
        }
        pending = task
        defer { pending = nil }
        return try await task.value
    }

    func models() async throws -> [PlanModel] {
        let key = try await access()
        let raw: [String: Any]
        do { raw = try await Self.fetch(Self.api + "/models", key: key) }
        catch ServiceIssue.rejected(401) {
            raw = try await Self.fetch(Self.api + "/models", key: access(rejected: key))
        }
        return try PlanModel.catalog(raw)
    }

    func disconnect() async throws {
        guard let p = Self.profile else { return }
        pending?.cancel()
        try Vault.write("plan", nil)
        do {
            _ = try await Self.fetch(Self.auth + "/api/accounts/oauth/revoke", form: [
                "client_id": p.client, "token": p.refresh, "token_type_hint": "refresh_token"
            ])
        } catch { throw ServiceIssue.revocationUnconfirmed }
    }
}
