import SwiftUI
import UIKit

let brandGreen = Color(red: 0.16, green: 0.48, blue: 0.34)

struct RootView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        Group {
            if model.hasLists {
                ShoppingListView()
            } else {
                WelcomeView()
            }
        }
        .tint(brandGreen)
        .errorAlert()
        .uploadOffer()
    }
}

struct WelcomeView: View {
    @EnvironmentObject private var model: AppModel
    @State private var showingJoin = false

    var body: some View {
        ZStack {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
            ScrollView {
                VStack(spacing: 26) {
                    Spacer(minLength: 24)
                    Image("Logo")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 112, height: 112)
                        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                    VStack(spacing: 8) {
                        Text("App-Name")
                            .font(.largeTitle.bold())
                        Text("Einfach, selbst gehostet, privat.")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    card
                    Text("Deine Listen bleiben auf deinem eigenen Server.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.bottom, 12)
                }
                .padding(.horizontal, 22)
            }
        }
        .sheet(isPresented: $showingJoin) {
            JoinSheet()
        }
    }

    private var card: some View {
        VStack(alignment: .center, spacing: 14) {
            Label("Dein eigener Server", systemImage: "server.rack")
                .font(.headline)
                .frame(maxWidth: .infinity, alignment: .center)
            TextField("https://liste.example.org", text: $model.serverAddress)
                .textInputAutocapitalization(.never)
                .keyboardType(.URL)
                .autocorrectionDisabled()
                .multilineTextAlignment(.center)
                .padding(14)
                .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14))
            Button {
                Task { await model.createList(name: loc("Einkaufsliste")) }
            } label: {
                HStack {
                    if model.isBusy { ProgressView().tint(.white) }
                    Text("Neue Liste erstellen")
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 15)
            }
            .buttonStyle(.borderedProminent)
            .disabled(model.isBusy || model.serverAddress.trimmed.isEmpty)
            Button("Vorhandener Liste beitreten") { showingJoin = true }
                .frame(maxWidth: .infinity)
                .padding(.top, 4)
            Divider()
            Button("Ohne Server nutzen") { model.createLocalList(name: loc("Einkaufsliste")) }
                .frame(maxWidth: .infinity)
                .disabled(model.isBusy)
            Text("Deine Listen bleiben nur auf diesem iPhone. Einen Server kannst du später in den Einstellungen eintragen.")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(20)
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 24))
    }
}

/// Join with a code, a share link, a bundle link or a shoppinglist:// link.
struct JoinSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var input = ""

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Code oder Einladungslink", text: $input, axis: .vertical)
                        .lineLimit(1...4)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button {
                        if let text = UIPasteboard.general.string { input = text }
                    } label: {
                        Label("Aus Zwischenablage einfügen", systemImage: "doc.on.clipboard")
                    }
                } footer: {
                    Text("Ein Einladungslink enthält den Server. Bei einem reinen Code wird der Server verwendet, den du zuvor eingetragen hast. Ein Bündel-Link fügt mehrere Listen auf einmal hinzu.")
                }
                Section {
                    Button("Beitreten") {
                        let text = input
                        Task {
                            await model.join(input: text)
                            if model.errorMessage == nil { dismiss() }
                        }
                    }
                    .disabled(input.trimmed.isEmpty || model.isBusy)
                }
            }
            .navigationTitle("Beitreten")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Schließen") { dismiss() }
                }
            }
            .errorAlert()
        }
        .presentationDetents([.medium, .large])
    }
}

struct NewListSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var local = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Name der neuen Liste") {
                    TextField("z. B. Wochenende", text: $name)
                }
                // Without a server every new list stays on this device.
                if model.hasServer {
                    Section {
                        Toggle("Nur auf diesem iPhone (ohne Server)", isOn: $local)
                    }
                }
                Section {
                    Button("Liste erstellen") {
                        let title = name
                        if local || !model.hasServer {
                            model.createLocalList(name: title)
                            dismiss()
                            return
                        }
                        Task {
                            await model.createList(name: title)
                            if model.errorMessage == nil { dismiss() }
                        }
                    }
                    .disabled(name.trimmed.isEmpty || model.isBusy)
                }
            }
            .navigationTitle("Neue Liste")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Schließen") { dismiss() }
                }
            }
            .errorAlert()
        }
        .presentationDetents([.medium])
    }
}
