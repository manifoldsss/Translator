import SwiftUI

struct ExtensionReader: View {
    let input: ReaderInput
    let close: () -> Void
    @State private var library: Result<Library, Error>?

    var body: some View {
        switch library {
        case nil:
            ProgressView().task { library = Result { try Library() } }
        case .success(let store):
            ReaderView(input: input, close: close)
                .environmentObject(store)
                .environment(\.locale, store.prefs.locale)
                .modelContainer(store.container)
        case .failure(let error):
            VStack {
                Text(error.localizedDescription)
                Button("Close", action: close)
            }
        }
    }
}
