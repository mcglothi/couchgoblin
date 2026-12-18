import Foundation

let cases = try String(contentsOfFile: "../tests/links.tsv", encoding: .utf8)
for line in cases.split(separator: "\n") where !line.hasPrefix("#") {
    let pair = line.split(separator: "\t")
    precondition(pair.count == 2)
    let result = Pairing(String(pair[1]))?.origin ?? "-"
    precondition(result == pair[0], "Unexpected result for fixture \(line)")
}
let a = Pairing("http://10.0.2.2:18731/#t=demo-cinema")!
let room = Room(id: UUID(), name: "Cinema", origin: a.origin)
let data = try JSONEncoder().encode(room)
precondition(!String(decoding: data, as: UTF8.self).contains("demo-cinema"))
print("Pairing, rejection and saved directory checks passed")
