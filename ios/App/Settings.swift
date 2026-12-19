import SwiftUI
import Translation
#if canImport(MLKitTranslate)
import MLKitTranslate
import MLKitCommon
#endif

struct SettingsView: View {
    @EnvironmentObject private var store: Library
    var body: some View {
        NavigationStack {
            Form {
                Section("Translation") {
                    Picker("Engine", selection: $store.prefs.engine) {
                        ForEach(Engine.available, id: \.self) { Text($0.rawValue).tag($0) }
                    }
                    LanguageMenu(source: true)
                    LanguageMenu(source: false)
                    NavigationLink("API and pricing") { ProviderEditor(provider: store.prefs.main) { store.prefs.main = $0 } }
                    NavigationLink("ChatGPT") { PlanSettings() }
                    NavigationLink("Offline languages") { LanguagePacks() }
                    NavigationLink("Fallback engines") { Backups() }
                }
                Section("Translation style") {
                    Picker("Style", selection: $store.prefs.style) {
                        Text("Natural").tag("natural")
                        Text("Literal").tag("literal")
                        Text("Technical").tag("terms")
                    }
                    TextField("Tone or preferred terms", text: Binding(get: { store.prefs.note }, set: {
                        store.prefs.note = String($0.prefix(200))
                    }), axis: .vertical).lineLimit(2...5)
                    Text("\(store.prefs.note.count) / 200").font(.caption).foregroundStyle(.secondary)
                }
                Section("Appearance") {
                    Picker("App language", selection: $store.prefs.interface) {
                        Text("System").tag("system")
                        Text("简体中文").tag("zh-Hans")
                        Text("English").tag("en")
                    }
                    appearance("App", $store.prefs.theme)
                    appearance("Reading card", $store.prefs.card)
                }
                Section {
                    NavigationLink("Usage") { Usage() }
                    Link("Source code", destination: URL(string: "https://github.com/manifoldsss/Translator")!)
                    LabeledContent("WordLens", value: "0.9.1")
                } footer: {
                    Text("Translation history stays on this device. API keys and session tokens are stored in Keychain.")
                }
            }.navigationTitle("Settings")
        }
    }

    private func appearance(_ title: LocalizedStringKey, _ value: Binding<String>) -> some View {
        Picker(title, selection: value) {
            Text("System").tag("system")
            Text("Light").tag("light")
            Text("Dark").tag("dark")
        }
    }
}

private struct ProviderEditor: View {
    @State var provider: Provider
    var save: (Provider) -> Void
    @State private var key = ""
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        Form {
            Section("Account") {
                TextField("HTTPS base URL", text: $provider.base).keyboardType(.URL)
                TextField("Model ID", text: $provider.model)
                SecureField("API key", text: $key)
            }.textInputAutocapitalization(.never).autocorrectionDisabled()
            Section("USD per million tokens") {
                LabeledContent("Input") { TextField("0", value: $provider.inputPrice, format: .number) }
                LabeledContent("Output") { TextField("0", value: $provider.outputPrice, format: .number) }
            }.keyboardType(.decimalPad)
            if let error { Text(error).foregroundStyle(.red) }
            Button("Save") {
                do {
                    try Vault.write(provider.id.uuidString, key.isEmpty ? nil : Data(key.utf8))
                    save(provider)
                    dismiss()
                } catch { self.error = error.localizedDescription }
            }.disabled(provider.endpoint == nil || provider.model.isEmpty || provider.inputPrice < 0 || provider.outputPrice < 0)
        }
        .onAppear { key = String(decoding: Vault.read(provider.id.uuidString) ?? Data(), as: UTF8.self) }
        .onChange(of: provider.base) { _, _ in key = "" }
        .navigationTitle("API and pricing")
    }
}

