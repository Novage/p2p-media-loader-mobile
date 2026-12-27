import AVKit
import SwiftUI

struct DemoView: View {
    @ObservedObject var playback: Playback
    @State private var hasSettings = false

    var body: some View {
        VStack(spacing: 0) {
            PlayerView(player: playback.player)
                .aspectRatio(16 / 9, contentMode: .fit)
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Button("Settings") { hasSettings = true }
                    NumbersView(totals: playback.totals)
                    Text("Events").font(.headline)
                    EventList(events: playback.events)
                }
                .padding()
            }
        }
        .sheet(isPresented: $hasSettings) {
            SettingsView(playback: playback) { hasSettings = false }
        }
    }
}

/// AVKit's view with the player's own controls.
private struct PlayerView: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.player = player
        return controller
    }

    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {}
}
