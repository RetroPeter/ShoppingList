import SwiftUI

enum ActiveSheet: Identifiable {
    case settings
    case add
    case photo
    case library
    case newList
    case join
    case editItem(ShoppingItem)
    case viewPhoto(String)

    var id: String {
        switch self {
        case .settings: return "settings"
        case .add: return "add"
        case .photo: return "photo"
        case .library: return "library"
        case .newList: return "newList"
        case .join: return "join"
        case .editItem(let item): return "edit-\(item.id)"
        case .viewPhoto(let name): return "photo-\(name)"
        }
    }
}

struct ShoppingListView: View {
    @EnvironmentObject private var model: AppModel
    @AppStorage("swipeGestures") private var swipeGestures = true
    // Live reordering: the open items in their current drag order.
    @State private var dragId: Int?
    @State private var dragStart: [Int] = []
    @State private var localOrder: [Int]?
    @State private var rowHeights: [Int: CGFloat] = [:]
    @State private var sheet: ActiveSheet?
    @State private var showRename = false
    @State private var renamedTitle = ""
    @State private var showDelete = false

    var body: some View {
        NavigationStack {
            List {
                openSection
                doneSection
                emptySection
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            // Room below the last row so the add button never covers it.
            .safeAreaInset(edge: .bottom, spacing: 0) { Color.clear.frame(height: 84) }
            .overlay(alignment: .bottomTrailing) { addButton }
            .scrollDisabled(dragId != nil)
            .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { listMenu }
                ToolbarItem(placement: .topBarTrailing) {
                    Button { sheet = .settings } label: { Image(systemName: "gearshape") }
                        .accessibilityLabel("Einstellungen")
                }
            }
            .sheet(item: $sheet) { active in
                sheetContent(active)
            }
            .alert("Liste umbenennen", isPresented: $showRename) {
                TextField("Listenname", text: $renamedTitle)
                Button("Abbrechen", role: .cancel) {}
                Button("Speichern") { Task { await model.rename(renamedTitle) } }
            }
            .alert("Liste wirklich löschen?", isPresented: $showDelete) {
                Button("Abbrechen", role: .cancel) {}
                Button("Löschen", role: .destructive) { Task { await model.deleteActiveList() } }
            } message: {
                Text(model.isLocal
                     ? loc("Die Liste „%@“ wird mit allen Artikeln und Fotos von diesem iPhone gelöscht. Die Daten können nicht wiederhergestellt werden.", model.listName)
                     : loc("Die Liste „%@“ wird mit allen Artikeln und Fotos für alle Beteiligten endgültig gelöscht. Die Daten können nicht wiederhergestellt werden.", model.listName))
            }
            .refreshable {
                do { try await model.refresh() } catch {
                    if SyncFailure.of(error) != .offline { model.errorMessage = friendlyMessage(error) }
                }
            }
            .safeAreaInset(edge: .top, spacing: 0) { offlineBanner }
        }
    }

    @ViewBuilder private var offlineBanner: some View {
        if model.isOffline {
            let count = model.pendingCount
            let message: String = count == 0
                ? loc("Offline – Änderungen werden synchronisiert, sobald du verbunden bist.")
                : count == 1
                    ? loc("Offline – 1 Änderung wird synchronisiert, sobald du verbunden bist.")
                    : loc("Offline – %lld Änderungen werden synchronisiert, sobald du verbunden bist.", count)
            HStack(spacing: 8) {
                Image(systemName: "wifi.slash")
                Text(message)
                    .font(.footnote)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(.thinMaterial)
        }
    }

    // MARK: - Toolbar

    private var listMenu: some View {
        Menu {
            ForEach(model.memberships) { entry in
                Button {
                    model.select(entry.code)
                } label: {
                    if entry.code == model.activeCode {
                        Label(entry.name, systemImage: "checkmark")
                    } else {
                        Text(entry.name)
                    }
                }
            }
            Divider()
            Button { sheet = .newList } label: { Label("Neue Liste …", systemImage: "plus") }
            Button { sheet = .join } label: { Label("Liste beitreten …", systemImage: "person.badge.plus") }
            Button {
                renamedTitle = model.listName
                showRename = true
            } label: { Label("Liste umbenennen", systemImage: "pencil") }
            if model.isLocal && model.hasServer {
                Button { model.offerUpload() } label: { Label("Auf Server übertragen", systemImage: "icloud.and.arrow.up") }
            }
            Divider()
            Button(role: .destructive) {
                showDelete = true
            } label: {
                Label(LocalizedStringKey(model.isLocal ? "Liste löschen" : "Liste verlassen und löschen"), systemImage: "trash")
            }
        } label: {
            // Same as the Android app: cart, name of the current list, arrow.
            HStack(spacing: 6) {
                Text("🛒")
                Text(model.listName)
                    .font(.headline)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption.weight(.bold))
            }
            .foregroundStyle(.primary)
        }
        .accessibilityLabel("Listen")
    }

