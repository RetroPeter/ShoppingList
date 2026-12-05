import SwiftUI

struct ErrorAlert: ViewModifier {
    @EnvironmentObject private var model: AppModel

    func body(content: Content) -> some View {
        content.alert("Hinweis", isPresented: Binding(
            get: { model.errorMessage != nil },
            set: { if !$0 { model.errorMessage = nil } }
        )) {
            Button("OK", role: .cancel) { model.errorMessage = nil }
        } message: {
            Text(model.errorMessage ?? "")
        }
    }
}

/// Asks before lists kept only on this device move to the server; blocks the screen while they move.
struct UploadOfferAlert: ViewModifier {
    @EnvironmentObject private var model: AppModel

    func body(content: Content) -> some View {
        content
            .disabled(model.isUploading)
            .overlay {
                if model.isUploading {
                    ProgressView("Listen werden übertragen …")
                        .padding(24)
                        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
                }
            }
            .alert("Listen auf den Server übertragen?", isPresented: Binding(
                get: { model.uploadOffer != nil },
                set: { if !$0 { model.uploadOffer = nil } }
            )) {
                Button("Nicht jetzt", role: .cancel) { model.uploadOffer = nil }
                Button("Übertragen") {
                    // Read now: closing the alert clears the offer.
                    let lists = model.uploadOffer ?? []
                    Task { await model.upload(lists) }
                }
            } message: {
                Text(loc(
                    "Diese Listen liegen bisher nur auf diesem iPhone: %@. Sie werden mit allen Artikeln und Fotos auf %@ angelegt und lassen sich danach teilen.",
                    (model.uploadOffer ?? []).map(\.name).joined(separator: ", "),
                    model.serverAddress
                ))
            }
    }
}

extension View {
    func errorAlert() -> some View {
        modifier(ErrorAlert())
    }

    func uploadOffer() -> some View {
        modifier(UploadOfferAlert())
    }
}

