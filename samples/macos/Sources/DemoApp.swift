import SwiftUI

/// The app, and with it its peer, ends with its window.
final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationShouldTerminateAfterLastWindowClosed(_ app: NSApplication) -> Bool { true }
}

@main
struct DemoApp: App {
    @NSApplicationDelegateAdaptor private var delegate: AppDelegate
    @StateObject private var playback = Playback()

    var body: some Scene {
        WindowGroup("P2P Media Loader") {
            DemoView(playback: playback)
                .onAppear { playback.play() }
        }
        // A second window would start the same playback again.
        .commands { CommandGroup(replacing: .newItem) {} }
    }
}
