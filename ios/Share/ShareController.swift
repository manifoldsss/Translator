import SwiftUI
import UniformTypeIdentifiers

final class ShareController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        let items = extensionContext?.inputItems as? [NSExtensionItem] ?? []
        let content = ShareLoader(items: items) { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: nil)
        }
        let child = UIHostingController(rootView: content)
        addChild(child)
        child.view.frame = view.bounds
        child.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(child.view)
        child.didMove(toParent: self)
    }
}

private struct ShareLoader: View {
    let items: [NSExtensionItem]
    let close: () -> Void
    @State private var input: ReaderInput?
    @State private var failed = false

    var body: some View {
        Group {
            if let input { ExtensionReader(input: input, close: close) }
            else if failed { VStack { Text("Share text or a screenshot."); Button("Close", action: close) } }
            else { ProgressView() }
        }.task {
            guard input == nil else { return }
            for provider in items.flatMap({ $0.attachments ?? [] }) {
                if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier),
                   let data = await load(provider, .image),
                   let image = await Task.detached(operation: { Recognition.image(data) }).value {
                    input = ReaderInput(image: image)
                    return
                }
                if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier),
                   let data = await load(provider, .plainText),
                   let text = String(data: data, encoding: .utf8), !text.isEmpty {
                    input = ReaderInput(text: text)
                    return
                }
            }
            if let text = items.first?.attributedContentText?.string, !text.isEmpty { input = ReaderInput(text: text) }
            else { failed = true }
        }
    }

    private func load(_ provider: NSItemProvider, _ type: UTType) async -> Data? {
        await withCheckedContinuation { continuation in
            provider.loadDataRepresentation(forTypeIdentifier: type.identifier) { data, _ in
                continuation.resume(returning: data)
            }
        }
    }
}
