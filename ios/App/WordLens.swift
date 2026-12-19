import SwiftUI

@main struct WordLens: App {
    @StateObject private var capture = Capture()

    var body: some Scene {
        WindowGroup {
            VStack {
                Button(capture.running ? "Stop capture" : "Capture screen") {
                    if capture.running { capture.stop() } else { capture.begin() }
                }
                if let error = capture.issue { Text(error) }
            }
        }
    }
}
