import PhotosUI
import AVFoundation
import SwiftUI
import UIKit

/// Photo of an item, loaded with the list code (the server never serves photos without it).
struct PhotoThumb: View {
    @EnvironmentObject private var model: AppModel
    let name: String
    let useThumb: Bool
    let size: CGFloat
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        ZStack {
            Color.secondary.opacity(0.15)
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else if failed {
                Image(systemName: "photo")
                    .foregroundStyle(.secondary)
            } else {
                ProgressView()
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        .task(id: name) {
            image = await model.loadImage(name: name, thumb: useThumb)
            failed = image == nil
        }
    }
}

struct FullPhotoView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let name: String
    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                } else if failed {
                    Text("Foto nicht verfügbar")
                        .foregroundStyle(.white)
                } else {
                    ProgressView().tint(.white)
                }
            }
            .navigationTitle("Foto")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Fertig") { dismiss() }
                }
            }
            .task {
                image = await model.loadImage(name: name, thumb: false)
                failed = image == nil
            }
        }
    }
}

struct CameraPicker: UIViewControllerRepresentable {
    @Binding var image: UIImage?
    @Binding var isPresented: Bool

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker

        init(_ parent: CameraPicker) {
            self.parent = parent
        }

        func imagePickerController(
            _ picker: UIImagePickerController,
            didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
        ) {
            if let picked = info[.originalImage] as? UIImage {
                parent.image = picked
            }
            parent.isPresented = false
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.isPresented = false
        }
    }
}

struct PhotoAddSheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var pickerItem: PhotosPickerItem?
    @State private var image: UIImage?
    @State private var caption = ""
    @State private var remember = false
    @State private var showCamera = false
    @State private var showEmoji = false

    private var cameraAvailable: Bool {
        UIImagePickerController.isSourceTypeAvailable(.camera)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if let image {
                        Image(uiImage: image)
                            .resizable()
                            .scaledToFit()
                            .frame(maxHeight: 260)
                            .frame(maxWidth: .infinity)
                    }
                    PhotosPicker(selection: $pickerItem, matching: .images) {
                        Label("Aus Fotos wählen", systemImage: "photo.on.rectangle")
                    }
                    Button { openCamera() } label: {
                        Label("Foto aufnehmen", systemImage: "camera")
                    }
                }
                Section {
                    HStack {
                        TextField("Beschriftung (optional)", text: $caption)
                        Button { showEmoji = true } label: { Image(systemName: "face.smiling").font(.title3) }
                            .buttonStyle(.borderless)
                            .accessibilityLabel("Emoji einfügen")
                    }
                    Toggle("Foto für später merken", isOn: $remember)
                        .disabled(caption.trimmed.isEmpty)
                } footer: {
                    Text("Fotos werden ohne Ortsdaten auf deinen Server hochgeladen. Gemerkte Fotos lassen sich später mit einem Tipp wieder hinzufügen; dafür braucht das Foto eine Beschriftung.")
                }
            }
            .navigationTitle("Foto hinzufügen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Abbrechen") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Hinzufügen") { upload() }
                        .disabled(image == nil || model.isBusy)
                }
            }
            .onChange(of: pickerItem) { _, item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self),
                       let picked = UIImage(data: data) {
                        image = picked
                    }
                }
            }
            .onChange(of: caption) { _, value in
                if value.trimmed.isEmpty { remember = false }
            }
            .fullScreenCover(isPresented: $showCamera) {
                CameraPicker(image: $image, isPresented: $showCamera)
                    .ignoresSafeArea()
            }
            .sheet(isPresented: $showEmoji) {
                EmojiPickerSheet { emoji in caption += emoji }
            }
            .errorAlert()
        }
    }

    /// Always offered; explains why when the camera cannot be used.
    private func openCamera() {
        guard cameraAvailable else {
            model.errorMessage = loc("Auf diesem Gerät ist keine Kamera verfügbar (im Simulator nicht möglich). Nutze „Aus Fotos wählen“.")
            return
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .denied, .restricted:
            model.errorMessage = loc("Kein Zugriff auf die Kamera. Erlaube ihn in den iOS-Einstellungen unter „Einkaufsliste“.")
        default:
            showCamera = true
        }
    }

    private func upload() {
        guard let image else { return }
        let text = caption
        let keep = remember
        Task {
            if await model.addPhoto(image, caption: text, remember: keep) {
                dismiss()
            }
        }
    }
}

struct LibrarySheet: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var viewing: String?

    var body: some View {
        NavigationStack {
            List {
                if model.rememberedPhotos.isEmpty {
                    ContentUnavailableView(
                        "Keine gemerkten Fotos",
                        systemImage: "photo.stack",
                        description: Text("Beim Hinzufügen eines Fotos mit Beschriftung kannst du es merken.")
                    )
                    .listRowBackground(Color.clear)
                }
                ForEach(model.rememberedPhotos) { photo in
                    HStack(spacing: 12) {
                        PhotoThumb(name: photo.name, useThumb: true, size: 56)
                            .onTapGesture { viewing = photo.name }
                        Text(photo.label)
                        Spacer()
                        Button("Hinzufügen") {
                            Task {
                                if await model.addFromLibrary(photo) { dismiss() }
                            }
                        }
                        .buttonStyle(.borderless)
                        .disabled(model.isBusy)
                    }
                    .swipeActions {
                        Button(role: .destructive) {
                            Task { await model.forget(photo) }
                        } label: {
                            Label("Vergessen", systemImage: "trash")
                        }
                    }
                }
            }
            .navigationTitle("Gemerkte Fotos")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Fertig") { dismiss() }
                }
            }
            .sheet(item: Binding(
                get: { viewing.map { PhotoName(name: $0) } },
                set: { viewing = $0?.name }
            )) { photo in
                FullPhotoView(name: photo.name)
            }
            .errorAlert()
        }
    }
}

private struct PhotoName: Identifiable {
    let name: String
    var id: String { name }
}
