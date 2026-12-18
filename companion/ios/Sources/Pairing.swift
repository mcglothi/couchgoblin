import Foundation

struct Pairing {
    let origin: String
    let url: URL

    init?(_ input: String) {
        let raw = input.trimmingCharacters(in: .whitespacesAndNewlines)
        let pattern = #"\Ahttp://([0-9]{1,3}\.){3}[0-9]{1,3}:[1-9][0-9]{0,4}(?:/(?:#t=[A-Za-z0-9_-]{1,256})?)?\z"#
        guard raw.utf8.count < 560, raw.range(of: pattern, options: .regularExpression) != nil,
              let url = URL(string: raw), let host = url.host, let port = url.port,
              (1...65535).contains(port) else { return nil }
        let bytes = host.split(separator: ".").compactMap { UInt8($0) }
        guard bytes.count == 4, bytes[0] == 10 || (bytes[0] == 172 && (16...31).contains(bytes[1]))
            || (bytes[0] == 192 && bytes[1] == 168) else { return nil }
        origin = "http://" + bytes.map(String.init).joined(separator: ".") + ":\(port)"
        guard raw.split(separator: "#").first.map(String.init) == origin ||
              raw.split(separator: "#").first.map(String.init) == origin + "/" else { return nil }
        self.url = url
    }
}

struct Room: Identifiable, Codable {
    let id: UUID
    var name: String
    let origin: String
}
