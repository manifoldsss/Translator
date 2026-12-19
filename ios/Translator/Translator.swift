import SwiftUI
import TranslationUIProvider

@main struct TranslatorExtension: TranslationUIProviderExtension {
    var body: some TranslationUIProviderExtensionScene {
        TranslationUIProviderSelectedTextScene { context in
            ExtensionReader(input: ReaderInput(text: context.inputText ?? "")) {
                context.finish()
            }.id(context.inputText)
        }
    }
}
