import AVFoundation
import SwiftUI

@main
struct DemoApp: App {
    @StateObject private var playback = Playback()

    init() {
        // The sound of a film: also with the switch of the iPhone on silent.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
    }

    var body: some Scene {
        WindowGroup {
            DemoView(playback: playback)
                .onAppear { playback.play() }
        }
    }
}