    // MARK: - Sections

    /// One rounded card per row, like the Android app.
    private func cardRow<Content: View>(dimmed: Bool = false, @ViewBuilder _ content: () -> Content) -> some View {
        content()
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .opacity(dimmed ? 0.6 : 1)
            .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)
    }

    private var addButton: some View {
        Button { sheet = .add } label: {
            Label("Hinzufügen", systemImage: "plus")
                .font(.headline)
                .foregroundStyle(Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
                    ? UIColor(red: 0.80, green: 0.95, blue: 0.86, alpha: 1)
                    : UIColor(red: 0.05, green: 0.27, blue: 0.17, alpha: 1) }))
                .padding(.horizontal, 22)
                .padding(.vertical, 16)
                .background(
                    Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
                        ? UIColor(red: 0.16, green: 0.30, blue: 0.22, alpha: 1)
                        : UIColor(red: 0.86, green: 0.94, blue: 0.89, alpha: 1) }),
                    in: RoundedRectangle(cornerRadius: 18, style: .continuous)
                )
                .shadow(color: .black.opacity(0.18), radius: 6, y: 3)
        }
        .padding(.trailing, 16)
        .padding(.bottom, 16)
        .accessibilityLabel("Hinzufügen")
    }

    @ViewBuilder private var openSection: some View {
        if !model.openItems.isEmpty {
            Section {
                ForEach(displayedOpen) { item in
                    row(item, handle: true)
                }
                Text("Tippen zum Abhaken · ✎ bearbeiten · ≡ ziehen zum Sortieren")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .multilineTextAlignment(.center)
                    .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                    .listRowSeparator(.hidden)
                    .listRowBackground(Color.clear)
            } header: {
                Text("Noch zu besorgen").sectionTitle()
            }
            .listSectionSeparator(.hidden)
        }
    }

    @ViewBuilder private var doneSection: some View {
        if !model.doneItems.isEmpty {
            Section {
                ForEach(model.doneItems) { item in
                    row(item, handle: false)
                }
            } header: {
                HStack {
                    Text(loc("Erledigt (%lld)", model.doneItems.count)).sectionTitle()
                    Spacer()
                    Button("Alle entfernen") {
                        Task { await model.clearDone() }
                    }
                    .font(.subheadline.weight(.semibold))
                    .textCase(nil)
                }
            }
            .listSectionSeparator(.hidden)
        }
    }

    @ViewBuilder private var emptySection: some View {
        if model.items.isEmpty {
            if model.isLoaded {
                ContentUnavailableView(
                    "Noch nichts auf der Liste",
                    systemImage: "cart",
                    description: Text("Füge oben deine ersten Einkäufe hinzu.")
                )
                .listRowBackground(Color.clear)
            } else {
                HStack {
                    Spacer()
                    ProgressView()
                    Spacer()
                }
                .listRowBackground(Color.clear)
            }
        }
    }

    // MARK: - Rows and sheets

    private var displayedOpen: [ShoppingItem] {
        let open = model.openItems
        guard let ids = localOrder else { return open }
        let byId = Dictionary(open.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let mapped = ids.compactMap { byId[$0] }
        return mapped.count == open.count ? mapped : open
    }

    /// The handle follows the finger: neighbours swap places as it passes them.
    private func dragChanged(_ item: ShoppingItem, _ dy: CGFloat) {
        if dragId == nil {
            dragId = item.id
            dragStart = model.openItems.map(\.id)
        }
        guard dragId == item.id, let start = dragStart.firstIndex(of: item.id) else { return }
        var index = start
        var rest = dy
        if dy > 0 {
            while index < dragStart.count - 1 {
                let h = rowHeights[dragStart[index + 1]] ?? 74
                guard rest > h / 2 else { break }
                rest -= h
                index += 1
            }
        } else {
            while index > 0 {
                let h = rowHeights[dragStart[index - 1]] ?? 74
                guard -rest > h / 2 else { break }
                rest += h
                index -= 1
            }
        }
        var order = dragStart
        order.insert(order.remove(at: start), at: index)
        if localOrder != order {
            withAnimation(.easeInOut(duration: 0.18)) { localOrder = order }
        }
    }

    private func dragEnded(_ item: ShoppingItem) {
        guard dragId == item.id else { return }
        let order = localOrder
        let unchanged = order == nil || order == dragStart
        dragId = nil
        if unchanged {
            localOrder = nil
            return
        }
        Task {
            await model.applyOrder(moved: item.id, order: order ?? [])
            localOrder = nil
        }
    }

    private func row(_ item: ShoppingItem, handle: Bool) -> some View {
        cardRow(dimmed: item.done) {
            ItemRow(
                item: item,
                showsHandle: handle,
                onDrag: { dragChanged(item, $0) },
                onDrop: { dragEnded(item) },
                toggle: { Task { await model.toggle(item) } },
                edit: { sheet = .editItem(item) },
                remove: { Task { await model.delete(item) } },
                showPhoto: {
                    if let photo = item.photo { sheet = .viewPhoto(photo.name) }
                }
            )
        }
        .scaleEffect(dragId == item.id ? 1.03 : 1)
        .shadow(color: .black.opacity(dragId == item.id ? 0.22 : 0), radius: 8, y: 3)
        .zIndex(dragId == item.id ? 1 : 0)
        .background(GeometryReader { proxy in
            Color.clear.onAppear { rowHeights[item.id] = proxy.size.height + 8 }
        })
        .swipeActions(edge: .trailing) {
            if swipeGestures {
                Button(role: .destructive) {
                    Task { await model.delete(item) }
                } label: {
                    Label("Löschen", systemImage: "trash")
                }
            }
        }
        .swipeActions(edge: .leading) {
            if swipeGestures {
                Button {
                    sheet = .editItem(item)
                } label: {
                    Label("Bearbeiten", systemImage: "pencil")
                }
                .tint(.blue)
            }
        }
    }

    @ViewBuilder private func sheetContent(_ active: ActiveSheet) -> some View {
        switch active {
        case .settings:
            SettingsView()
        case .add:
            AddItemSheet(openPhoto: { sheet = .photo }, openLibrary: { sheet = .library })
        case .photo:
            PhotoAddSheet()
        case .library:
            LibrarySheet()
        case .newList:
            NewListSheet()
        case .join:
            JoinSheet()
        case .editItem(let item):
            ItemEditSheet(item: item)
        case .viewPhoto(let name):
            FullPhotoView(name: name)
        }
    }
}

