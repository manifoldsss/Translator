import Foundation

// The browser's HTTP request may arrive in multiple packets. Only the header of
// the exact registered loopback callback is relevant, never an arbitrary URL.
struct LoginReply {
    private var buffer = Data()

    mutating func receive(_ bytes: Data, port: UInt16, state: String) throws -> [String: String]? {
        guard buffer.count + bytes.count <= 16_384 else { throw ServiceIssue.login }
        buffer.append(bytes)
        guard let end = buffer.range(of: Data("\r\n\r\n".utf8)) else { return nil }
        let lines = String(decoding: buffer[..<end.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
        let hosts = lines.dropFirst().map { $0.lowercased() }.filter { $0.hasPrefix("host:") }
        guard hosts.count == 1, hosts[0].dropFirst(5).trimmingCharacters(in: .whitespaces) == "127.0.0.1:\(port)",
              let parts = lines.first?.split(separator: " "), parts.count == 3,
              parts[0] == "GET", parts[1].hasPrefix("/auth/callback?"), parts[2].hasPrefix("HTTP/1."),
              let url = URLComponents(string: String(parts[1])), url.fragment == nil,
              let values = url.queryItems else { throw ServiceIssue.login }
        var fields = [String: String]()
        for item in values {
            guard fields[item.name] == nil else { throw ServiceIssue.login }
            fields[item.name] = item.value ?? ""
        }
        guard fields["state"] == state else { throw ServiceIssue.login }
        return fields
    }
}