private struct Backups: View {
    @EnvironmentObject private var store: Library
    var body: some View {
        List {
            Toggle("Automatic fallback", isOn: $store.prefs.automatic)
            Toggle("Retry primary after cooldown", isOn: $store.prefs.returnToPrimary)
            Section {
                ForEach(store.prefs.backups) { item in
                    NavigationLink(item.model) {
                        ProviderEditor(provider: item) { value in
                            if let i = store.prefs.backups.firstIndex(where: { $0.id == value.id }) {
                                store.prefs.backups[i] = value
                            }
                        }
                    }
                }.onMove { store.prefs.backups.move(fromOffsets: $0, toOffset: $1) }
                .onDelete { offsets in
                    for i in offsets { try? Vault.write(store.prefs.backups[i].id.uuidString, nil) }
                    store.prefs.backups.remove(atOffsets: offsets)
                }
                NavigationLink("Add provider") { ProviderEditor(provider: Provider()) { store.prefs.backups.append($0) } }
                #if canImport(MLKitTranslate)
                Toggle("Finally try Google offline", isOn: $store.prefs.offlineBackup)
                #endif
            } footer: {
                Text("Only rate limits and temporary failures trigger fallback. Selected text may be sent to another provider and billed separately.")
            }
        }.toolbar { EditButton() }.navigationTitle("Fallback engines")
    }
}

private struct LanguagePacks: View {
    @EnvironmentObject private var store: Library
    @State private var config: TranslationSession.Configuration?
    @State private var appleStatus: LocalizedStringKey?
    var body: some View {
        List {
            Section("Apple") {
                LanguageMenu(source: true)
                LanguageMenu(source: false)
                Button("Prepare language pair") {
                    appleStatus = nil
                    config = .init(source: .init(identifier: store.prefs.source),
                                   target: .init(identifier: store.prefs.targetCode))
                }.disabled(store.prefs.source == "auto" || store.prefs.source == store.prefs.targetCode)
                if let appleStatus { Text(appleStatus) }
                Text("For automatic detection, prepare each language pair manually. Manage Apple downloads in system settings.").font(.footnote)
            }
            #if canImport(MLKitTranslate)
            Section("Google Translate") {
                ForEach(Preferences.languages.filter { $0 != "en" && $0 != "zh-Hant" }, id: \.self) { code in
                    if let lang = try? Offline.language(code) { GooglePack(code: code, language: lang) }
                }
            }
            #endif
        }.navigationTitle("Offline languages")
        .translationTask(config) { session in
            do {
                try await session.prepareTranslation()
                appleStatus = "Ready"
            } catch { appleStatus = message(error) }
            config = nil
        }
    }
}

#if canImport(MLKitTranslate)
private struct GooglePack: View {
    let code: String
    let language: TranslateLanguage
    @Environment(\.locale) private var locale
    @State private var available = false
    @State private var progress: Progress?
    @State private var failure: LocalizedStringKey?
    @State private var confirm = false
    var body: some View {
        VStack(alignment: .leading) {
            HStack {
                Text(locale.localizedString(forIdentifier: code) ?? code)
                Spacer()
                if let progress { ProgressView(progress).frame(maxWidth: 130) }
                else if available {
                    Button("Delete", systemImage: "trash", role: .destructive) { confirm = true }.labelStyle(.iconOnly)
                } else {
                    Button("Download", systemImage: "arrow.down.circle") { download() }.labelStyle(.iconOnly)
                }
            }
            if let failure { Text(failure).font(.caption).foregroundStyle(.red) }
        }.onAppear { available = Offline.installed(code) }
        .onReceive(NotificationCenter.default.publisher(for: .mlkitModelDownloadDidSucceed)) { finish($0, success: true) }
        .onReceive(NotificationCenter.default.publisher(for: .mlkitModelDownloadDidFail)) { finish($0, success: false) }
        .confirmationDialog("Remove language pack?", isPresented: $confirm) {
            Button("Delete", role: .destructive) {
                ModelManager.modelManager().deleteDownloadedModel(TranslateRemoteModel.translateRemoteModel(language: language)) { error in
                    Task { @MainActor in available = Offline.installed(code); failure = error.map(message) }
                }
            }
        }
    }

    private func download() {
        failure = nil
        let model = TranslateRemoteModel.translateRemoteModel(language: language)
        let conditions = ModelDownloadConditions(allowsCellularAccess: false, allowsBackgroundDownloading: true)
        progress = ModelManager.modelManager().download(model, conditions: conditions)
    }

    private func finish(_ note: Notification, success: Bool) {
        guard let model = note.userInfo?.values.compactMap({ $0 as? TranslateRemoteModel }).first,
              model.language == language else { return }
        progress = nil
        available = success
        if !success { failure = "Download failed. Check Wi-Fi." }
    }
}
#endif