extension Text {
    func sectionTitle() -> some View {
        self.font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .textCase(nil)
    }
}

struct ItemRow: View {
    let item: ShoppingItem
    let showsHandle: Bool
    var onDrag: (CGFloat) -> Void = { _ in }
    var onDrop: () -> Void = {}
    let toggle: () -> Void
    let edit: () -> Void
    let remove: () -> Void
    let showPhoto: () -> Void

    var body: some View {
        HStack(spacing: 6) {
            HStack(spacing: 12) {
                badge
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.text)
                        .foregroundStyle(item.done ? .secondary : .primary)
                        .strikethrough(item.done)
                    if let author = item.author, !author.isEmpty {
                        Text("Hinzugefügt von \(author)")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }
                }
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
            .onTapGesture { toggle() }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)

            iconButton("pencil", label: "Bearbeiten", action: edit)
            iconButton("trash", label: "Löschen", action: remove)
            if showsHandle {
                Image(systemName: "line.3.horizontal")
                    .foregroundStyle(.secondary)
                    .frame(width: 36, height: 40)
                    .contentShape(Rectangle())
                    .highPriorityGesture(
                        DragGesture(minimumDistance: 1, coordinateSpace: .global)
                            .onChanged { onDrag($0.translation.height) }
                            .onEnded { _ in onDrop() }
                    )
                    .accessibilityLabel("Verschieben")
            }
        }
    }

    private func iconButton(_ symbol: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .foregroundStyle(.secondary)
                .frame(width: 36, height: 40)
                .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(label)
    }

    @ViewBuilder private var badge: some View {
        if let photo = item.photo {
            PhotoThumb(name: photo.name, useThumb: true, size: 52)
                .onTapGesture { showPhoto() }
                .accessibilityLabel("Foto ansehen")
                .accessibilityAddTraits(.isButton)
        } else if item.done {
            Image(systemName: "checkmark")
                .font(.headline)
                .foregroundStyle(.white)
                .frame(width: 44, height: 44)
                .background(brandGreen, in: Circle())
        } else {
            // No emoji known: first letter, so the column stays aligned.
            Text(item.emoji.flatMap { $0.isEmpty ? nil : $0 } ?? String(item.text.prefix(1)).uppercased())
                .font(.title3)
                .frame(width: 44, height: 44)
                .background(brandGreen.opacity(0.14), in: Circle())
        }
    }
}

