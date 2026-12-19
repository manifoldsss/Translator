import SwiftUI
import AuthenticationServices
import CryptoKit
import Network
import Security

private extension Data {
    var urlToken: String {
        base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
    init(token: String) throws {
        let raw = token.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        guard let data = Data(base64Encoded: raw + String(repeating: "=", count: (4 - raw.count % 4) % 4))
        else { throw ServiceIssue.login }
        self = data
    }
}

// Import an RS256 public JWK as PKCS #1 for verification by Security.framework.
private enum Identity {
    private static func der(_ tag: UInt8, _ bytes: Data) -> Data {
        let count = bytes.count
        if count < 128 { return Data([tag, UInt8(count)]) + bytes }
        if count < 256 { return Data([tag, 0x81, UInt8(count)]) + bytes }
        return Data([tag, 0x82, UInt8(count >> 8), UInt8(count & 255)]) + bytes
    }

    private static func integer(_ part: String?) throws -> Data {
        guard let part, part.count < 1800 else { throw ServiceIssue.login }
        let data = try Data(token: part)
        guard let first = data.first else { throw ServiceIssue.login }
        return der(2, first >= 128 ? Data([0]) + data : data)
    }

    static func verify(_ token: String, client: String, nonce: String) async throws -> String {
        let parts = token.components(separatedBy: ".")
        guard parts.count == 3, let header = try JSONSerialization.jsonObject(with: Data(token: parts[0])) as? [String: Any],
              header["alg"] as? String == "RS256", header["crit"] == nil, let kid = header["kid"] as? String else { throw ServiceIssue.login }
        let jwks = try await Plan.fetch(Plan.auth + "/.well-known/jwks.json")
        guard let keys = jwks["keys"] as? [[String: Any]],
              let key = keys.first(where: { ($0["kid"] as? String) == kid && ($0["kty"] as? String) == "RSA" &&
                  ($0["use"] as? String ?? "sig") == "sig" && ($0["alg"] as? String ?? "RS256") == "RS256" })
        else { throw ServiceIssue.login }
        let raw = try der(0x30, integer(key["n"] as? String) + integer(key["e"] as? String))
        let options = [kSecAttrKeyType: kSecAttrKeyTypeRSA, kSecAttrKeyClass: kSecAttrKeyClassPublic] as CFDictionary
        guard let publicKey = SecKeyCreateWithData(raw as CFData, options, nil),
              SecKeyVerifySignature(publicKey, .rsaSignatureMessagePKCS1v15SHA256, Data((parts[0] + "." + parts[1]).utf8) as CFData,
                                    try Data(token: parts[2]) as CFData, nil),
              let claims = try JSONSerialization.jsonObject(with: Data(token: parts[1])) as? [String: Any],
              claims["iss"] as? String == Plan.auth, claims["nonce"] as? String == nonce,
              let expiry = claims["exp"] as? Double, expiry > Date().timeIntervalSince1970,
              let subject = claims["sub"] as? String, !subject.isEmpty else { throw ServiceIssue.login }
        let audience = claims["aud"] as? [String] ?? [claims["aud"] as? String ?? ""]
        guard audience.contains(client), audience.count == 1 || claims["azp"] != nil,
              (claims["azp"] as? String ?? client) == client else { throw ServiceIssue.login }
        return subject
    }
}

// Open-source plan sign-in uses an ephemeral loopback redirect, never a web view or a pasted token.
@MainActor private final class SignIn: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var listener: NWListener?
    private var browser: ASWebAuthenticationSession?
    private var callback: CheckedContinuation<[String: String], Error>?
    private let state = UUID().uuidString, nonce = UUID().uuidString
    private let verifier = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0).urlToken }
    private var redirect = ""
    private let original = Vault.defaults.string(forKey: "client") ?? ""
    private let anchor: UIWindow

    init(anchor: UIWindow) { self.anchor = anchor }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor { anchor }

    func login() async throws {
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let server = try NWListener(using: params)
        listener = server
        let reply: [String: String] = try await withCheckedThrowingContinuation { continuation in
            callback = continuation
            server.stateUpdateHandler = { [weak self] update in
                Task { @MainActor in
                    switch update {
                    case .ready: self?.authorize()
                    case .failed: self?.finish(nil)
                    default: break
                    }
                }
            }
            server.newConnectionHandler = { [weak self] connection in
                Task { @MainActor in self?.receive(connection) }
            }
            server.start(queue: .main)
            DispatchQueue.main.asyncAfter(deadline: .now() + 240) { [weak self] in self?.finish(nil) }
        }
        let client = reply["client_id"] ?? original
        guard let code = reply["code"], !code.isEmpty, reply["error"] == nil, !client.isEmpty,
              client != "dynamic_agent_client", original.isEmpty || original == client else { throw ServiceIssue.login }
        let grant = try await Plan.fetch(Plan.auth + "/api/accounts/oauth/token", form: [
            "client_id": client, "grant_type": "authorization_code", "code": code, "resource": Plan.api,
            "redirect_uri": redirect, "code_verifier": verifier
        ])
        guard let jwt = grant["id_token"] as? String else { throw ServiceIssue.login }
        let subject = try await Identity.verify(jwt, client: client, nonce: nonce)
        if !original.isEmpty && Vault.defaults.string(forKey: "subject") != subject { throw ServiceIssue.login }
        let record = try Profile(client: client, subject: subject, response: grant)
        try Vault.write("plan", JSONEncoder().encode(record))
        Vault.defaults.set(client, forKey: "client")
        Vault.defaults.set(subject, forKey: "subject")
    }

    private func authorize() {
        guard callback != nil, let port = listener?.port else { finish(nil); return }
        redirect = "http://127.0.0.1:\(port.rawValue)/auth/callback"
        let host = Vault.defaults.string(forKey: "host") ?? "urn:uuid:" + UUID().uuidString.lowercased()
        Vault.defaults.set(host, forKey: "host")
        var fields = ["client_id": original.isEmpty ? "dynamic_agent_client" : original,
                      "ext_agent_host_id": host, "response_type": "code", "redirect_uri": redirect,
                      "scope": "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct",
                      "state": state, "nonce": nonce, "resource": Plan.api, "code_challenge_method": "S256",
                      "code_challenge": Data(SHA256.hash(data: Data(verifier.utf8))).urlToken]
        if original.isEmpty { fields["agent_name_hint"] = "WordLens" }
        var url = URLComponents(string: Plan.auth + "/api/accounts/authorize")!
        url.queryItems = fields.map { URLQueryItem(name: $0.key, value: $0.value) }
        guard let endpoint = url.url else { finish(nil); return }
        browser = ASWebAuthenticationSession(url: endpoint, callbackURLScheme: nil) { [weak self] _, _ in
            Task { @MainActor in self?.finish(nil) }
        }
        browser?.presentationContextProvider = self
        if browser?.start() != true { finish(nil) }
    }

    private func receive(_ connection: NWConnection) {
        connection.start(queue: .main)
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { connection.cancel() }
        receiveHeader(connection, previous: LoginReply())
    }

    private func receiveHeader(_ connection: NWConnection, previous: LoginReply) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] bytes, _, complete, error in
            Task { @MainActor in
                guard let self, let bytes, !bytes.isEmpty, let port = self.listener?.port,
                      self.callback != nil, error == nil else { connection.cancel(); return }
                var reply = previous
                let fields: [String: String]
                do {
                    guard let parsed = try reply.receive(bytes, port: port.rawValue, state: self.state) else {
                        if complete { connection.cancel() }
                        else { self.receiveHeader(connection, previous: reply) }
                        return
                    }
                    fields = parsed
                } catch { connection.cancel(); return }
                connection.send(content: Data("HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".utf8),
                                completion: .contentProcessed { _ in connection.cancel() })
                self.finish(fields)
            }
        }
    }

    private func finish(_ values: [String: String]?) {
        guard let handler = callback else { return }
        callback = nil
        listener?.cancel()
        browser?.cancel()
        if let values { handler.resume(returning: values) }
        else { handler.resume(throwing: ServiceIssue.login) }
    }
}

