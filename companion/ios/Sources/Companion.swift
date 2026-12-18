import SwiftUI
import WebKit
import VisionKit

let amber = Color(red: 1, green: 0.73, blue: 0.31)
let charcoal = Color(red: 0.052, green: 0.058, blue: 0.072)

@main
struct Companion: App {
    var body: some Scene {
        WindowGroup { Directory().preferredColorScheme(.dark).tint(amber) }
    }
}

struct Session: Identifiable {
    let id = UUID()
    let room: Room
    let url: URL
}

struct Directory: View {
    @AppStorage("rooms") private var stored = Data()
    @State private var session: Session?
    @State private var adding = false
    @State private var pending: Session?
    @State private var rename: Room?
    @State private var forgetting: Room?
    @State private var failed = false
    @State private var name = ""

    private var rooms: [Room] {
        (try? JSONDecoder().decode([Room].self, from: stored)) ?? []
    }

    private func save(_ updated: [Room]) {
        if let bytes = try? JSONEncoder().encode(updated) { stored = bytes }
    }

    private func pair(_ label: String, _ link: Pairing) {
        var updated = rooms
        let old = updated.first { $0.origin == link.origin }
        let room = Room(id: old?.id ?? UUID(), name: label, origin: link.origin)
        updated.removeAll { $0.id == room.id }
        updated.insert(room, at: 0)
        save(updated)
        pending = Session(room: room, url: link.url)
        adding = false
    }

    private func card(_ room: Room) -> some View {
        HStack {
            Button {
                guard let link = Pairing(room.origin) else { return }
                session = Session(room: room, url: link.url)
            } label: {
                HStack(spacing: 16) {
                    Image(systemName: "tv").font(.title2).foregroundStyle(amber)
                        .frame(width: 52, height: 52).background(amber.opacity(0.1), in: RoundedRectangle(cornerRadius: 15))
                    VStack(alignment: .leading, spacing: 5) {
                        Text(room.name).font(.headline)
                        Text(room.origin.dropFirst(7)).foregroundStyle(.secondary).font(.footnote.monospacedDigit())
                    }
                    Spacer()
                }.contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityHint("Open settings")
            Menu {
                Button("Rename", systemImage: "pencil") { name = room.name; rename = room }
                Button("Forget TV", systemImage: "trash", role: .destructive) { forgetting = room }
            } label: { Image(systemName: "ellipsis").frame(width: 44, height: 48) }
                .accessibilityLabel("Options for " + room.name)
        }.padding(14).background(.white.opacity(0.065), in: RoundedRectangle(cornerRadius: 21))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            Label("COUCHGOBLIN", systemImage: "tv.and.hifispeaker.fill")
                .font(.caption.bold()).tracking(2).foregroundStyle(amber).padding(.top, 22)
            Text("My TVs").font(.largeTitle.bold())
            if rooms.isEmpty {
                Spacer()
                VStack(spacing: 18) {
                    Image(systemName: "qrcode.viewfinder").font(.system(size: 56)).foregroundStyle(amber)
                    Text("Pair your first TV").font(.title2.bold())
                    Text("On your TV, open CouchGoblin Settings and search for Web Configuration. Enable Remote Control and Web Configuration, then scan the code or paste the link.")
                        .foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                }.multilineTextAlignment(.center).padding().frame(maxWidth: .infinity)
                Spacer()
            } else {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(rooms) { room in card(room) }
                    }
                }
            }
            Button { adding = true } label: {
                Label("Add TV", systemImage: "plus").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 10)
            }.buttonStyle(.borderedProminent).foregroundStyle(.black)
        }
        .padding(22).frame(maxWidth: 640, maxHeight: .infinity)
        .frame(maxWidth: .infinity).background(charcoal.ignoresSafeArea())
        .sheet(isPresented: $adding, onDismiss: {
            session = pending
            pending = nil
        }) { PairForm(connect: pair) }
        .fullScreenCover(item: $session) { Editor(session: $0) }
        .alert("Rename TV", isPresented: present($rename), presenting: rename) { room in
            TextField("Room", text: $name)
            Button("Save") {
                let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !clean.isEmpty, !clean.contains("#t=") else { return }
                save(rooms.map { $0.id == room.id ? Room(id: room.id, name: String(clean.prefix(48)), origin: room.origin) : $0 })
            }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Forget TV?", isPresented: present($forgetting), presenting: forgetting) { room in
            Button("Forget", role: .destructive) {
                Task {
                    do {
                        try await WKWebsiteDataStore.remove(forIdentifier: room.id)
                        save(rooms.filter { $0.id != room.id })
                    } catch { failed = true }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: { room in Text("Removes \(room.name) and its pairing data from this phone. TV settings stay intact.") }
        .alert("Couldn’t forget this TV. Close the editor and try again.", isPresented: $failed) { Button("OK") {} }
    }

    private func present(_ room: Binding<Room?>) -> Binding<Bool> {
        Binding(get: { room.wrappedValue != nil }, set: { if !$0 { room.wrappedValue = nil } })
    }
}

struct PairForm: View {
    let connect: (String, Pairing) -> Void
    @Environment(\.dismiss) var dismiss
    @State private var label = ""
    @State private var raw = ""
    @State private var scanning = false
    @State private var invalid = false
    private var clean: String { label.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        NavigationStack {
            Form {
                Section("Room") { TextField("Living room", text: $label) }
                Section {
                    if DataScannerViewController.isSupported && DataScannerViewController.isAvailable {
                        Button("Scan TV code", systemImage: "qrcode.viewfinder") { scanning = true }
                    }
                    SecureField("Paste pairing link", text: $raw).textInputAutocapitalization(.never)
                        .autocorrectionDisabled().keyboardType(.URL)
                    if invalid { Text("Use the Web Configuration link from your TV.").foregroundStyle(.orange) }
                } header: { Text("Web Configuration") } footer: {
                    Text("Use a trusted local network. The TV connection uses unencrypted HTTP. Adding an existing address updates its room.")
                }
                Button("Save and open") {
                    guard let link = Pairing(raw) else { invalid = true; return }
                    connect(String(clean.prefix(48)), link)
                }.disabled(clean.isEmpty || clean.contains("#t=") || raw.isEmpty)
            }.navigationTitle("Add TV")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
                .sheet(isPresented: $scanning) {
                    NavigationStack {
                        QRScanner { value in
                            scanning = false
                            invalid = Pairing(value) == nil
                            raw = invalid ? "" : value
                        }.navigationTitle("Scan TV code").navigationBarTitleDisplayMode(.inline)
                            .toolbar { Button("Cancel") { scanning = false } }
                    }
                }
        }
    }
}

struct QRScanner: UIViewControllerRepresentable {
    let result: (String) -> Void
    class Delegate: NSObject, DataScannerViewControllerDelegate {
        var result: ((String) -> Void)?
        func dataScanner(_ scanner: DataScannerViewController, didAdd items: [RecognizedItem], allItems: [RecognizedItem]) {
            guard case let .barcode(code)? = items.first, let value = code.payloadStringValue else { return }
            scanner.stopScanning()
            result?(value)
            result = nil
        }
    }
    func makeCoordinator() -> Delegate { let d = Delegate(); d.result = result; return d }
    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])])
        scanner.delegate = context.coordinator
        return scanner
    }
    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {
        if !scanner.isScanning {
            do { try scanner.startScanning() }
            catch { DispatchQueue.main.async { result("") } }
        }
    }
}
