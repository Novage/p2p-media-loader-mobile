import AVFoundation
import P2PMediaLoader

/// What the window shows of the playback.
struct Totals {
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

    func play() {
        stop()
        guard let url = URL(string: options.stream) else { return note("not a URL") }
        note("play \(options.stream) p2p \(options.isP2POn) swarm \(options.swarm)")
        let item = AVPlayerItem(url: options.isP2POn ? open(url) : url)
        if options.maxHeight > 0 {
            item.preferredMaximumResolution = CGSize(width: 10_000, height: options.maxHeight)
        }
        observe(item)
        player.isMuted = options.isMuted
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
            note("local URL \(stream.localUrl)")
            return URL(string: stream.localUrl) ?? url
        } catch {
            note("no P2P: \(error)")
            return url
        }
    }
}

// MARK: - The numbers

extension Playback {
    private func listen(to engine: ProxyP2PEngine) {
        on(engine, CoreEventOnChunkDownloaded.shared) { (chunk: ChunkDownloadedDetails) in
            if chunk.downloadSource == .p2p {
                self.counted.p2p += chunk.bytesLength
            } else {
                self.counted.http += chunk.bytesLength
            }
        }
        on(engine, CoreEventOnChunkUploaded.shared) { (chunk: ChunkUploadedDetails) in
            self.counted.uploaded += chunk.bytesLength
        }
        on(engine, CoreEventOnPeerConnect.shared) { (peer: PeerDetails) in
            self.counted.peers += 1
            self.note("peer connected: \(peer.peerId)")
        }
        on(engine, CoreEventOnPeerClose.shared) { (peer: PeerDetails) in
            self.counted.peers -= 1
            self.note("peer closed: \(peer.peerId)")
        }
        on(engine, CoreEventOnSegmentLoaded.shared) { (load: SegmentLoadDetails) in
            self.log.write("segment \(load.downloadSource) \(load.bytesLength) \(load.segment.url)")
        }
        on(engine, CoreEventOnSegmentError.shared) { (failure: SegmentErrorDetails) in
            self.note("segment failed, \(failure.downloadSource): \(failure.error.message)")
        }
        on(engine, CoreEventOnPeerError.shared) { (failure: PeerErrorDetails) in
            self.note("peer error: \(failure.error.message)")
        }
        on(engine, CoreEventOnTrackerError.shared) { (failure: TrackerErrorDetails) in
            self.note("tracker error: \(failure.error.message)")
        }
        on(engine, CoreEventOnSegmentRegistryMiss.shared) { (miss: SegmentRegistryMissDetails) in
            self.log.write("not known by the core: \(miss.url)")
        }
    }

    /// The core's events come on a thread of the library. After `close`, the last ones can still
    /// be on their way to the main thread.
    private func on<Event: AnyObject, Details>(
        _ engine: ProxyP2PEngine, _ event: Event, _ body: @escaping (Details) -> Void
    ) {
        let listener = Listener { [weak self, weak engine] details in
            DispatchQueue.main.async {
                guard let self, let engine, engine === self.engine else { return }
                if let details = details as? Details { body(details) }
            }
        }
        engine.addEventListener(
            event: unsafeDowncast(event, to: CoreEvent<AnyObject>.self), listener: listener)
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
                self?.note("the player failed: \(item.error.map { "\($0)" } ?? "")")
            }
        }
    }

    private func update() {
        guard let item = player.currentItem else { return }
        counted.position = item.currentTime().seconds
        counted.buffer = adapter.playbackState().bufferAhead
        counted.height = Int(item.presentationSize.height)
        // The playlist names the time of each segment; a VOD has none, or an old one.
        counted.delay = item.duration.isIndefinite
            ? item.currentDate().map { Date().timeIntervalSince($0) } : nil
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

private final class Listener: CoreEventListener {
    private let body: (Any?) -> Void

    init(_ body: @escaping (Any?) -> Void) {
        self.body = body
    }

    func onEvent(details: Any?) {
        body(details)
    }
}