struct PlanSettings: View {
    @EnvironmentObject private var store: Library
    @State private var connected = Plan.profile != nil
    @State private var models: [PlanModel] = []
    @State private var busy = false
    @State private var error: LocalizedStringKey?

    var body: some View {
        Form {
            if connected {
                Section("Model") {
                    ForEach(models) { model in
                        Button {
                            store.prefs.planModel = model.id
                            store.prefs.engine = .plan
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(model.title).foregroundStyle(.primary)
                                    if LLM.effort(model.id, detailed: false) == "none" {
                                        Text("Recommended").font(.caption)
                                    }
                                }
                                Spacer()
                                if model.id == store.prefs.planModel { Image(systemName: "checkmark") }
                            }
                        }
                    }
                    Button("Reload models") { Task { await refresh() } }
                }
                Button("Sign out", role: .destructive) {
                    Task {
                        busy = true
                        defer { busy = false }
                        error = nil
                        do { try await Plan.shared.disconnect() } catch { self.error = message(error) }
                        connected = Plan.profile != nil
                        models = []
                        store.prefs.planModel = ""
                    }
                }
            } else {
                Button("Continue with ChatGPT") {
                    Task {
                        guard let window = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first
                        else { return }
                        busy = true
                        defer { busy = false }
                        do {
                            try await SignIn(anchor: window).login()
                            connected = true
                            await refresh()
                        } catch { self.error = message(error) }
                    }
                }
            }
            if busy { ProgressView() }
            if let error { Text(error).foregroundStyle(.red) }
            Link("ChatGPT usage", destination: URL(string: "https://chatgpt.com/settings/usage")!)
        }.disabled(busy).navigationTitle("ChatGPT")
        .task { if connected { await refresh() } }
    }

    private func refresh() async {
        error = nil
        busy = true
        defer { busy = false }
        do { models = try await Plan.shared.models() } catch { self.error = message(error) }
    }
}
