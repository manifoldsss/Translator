import Foundation

// Credentials belong only to the configured origin. Do not follow redirects on POST.
final class Transport: NSObject, URLSessionTaskDelegate {
    static let session = URLSession(configuration: .ephemeral, delegate: Transport(), delegateQueue: nil)
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

enum LLM {
    typealias Preview = @MainActor (String) -> Void

    static func effort(_ model: String, detailed: Bool) -> String? {
        let slug = model.replacingOccurrences(of: #"-\d{4}-\d{2}-\d{2}$"#, with: "", options: .regularExpression)
        switch slug {
        case "gpt-6.1-terra", "gpt-6-luna": return detailed ? "low" : "none"
        case "gpt-6.2-sol", "gpt-6.3-astra", "gpt-6-astra", "gpt-6.2-astra", "gpt-6.1-sol": return "low"
        default: return nil
        }
    }

    static func run(_ query: Reading, route: Route, key: String, correction: Correction? = nil, preview: @escaping Preview) async throws -> Answer {
        guard !key.isEmpty, !route.model.isEmpty else { throw ServiceIssue.setup }
        let plan = route.engine == .plan
        let endpoint = plan ? URL(string: Plan.api + "/responses") : Provider(base: route.base).endpoint
        guard let endpoint else { throw ServiceIssue.setup }
        let instructions = correction == nil ? query.instructions : Correction.instructions
        let content: String
        if let correction { content = String(decoding: try JSONEncoder().encode(correction), as: UTF8.self) }
        else { content = try query.payload() }
        let input = ["role": "user", "content": content]
        var body: [String: Any] = ["model": route.model, "stream": true]
        if plan {
            body["instructions"] = instructions
            body["input"] = [input]
            body["store"] = false
            if let effort = effort(route.model, detailed: query.mode == .examples) { body["reasoning"] = ["effort": effort] }
        } else {
            body["messages"] = [["role": "system", "content": instructions], input]
            body["temperature"] = 0.2
            body["max_tokens"] = query.budget
            body["stream_options"] = ["include_usage": true]
        }

        var bearer = key
        var refreshed = false
        var retried = false
        while true {
            try Task.checkCancellation()
            var request = URLRequest(url: endpoint, timeoutInterval: 60)
            request.httpMethod = "POST"
            request.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization")
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            let (bytes, response) = try await Transport.session.bytes(for: request)
            guard let http = response as? HTTPURLResponse else { throw ServiceIssue.invalid }
            let status = http.statusCode
            if status == 401 && plan && !refreshed {
                bearer = try await Plan.shared.access(rejected: bearer)
                refreshed = true
                continue
            }
            if status == 429 || status >= 500 {
                throw ServiceIssue.unavailable(status, http.value(forHTTPHeaderField: "Retry-After").flatMap(Double.init))
            }
            if !plan && [400, 422].contains(status) && body["stream"] != nil {
                var detail = Data()
                for try await byte in bytes { detail.append(byte); if detail.count >= 16384 { break } }
                let error = String(decoding: detail, as: UTF8.self).lowercased()
                if error.contains("stream_options") && body["stream_options"] != nil {
                    body.removeValue(forKey: "stream_options")
                    continue
                }
                if error.contains("stream") {
                    body.removeValue(forKey: "stream_options")
                    body.removeValue(forKey: "stream")
                    continue
                }
            }
            guard (200..<300).contains(status) else { throw ServiceIssue.rejected(status) }
            var stream = Streaming()
            if plan || http.mimeType == "text/event-stream" {
                var length = 0
                var last = Date.distantPast
                for try await line in bytes.lines {
                    try Task.checkCancellation()
                    length += line.utf8.count
                    guard length <= 2_097_152 else { throw ServiceIssue.invalid }
                    try stream.accept(line, plan: plan)
                    if !stream.answer.text.isEmpty && Date().timeIntervalSince(last) >= 0.08 {
                        last = Date()
                        await preview(stream.answer.text)
                    }
                    if line.hasPrefix("data: [DONE]") || (plan && stream.complete) { break }
                }
            } else {
                var payload = Data()
                for try await byte in bytes {
                    guard payload.count < 1_048_576 else { throw ServiceIssue.invalid }
                    payload.append(byte)
                }
                try stream.parse(payload, plan: false, whole: true)
            }
            if stream.truncated && !plan && query.mode != .passage && !retried {
                retried = true
                body["max_tokens"] = query.budget * 2
                await preview("")
                continue
            }
            return try stream.final()
        }
    }
}
