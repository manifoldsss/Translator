import SwiftUI
import TranslationUIProvider
import ExtensionKit

@main struct TranslatorExtension: TranslationUIProviderExtension {
    var body: some TranslationUIProviderExtensionScene {
        TranslationUIProviderSelectedTextScene { context in
            ExtensionReader(input: ReaderInput(text: context.inputText.map { String($0.characters) } ?? "")) {
                context.finish(translation: nil)
            }.id(context.inputText)
        }
    }
}
