import SwiftUI

/// The options of the command line, such as `-stream <url> -swarm <id> -p2p NO`: UserDefaults reads
/// them.
struct Options {
    static let streams = [
        ("BBB live", "https://live.novage.workers.dev/bbb/live.m3u8"),
        ("BBB VOD", "https://live.novage.workers.dev/bbb/vod.m3u8"),
        ("Mux VOD", "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"),
    ]

    var stream = UserDefaults.standard.string(forKey: "stream") ?? streams[0].1
    /// Empty: the URL of the stream names the swarm, as on a web page.
    var swarm = UserDefaults.standard.string(forKey: "swarm") ?? ""
    var isP2POn = UserDefaults.standard.object(forKey: "p2p") == nil
        || UserDefaults.standard.bool(forKey: "p2p")
    /// The most lines of the picture; 0 for each quality. One quality is one swarm.
    var maxHeight = UserDefaults.standard.integer(forKey: "maxHeight")
}

@main
struct DemoApp: App {
    @StateObject private var playback = Playback()

    var body: some Scene {
        WindowGroup("P2P Media Loader") {
            DemoView(playback: playback)
                .onAppear { playback.play() }
        }
    }
}