/// Opened by the add button: text with suggestions, emoji, photo.
struct AddItemSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let openPhoto: () -> Void
    let openLibrary: () -> Void
    @State private var text = ""
    @State private var showEmoji = false
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 10) {
                        TextField("z. B. Milch, Brot, Äpfel", text: $text, axis: .vertical)
                            .lineLimit(1...3)
                            .submitLabel(.done)
                            .focused($focused)
                            .onSubmit { add() }
                        Button { showEmoji = true } label: { Image(systemName: "face.smiling").font(.title3) }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("Emoji einfügen")
                        Button { openPhoto() } label: { Image(systemName: "camera").font(.title3) }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("Foto hinzufügen")
                    }
                    suggestionRow
                } footer: {
                    Text("Mehrere Artikel mit Komma oder Zeilenumbruch trennen. Ein Emoji am Anfang bestimmt das Symbol.")
                }
                if !model.rememberedPhotos.isEmpty {
                    Section {
                        Button { openLibrary() } label: {
                            Label("Gemerkte Fotos (\(model.rememberedPhotos.count))", systemImage: "photo.stack")
                        }
                    }
                }
            }
            .navigationTitle("Artikel hinzufügen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Abbrechen") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Hinzufügen") { add() }
                        .disabled(text.trimmed.isEmpty || model.isBusy)
                }
            }
            .onAppear { focused = true }
            .sheet(isPresented: $showEmoji) {
                EmojiPickerSheet { emoji in text += emoji }
            }
            .errorAlert()
        }
        .presentationDetents([.medium, .large])
    }

    @ViewBuilder private var suggestionRow: some View {
        let suggestions = Suggestions.suggest(text, words: model.words)
        if !suggestions.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(suggestions) { word in
                        Button {
                            text = Suggestions.apply(word.word, to: text)
                        } label: {
                            Text(((word.emoji ?? "") + " " + word.word).trimmed)
                                .font(.subheadline)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(.thinMaterial, in: Capsule())
                        }
                        .buttonStyle(.borderless)
                    }
                }
            }
        }
    }

    private func add() {
        let value = text.trimmed
        guard !value.isEmpty else { return }
        dismiss()
        Task { await model.addItems(value) }
    }
}

struct ItemEditSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let item: ShoppingItem
    @State private var text = ""
    @State private var showEmoji = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        TextField("Artikel", text: $text)
                        Button { showEmoji = true } label: { Image(systemName: "face.smiling").font(.title3) }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("Emoji einfügen")
                    }
                } footer: {
                    Text("Ohne eigenes Emoji wird das Symbol passend zum Namen gewählt.")
                }
            }
            .navigationTitle("Artikel bearbeiten")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { text = item.text }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Abbrechen") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Speichern") {
                        let value = text
                        Task {
                            await model.edit(item, text: value)
                            if model.errorMessage == nil { dismiss() }
                        }
                    }
                    .disabled(text.trimmed.isEmpty || model.isBusy)
                }
            }
            .sheet(isPresented: $showEmoji) {
                EmojiPickerSheet { emoji in text = emoji + " " + text }
            }
            .errorAlert()
        }
        .presentationDetents([.medium])
    }
}
