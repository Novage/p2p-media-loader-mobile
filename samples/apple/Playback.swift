import AVFoundation
import P2PMediaLoader

/// What the window shows of the playback.
struct Totals {
    /// The core counts the bytes: without the library, there are no numbers.
    var hasCore = false
    var http = 0
    var p2p = 0
    var uploaded = 0
    var peers = 0
    var stalls = 0
    var position = 0.0
    var buffer = 0.0
    /// How far the playback is behind the live edge, in seconds; nil for a VOD.
    var delay: Double?
    var height = 0
    var state = "stopped"
    /// AirPlay of the video itself. Mirroring of the screen does not count.
    var isAirPlay = false
}

/// Plays one stream after another in one AVPlayer, with the library or without it.
@MainActor
final class Playback: ObservableObject {
    // Not @State of the view: that one needs a part of Xcode.
    @Published var options = Options()
    @Published private(set) var totals = Totals()
    @Published private(set) var events: [String] = []

    let player = AVPlayer()
    private let log = Log()
    private var engine: ProxyP2PEngine?
    // The events come much more often than the window needs them.
    private var counted = Totals()
    private var timer: Timer?
    private var seconds = 0
    private var stallObserver: NSObjectProtocol?
    private var statusObserver: NSKeyValueObservation?
    private var airPlayObserver: NSKeyValueObservation?

    init() {
        airPlayObserver = player.observe(\.isExternalPlaybackActive) { [weak self] player, _ in
            let isActive = player.isExternalPlaybackActive
            Task { @MainActor [weak self] in
                self?.note("AirPlay video \(isActive ? "on" : "off")")
            }
        }
    }

    func play() {
        stop()
        guard let url = URL(string: options.stream) else { return note("not a URL") }
        note("play \(options.stream) p2p \(options.isP2POn) swarm \(options.swarm)")
        let item = AVPlayerItem(url: options.isP2POn ? open(url) : url)
        if options.maxHeight > 0 {
            item.preferredMaximumResolution = CGSize(
                width: (options.maxHeight * 16 + 8) / 9, height: options.maxHeight)
        }
        observe(item)
        player.isMuted = options.isMuted
        // Else iOS pauses a video when the screen locks.
        player.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
        player.replaceCurrentItem(with: item)
        player.play()
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            // A timer calls on the thread that made it.
            MainActor.assumeIsolated { self?.update() }
        }
    }

    private func stop() {
        timer?.invalidate()
        player.replaceCurrentItem(with: nil)
        // After the player: it loads through the engine.
        engine?.close()
        engine = nil
        counted = Totals()
        totals = counted
        seconds = 0
    }

    /// Gives the URL for the player.
    private func open(_ url: URL) -> URL {
        var config = CoreConfig()
        config.swarmId = options.swarm.isEmpty ? nil : options.swarm
        do {
            let engine = try ProxyP2PEngine(config: config)
            self.engine = engine
            listen(to: engine)
            let stream = engine.openStream(url, player: player)
            note("local port \(stream.localURL.port ?? 0)")
            return stream.localURL
        } catch {
            note("no P2P: \(error.localizedDescription)")
            return url
        }
    }
}

// MARK: - The numbers

extension Playback {
    private func listen(to engine: ProxyP2PEngine) {
        engine.on(.chunkDownloaded) { [weak self] chunk in
            if chunk.downloadSource == .p2p {
                self?.counted.p2p += chunk.bytesLength
            } else {
                self?.counted.http += chunk.bytesLength
            }
        }
        engine.on(.chunkUploaded) { [weak self] in self?.counted.uploaded += $0.bytesLength }
        engine.on(.peerConnect) { [weak self] peer in
            self?.counted.peers += 1
            self?.note("peer connected: \(peer.peerId)")
        }
        engine.on(.peerClose) { [weak self] peer in
            self?.counted.peers -= 1
            self?.note("peer closed: \(peer.peerId)")
        }
        engine.on(.segmentLoaded) { [weak self] load in
            self?.log.write(
                "segment \(load.downloadSource) \(load.bytesLength) \(load.segment.url)")
        }
        engine.on(.segmentError) { [weak self] failure in
            let error = failure.error
            self?.note(
                "segment failed, \(failure.downloadSource): \(error.type ?? "") \(error.message)")
        }
        engine.on(.peerError) { [weak self] in self?.note("peer error: \($0.error.message)") }
        engine.on(.trackerError) { [weak self] in
            self?.note("tracker error: \($0.error.message)")
        }
        engine.on(.segmentRegistryMiss) { [weak self] in
            self?.log.write("not known by the core: \($0.url)")
        }
    }

    private func observe(_ item: AVPlayerItem) {
        if let stallObserver { NotificationCenter.default.removeObserver(stallObserver) }
        stallObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemPlaybackStalled, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.counted.stalls += 1
                self?.note("stall")
            }
        }
        statusObserver = item.observe(\.status) { [weak self] item, _ in
            guard item.status == .failed else { return }
            // It can name the local URL, whose secret stays out of the log.
            let error = (item.error.map { "\($0)" } ?? "").replacingOccurrences(
                of: "p2p:\\w+@", with: "", options: .regularExpression)
            Task { @MainActor [weak self] in self?.note("the player failed: \(error)") }
        }
    }

    private func update() {
        guard let item = player.currentItem else { return }
        counted.hasCore = engine != nil
        counted.position = item.currentTime().seconds
        counted.buffer = bufferAhead(of: item)
        counted.height = Int(item.presentationSize.height)
        // The playlist names the time of each segment; a VOD has none, or an old one.
        counted.delay = item.duration.isIndefinite
            ? item.currentDate().map { Date().timeIntervalSince($0) } : nil
        counted.isAirPlay = player.isExternalPlaybackActive
        switch player.timeControlStatus {
        case .playing: counted.state = "plays"
        case .paused: counted.state = "paused"
        default: counted.state = "waits"
        }
        totals = counted
        seconds += 1
        if seconds % 10 == 0 { log.write("totals \(counted)") }
    }

    /// The seconds that the player has after its position, without a gap.
    private func bufferAhead(of item: AVPlayerItem) -> Double {
        let now = item.currentTime().seconds
        return item.loadedTimeRanges.map(\.timeRangeValue)
            .filter { $0.start.seconds <= now + 0.1 }
            .map { $0.end.seconds - now }.reduce(0, max)
    }

    private func note(_ event: String) {
        log.write(event)
        events.append(event)
        events = events.suffix(50)
    }
}
