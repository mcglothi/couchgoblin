import SwiftUI

/// Fork: shown for CouchGoblin screens that only exist in the Android app so far.
struct UnavailableOnTVView: View {
    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "hammer")
                .font(.system(size: 56))
                .foregroundStyle(.secondary)
            Text("Not on this device yet")
                .font(.title2)
            Text("This CouchGoblin screen is only in the Android app for now.")
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
