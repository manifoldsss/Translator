import Foundation

// Credentials belong only to the configured origin. Do not follow redirects on POST.
final class Transport: NSObject, URLSessionTaskDelegate {
    static let session = URLSession(configuration: .ephemeral, delegate: Transport(), delegateQueue: nil)
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

// Limit compatibility retries to individual rejected parameters. Never repeat
// an identical payload or send it to a different origin here.
struct ChatOptions {
    private(set) var budgetKey: String
    private var changedBudgetKey = false
    private var temperature: Bool
    private var stream = true
    private var usage = true
    var budget: Int

    init(endpoint: URL, budget: Int) {
        let modern = endpoint.host?.lowercased() == "api.openai.com"
        self.budget = budget
        budgetKey = modern ? "max_completion_tokens" : "max_tokens"
        temperature = !modern
    }

    var fields: [String: Any] {
        var fields: [String: Any] = [budgetKey: budget]
        if temperature { fields["temperature"] = 0.2 }
        if stream {
            fields["stream"] = true
            if usage { fields["stream_options"] = ["include_usage": true] }
        }
        return fields
    }

    mutating func adapt(to problem: String) -> Bool {
        if !changedBudgetKey && problem.contains(budgetKey) {
            budgetKey = budgetKey == "max_tokens" ? "max_completion_tokens" : "max_tokens"
            changedBudgetKey = true
        } else if temperature && problem.contains("temperature") {
            temperature = false
        } else if usage && stream && problem.contains("stream_options") {
            usage = false
        } else if stream && problem.contains("stream") && !problem.contains("stream_options") {
            stream = false
        } else { return false }
        return true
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
        var body: [String: Any] = ["model": route.model]
        var options = ChatOptions(endpoint: endpoint, budget: query.budget)
        if plan {
            body["stream"] = true
            body["instructions"] = instructions
            body["input"] = [input]
            body["store"] = false
            if let effort = effort(route.model, detailed: query.mode == .examples || correction != nil) { body["reasoning"] = ["effort": effort] }
        } else {
            body["messages"] = [["role": "system", "content": instructions], input]
        }

        var bearer = key
        var refreshed = false
        var interrupted: Answer?
        while true {
            try Task.checkCancellation()
            var request = URLRequest(url: endpoint, timeoutInterval: 60)
            request.httpMethod = "POST"
            request.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization")
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            let payload = plan ? body : body.merging(options.fields) { _, new in new }
            request.httpBody = try JSONSerialization.data(withJSONObject: payload)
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
            if !plan && [400, 422].contains(status) {
                var detail = Data()
                for try await byte in bytes { detail.append(byte); if detail.count >= 16384 { break } }
                let error = String(decoding: detail, as: UTF8.self).lowercased()
                if options.adapt(to: error) { continue }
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
            if stream.truncated && !plan && query.mode != .passage && interrupted == nil {
                interrupted = stream.answer
                options.budget = query.budget * 2
                await preview("")
                continue
            }
            var result = try stream.final()
            if let interrupted {
                result.input += interrupted.input
                result.output += interrupted.output
            }
            return result
        }
    }
}
