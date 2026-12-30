import AVKit
import P2PMediaLoader
import SwiftUI

/// Plays a stream with the Swift example of README.md.
@main
struct ConsumerApp: App {
    @State private var streamPlayer = try! StreamPlayer()

    var body: some Scene {
        WindowGroup {
            VideoPlayer(player: streamPlayer.player)
                .onAppear {
                    streamPlayer.play(URL(string: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8")!)
                }
        }
    }
}
