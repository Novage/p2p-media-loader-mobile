import SwiftUI

struct SettingsView: View {
    @ObservedObject var playback: Playback
    var onPlay = {}

    var body: some View {
        Form {
            Picker("Stream", selection: $playback.options.stream) {
                ForEach(Options.streams, id: \.url) { Text($0.name).tag($0.url) }
                if !Options.streams.contains(where: { $0.url == playback.options.stream }) {
                    Text("Other").tag(playback.options.stream)
                }
            }
            .pickerStyle(.menu)
            Group {
                TextField("URL", text: $playback.options.stream)
                TextField("Swarm ID", text: $playback.options.swarm)
            }
            .disableAutocorrection(true)
            #if os(iOS)
            .textInputAutocapitalization(.never)
            #endif
            Picker("Quality", selection: $playback.options.maxHeight) {
                Text("Auto").tag(0)
                Text("At most 720p").tag(720)
                Text("At most 360p").tag(360)
            }
            .pickerStyle(.menu)
            Toggle("P2P", isOn: $playback.options.isP2POn)
            Button("Play with these settings") {
                playback.play()
                onPlay()
            }
        }
    }
}

struct NumbersView: View {
    let totals: Totals

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            row("Player", totals.state + (totals.height > 0 ? ", \(totals.height)p" : ""))
            row("Buffer", String(format: "%.1f s", totals.buffer))
            row("Behind live", totals.delay.map { String(format: "%.1f s", $0) } ?? "–")
            row("Stalls", "\(totals.stalls)")
            row("AirPlay video", totals.isAirPlay ? "on" : "off")
            Divider()
            row("From HTTP", totals.hasCore ? size(totals.http) : "–")
            row("From peers", totals.hasCore ? size(totals.p2p) : "–")
            row("To peers", totals.hasCore ? size(totals.uploaded) : "–")
            row("Peers", "\(totals.peers)")
        }
    }

    private func row(_ name: String, _ value: String) -> some View {
        HStack {
            Text(name).foregroundColor(.secondary)
            Spacer()
            Text(value).monospacedDigit()
        }
    }

    private func size(_ bytes: Int64) -> String {
        String(format: "%.1f MB", Double(bytes) / 1_000_000)
    }
}

struct EventList: View {
    let events: [String]

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 2) {
            ForEach(Array(events.enumerated().reversed()), id: \.offset) {
                Text($0.element).font(.caption).textSelection(.enabled)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
