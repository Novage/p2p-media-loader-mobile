import AVKit
import SwiftUI

struct DemoView: View {
    @ObservedObject var playback: Playback

    var body: some View {
        HSplitView {
            PlayerView(player: playback.player)
                .frame(minWidth: 800, maxWidth: .infinity, minHeight: 600, maxHeight: .infinity)
            VStack(alignment: .leading, spacing: 16) {
                SettingsView(playback: playback)
                NumbersView(totals: playback.totals)
                Text("Events").font(.headline)
                ScrollView { EventList(events: playback.events) }
            }
            .padding()
            .frame(minWidth: 320, idealWidth: 360, maxWidth: 480)
        }
    }
}

/// AVKit's view with the player's own controls.
private struct PlayerView: NSViewRepresentable {
    let player: AVPlayer

    func makeNSView(context: Context) -> AVPlayerView {
        let view = AVPlayerView()
        view.player = player
        view.showsFullScreenToggleButton = true
        return view
    }

    func updateNSView(_ view: AVPlayerView, context: Context) {}
}
