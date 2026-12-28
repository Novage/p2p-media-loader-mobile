import AVFoundation
import P2PMediaLoader

/// What the window shows of the playback.
struct Totals {
    /// The core counts the bytes: without the library, there are no numbers.
    var hasCore = false
    var http: Int64 = 0
    var p2p: Int64 = 0
    var uploaded: Int64 = 0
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
final class Playback: ObservableObject {
    // Not @State of the view: that one needs a part of Xcode.
    @Published var options = Options()
    @Published private(set) var totals = Totals()
    @Published private(set) var events: [String] = []

    let player = AVPlayer()
    private let log = Log()
    // One for each stream: the window asks it for the buffer with P2P off too, and one with the
    // values of the stream before would place the player.
    private lazy var adapter = AVPlayerAdapter(player: player)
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
            DispatchQueue.main.async { self?.note("AirPlay video \(isActive ? "on" : "off")") }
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
            self?.update()
        }
    }

    private func stop() {
        timer?.invalidate()
        player.replaceCurrentItem(with: nil)
        // After the player: it loads through the engine.
        engine?.close()
        engine = nil
        adapter = AVPlayerAdapter(player: player)
        counted = Totals()
        totals = counted
        seconds = 0
    }

    /// Gives the URL for the player.
    private func open(_ url: URL) -> URL {
        let core = CoreConfig()
        core.swarmId = options.swarm.isEmpty ? nil : options.swarm
        do {
            let engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: core))
            self.engine = engine
            listen(to: engine)
            let stream = try engine.openStream(manifestUrl: url.absoluteString, adapter: adapter)
            let local = URL(string: stream.localUrl)
            note("local port \(local?.port ?? 0)")
            return local ?? url
        } catch {
            note("no P2P: \(error)")
            return url
        }
    }
}

// MARK: - The numbers

extension Playback {
    private func listen(to engine: ProxyP2PEngine) {
        on(CoreEventOnChunkDownloaded.shared, of: engine) { this, chunk in
            if chunk.downloadSource == .p2p {
                this.counted.p2p += chunk.bytesLength
            } else {
                this.counted.http += chunk.bytesLength
            }
        }
        on(CoreEventOnChunkUploaded.shared, of: engine) { this, chunk in
            this.counted.uploaded += chunk.bytesLength
        }
        on(CoreEventOnPeerConnect.shared, of: engine) { this, peer in
            this.counted.peers += 1
            this.note("peer connected: \(peer.peerId)")
        }
        on(CoreEventOnPeerClose.shared, of: engine) { this, peer in
            this.counted.peers -= 1
            this.note("peer closed: \(peer.peerId)")
        }
        on(CoreEventOnSegmentLoaded.shared, of: engine) { this, load in
            this.log.write("segment \(load.downloadSource) \(load.bytesLength) \(load.segment.url)")
        }
        on(CoreEventOnSegmentError.shared, of: engine) { this, failure in
            let error = failure.error
            this.note(
                "segment failed, \(failure.downloadSource): \(error.type ?? "") \(error.message)")
        }
        on(CoreEventOnPeerError.shared, of: engine) { this, failure in
            this.note("peer error: \(failure.error.message)")
        }
        on(CoreEventOnTrackerError.shared, of: engine) { this, failure in
            this.note("tracker error: \(failure.error.message)")
        }
        on(CoreEventOnSegmentRegistryMiss.shared, of: engine) { this, miss in
            this.log.write("not known by the core: \(miss.url)")
        }
    }

    /// Calls `body` on the main thread: the core's events come on a thread of the library. After
    /// `close`, the last ones of an engine can still be on their way.
    private func on<Details>(
        _ event: CoreEvent<Details>, of engine: ProxyP2PEngine,
        _ body: @escaping (Playback, Details) -> Void
    ) {
        let listener = EventListener(event: event) { [weak self, weak engine] details in
            DispatchQueue.main.async {
                guard let self, let engine, engine === self.engine else { return }
                body(self, details)
            }
        }
        engine.addEventListener(listener: listener)
    }

    private func observe(_ item: AVPlayerItem) {
        if let stallObserver { NotificationCenter.default.removeObserver(stallObserver) }
        stallObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemPlaybackStalled, object: item, queue: .main
        ) { [weak self] _ in
            self?.counted.stalls += 1
            self?.note("stall")
        }
        statusObserver = item.observe(\.status) { [weak self] item, _ in
            guard item.status == .failed else { return }
            DispatchQueue.main.async {
                // It can name the local URL, whose secret stays out of the log.
                let error = item.error.map { "\($0)" } ?? ""
                self?.note(
                    "the player failed: "
                        + error.replacingOccurrences(
                            of: "p2p:\\w+@", with: "", options: .regularExpression))
            }
        }
    }

    private func update() {
        guard let item = player.currentItem else { return }
        counted.hasCore = engine != nil
        counted.position = item.currentTime().seconds
        counted.buffer = adapter.playbackState().bufferAhead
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

    private func note(_ event: String) {
        log.write(event)
        events.append(event)
        events = events.suffix(50)
    }
}
