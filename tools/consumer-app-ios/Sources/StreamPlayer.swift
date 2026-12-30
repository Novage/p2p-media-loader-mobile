import AVFoundation
import P2PMediaLoader

/// The Swift example of README.md, as it is there.
@MainActor
final class StreamPlayer {
    let player = AVPlayer()
    private let engine: ProxyP2PEngine

    init() throws {
        engine = try ProxyP2PEngine()
    }

    func play(_ url: URL) {
        let stream = engine.openStream(url, player: player)
        player.replaceCurrentItem(with: AVPlayerItem(url: stream.localURL))
        player.play()
    }

    func close() {
        // The player first: it loads through the engine.
        player.replaceCurrentItem(with: nil)
        engine.close()
    }
}