struct SettingsView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @AppStorage("swipeGestures") private var swipeGestures = true
    @State private var author = ""
    @State private var showBundle = false
    @State private var leaving: Membership?
    @State private var server = ""

    var body: some View {
        NavigationStack {
            Form {
                profileSection
                gesturesSection
                listsSection
                serverSection
                aboutSection
            }
            .navigationTitle("Einstellungen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Fertig") { dismiss() }
                }
            }
            .sheet(isPresented: $showBundle) {
                BundleShareView()
            }
            .confirmationDialog(
                "Liste auf diesem iPhone verlassen?",
                isPresented: Binding(get: { leaving != nil }, set: { if !$0 { leaving = nil } }),
                titleVisibility: .visible
            ) {
                Button("Verlassen", role: .destructive) {
                    if let leaving { model.leave(leaving.code) }
                    leaving = nil
                    if !model.hasLists { dismiss() }
                }
                Button("Abbrechen", role: .cancel) { leaving = nil }
            } message: {
                Text("Die Liste bleibt auf dem Server und für andere erhalten. Mit dem Code kannst du wieder beitreten.")
            }
            .errorAlert()
            .uploadOffer()
        }
    }

    private var profileSection: some View {
        Section("Dein Profil") {
            TextField("Dein Name (optional)", text: $author)
                .onAppear { author = model.authorName }
                .onChange(of: author) { _, value in
                    model.authorName = value
                    UserDefaults.standard.set(value, forKey: "authorName")
                }
        }
    }

    private var gesturesSection: some View {
        Section {
            Toggle("Wischgesten", isOn: $swipeGestures)
        } footer: {
            Text("Nach links wischen löscht einen Artikel, nach rechts wischen bearbeitet ihn.")
        }
    }

    private var listsSection: some View {
        Section {
            ForEach(model.memberships) { entry in
                Button {
                    model.select(entry.code)
                } label: {
                    HStack {
                        Text(entry.name)
                        Spacer()
                        if entry.code == model.activeCode {
                            Image(systemName: "checkmark").foregroundStyle(.tint)
                        }
                    }
                }
                .foregroundStyle(.primary)
            }
            if let active = model.activeMembership, active.isLocal {
                Label("Nur auf diesem iPhone", systemImage: "iphone")
                    .foregroundStyle(.secondary)
            } else if let active = model.activeMembership {
                LabeledContent("Listen-Code", value: Links.formatCode(active.code))
                    .textSelection(.enabled)
                ShareLink(item: model.shareText(for: active)) {
                    Label("Diese Liste teilen", systemImage: "square.and.arrow.up")
                }
                // Same as the Android app: a button, with a confirmation.
                Button(role: .destructive) { leaving = active } label: {
                    Label("Liste verlassen", systemImage: "rectangle.portrait.and.arrow.right")
                }
            }
            if model.memberships.filter({ !$0.isLocal }).count >= 2 {
                Button { showBundle = true } label: {
                    Label("Mehrere Listen mit einem Link teilen", systemImage: "square.stack")
                }
            }
        } header: {
            Text("Meine Listen")
        }
    }

    @ViewBuilder private var serverSection: some View {
        if !model.hasServer {
            Section {
                TextField("https://liste.example.org", text: $server)
                    .textInputAutocapitalization(.never)
                    .keyboardType(.URL)
                    .autocorrectionDisabled()
                Button("Server verwenden") {
                    let address = server
                    Task { await model.useServer(address) }
                }
                .disabled(server.trimmed.isEmpty || model.isBusy)
            } header: {
                Text("Server")
            } footer: {
                Text("Ohne Server bleiben deine Listen nur auf diesem iPhone. Mit Server lassen sie sich teilen; vorhandene Listen kannst du dorthin übertragen.")
            }
        } else {
            Section("Server") {
                LabeledContent("Adresse", value: model.serverAddress)
                Button("Verbindung aktualisieren") {
                    Task {
                        do {
                            try await model.refresh()
                            await model.loadMetadata()
                        } catch {
                            model.errorMessage = error.localizedDescription
                        }
                    }
                }
            }
        }
    }

    private var aboutSection: some View {
        Section {
            LabeledContent("Version", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
            Link("GitHub", destination: URL(string: "https://github.com/RetroPeter/Shoppinglist")!)
            Text("Kostenlos · Open Source (AGPL v3) · Keine Werbung")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }
}

struct BundleShareView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String> = []
    @State private var links: BundleLinks?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ForEach(model.memberships.filter { !$0.isLocal }) { entry in
                        Button {
                            if selected.contains(entry.code) {
                                selected.remove(entry.code)
                            } else {
                                selected.insert(entry.code)
                            }
                        } label: {
                            HStack {
                                Text(entry.name)
                                Spacer()
                                if selected.contains(entry.code) {
                                    Image(systemName: "checkmark").foregroundStyle(.tint)
                                }
                            }
                        }
                        .foregroundStyle(.primary)
                    }
                } header: {
                    Text("Listen auswählen (2 bis 20)")
                } footer: {
                    Text("Wer den Link öffnet, tritt allen ausgewählten Listen bei. Der Link ist nur begrenzte Zeit gültig (auf dem Server einstellbar, standardmäßig 7 Tage).")
                }
                Section {
                    if let links {
                        ShareLink(item: model.bundleShareText(links)) {
                            Label("Link teilen", systemImage: "square.and.arrow.up")
                        }
                    } else {
                        Button("Link erstellen") {
                            let codes = model.memberships.filter { !$0.isLocal }.map(\.code).filter { selected.contains($0) }
                            Task { links = await model.createBundle(codes: codes) }
                        }
                        .disabled(selected.count < 2 || selected.count > 20 || model.isBusy)
                    }
                }
            }
            .navigationTitle("Listen teilen")
            .navigationBarTitleDisplayMode(.inline)
            .onChange(of: selected) { _, _ in links = nil }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Fertig") { dismiss() }
                }
            }
            .errorAlert()
        }
    }
}
