import SwiftUI

/// Emoji chooser: the catalog comes from the server (same data as the web client).
struct EmojiPickerSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let onPick: (String) -> Void

    @State private var query = ""
    @State private var group = "food"

    private let groups: [(id: String, title: String)] = [
        ("food", "Essen"), ("nature", "Natur"), ("smileys", "Smileys"), ("people", "Personen"),
        ("activities", "Aktivität"), ("travel", "Reisen"), ("objects", "Objekte"),
        ("symbols", "Symbole"), ("flags", "Flaggen")
    ]

    private var entries: [EmojiEntry] {
        if !query.trimmed.isEmpty {
            return Suggestions.searchEmoji(query, in: model.emojiCatalog)
        }
        return model.emojiCatalog.filter { $0.g == group }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if query.trimmed.isEmpty {
                    Picker("Gruppe", selection: $group) {
                        ForEach(groups, id: \.id) { entry in
                            Text(LocalizedStringKey(entry.title)).tag(entry.id)
                        }
                    }
                    .pickerStyle(.menu)
                    .padding(.horizontal)
                }
                content
            }
            .navigationTitle("Emoji")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Emoji suchen")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Schließen") { dismiss() }
                }
            }
            .task { await model.loadEmojiCatalog() }
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder private var content: some View {
        if model.emojiCatalog.isEmpty {
            Spacer()
            if model.emojiCatalogFailed {
                VStack(spacing: 10) {
                    Text("Emoji-Katalog nicht erreichbar.")
                        .foregroundStyle(.secondary)
                    Button("Erneut versuchen") {
                        Task { await model.loadEmojiCatalog() }
                    }
                    Text("Du kannst auch das Emoji-Symbol der Tastatur verwenden.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .padding()
            } else {
                ProgressView()
            }
            Spacer()
        } else {
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 46))], spacing: 8) {
                    ForEach(entries) { entry in
                        Button {
                            onPick(entry.e)
                            dismiss()
                        } label: {
                            Text(entry.e).font(.largeTitle)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(entry.de)
                    }
                }
                .padding()
            }
        }
    }
}
