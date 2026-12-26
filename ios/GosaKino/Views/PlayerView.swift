import SwiftUI
import AVFoundation
import AVKit
import Combine

// MARK: - Quality

enum VideoQuality: String, CaseIterable, Identifiable {
    case auto = "Авто"
    case p240 = "240p"
    case p360 = "360p"
    case p480 = "480p"
    case p720 = "720p"
    case p1080 = "1080p"
    case p1440 = "1440p"
    case p2160 = "2160p"
    var id: String { rawValue }
    /// HLS variant cap. 0 = no cap (auto). For MP4 the server file is fixed,
    /// quality choice has no effect and the UI says so.
    var peakBitRate: Double {
        switch self {
        case .auto: return 0
        case .p240: return 400_000
        case .p360: return 800_000
        case .p480: return 1_400_000
        case .p720: return 2_800_000
        case .p1080: return 5_000_000
        case .p1440: return 10_000_000
        case .p2160: return 20_000_000
        }
    }
}

// MARK: - External WebVTT subtitles (subtitleUrl from catalog)

struct SubtitleCue: Identifiable {
    var id = UUID()
    var start: Double
    var end: Double
    var text: String
}

enum VTTParser {
    static func parse(_ text: String) -> [SubtitleCue] {
        var cues: [SubtitleCue] = []
        let blocks = text.components(separatedBy: "\n\n")
        for block in blocks {
            let lines = block.components(separatedBy: "\n")
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
            guard let timing = lines.first(where: { $0.contains("-->") }) else { continue }
            let parts = timing.components(separatedBy: "-->")
            guard parts.count == 2,
                  let start = timestamp(parts[0]), let end = timestamp(parts[1])
            else { continue }
            let body = lines.filter { $0 != timing && Int($0) == nil }
                .joined(separator: "\n")
            if !body.isEmpty {
                cues.append(SubtitleCue(start: start, end: end, text: body))
            }
        }
        return cues
    }

    private static func timestamp(_ raw: String) -> Double? {
        let cleaned = raw.trimmingCharacters(in: .whitespaces)
            .components(separatedBy: " ").first ?? ""
        let parts = cleaned.replacingOccurrences(of: ",", with: ".")
            .components(separatedBy: ":")
        let nums = parts.compactMap(Double.init)
        guard nums.count == parts.count else { return nil }
        switch nums.count {
        case 3: return nums[0] * 3600 + nums[1] * 60 + nums[2]
        case 2: return nums[0] * 60 + nums[1]
        default: return nil
        }
    }
}

// MARK: - PiP helper

final class PiPHelper: NSObject, AVPictureInPictureControllerDelegate {
    private(set) var controller: AVPictureInPictureController?
    var onActiveChanged: ((Bool) -> Void)?

    var isSupported: Bool { AVPictureInPictureController.isPictureInPictureSupported() }
    var isActive: Bool { controller?.isPictureInPictureActive ?? false }
    var isPossible: Bool { controller?.isPictureInPicturePossible ?? false }

    func attach(playerLayer: AVPlayerLayer) {
        guard isSupported, controller == nil else { return }
        controller = AVPictureInPictureController(playerLayer: playerLayer)
        controller?.delegate = self
        // System decides whether inline PiP is allowed (device, LiveContainer,
        // background mode). We only ask; we never promise it.
        controller?.canStartPictureInPictureAutomaticallyFromInline = true
    }

    func toggle() {
        guard let controller else { return }
        if controller.isPictureInPictureActive {
            controller.stopPictureInPicture()
        } else if controller.isPictureInPicturePossible {
            controller.startPictureInPicture()
        }
    }

    func pictureInPictureControllerDidStartPictureInPicture(
        _ controller: AVPictureInPictureController) { onActiveChanged?(true) }
    func pictureInPictureControllerDidStopPictureInPicture(
        _ controller: AVPictureInPictureController) { onActiveChanged?(false) }
    func pictureInPictureController(
        _ controller: AVPictureInPictureController,
        failedToStartPictureInPictureWithError error: Error) { onActiveChanged?(false) }
}

// MARK: - Player layer view

struct PlayerLayerView: UIViewRepresentable {
    var player: AVPlayer
    var onLayerReady: (AVPlayerLayer) -> Void

    func makeUIView(context: Context) -> PlayerUIView {
        let view = PlayerUIView()
        view.playerLayer.player = player
        view.playerLayer.videoGravity = .resizeAspect // 16:9 целиком, чёрные полосы, видео НЕ обрезается
        view.backgroundColor = .black
        DispatchQueue.main.async { onLayerReady(view.playerLayer) }
        return view
    }
    func updateUIView(_ uiView: PlayerUIView, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
            DispatchQueue.main.async { onLayerReady(uiView.playerLayer) }
        }
    }
}

final class PlayerUIView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

// MARK: - Player model

@MainActor
final class PlayerModel: ObservableObject {
    @Published var isPlaying = false
    @Published var currentSec: Double = 0
    @Published var durationSec: Double = 0
    @Published var rate: Double = 1.0
    @Published var quality: VideoQuality = .auto
    @Published var errorText: String?
    @Published var isBuffering = true
    @Published var audioNames: [String] = []
    @Published var subtitleNames: [String] = []
    @Published var selectedAudio: Int = -1       // -1 = system default
    @Published var selectedSubtitle: Int = -2    // -2 = off, -1 = external VTT, >=0 = embedded
    @Published var externalCues: [SubtitleCue] = []
    @Published var pipActive = false

    let player = AVPlayer()
    let pip = PiPHelper()
    private(set) var episode: Episode?
    private var item: AVPlayerItem?
    private var audibleGroup: AVMediaSelectionGroup?
    private var legibleGroup: AVMediaSelectionGroup?
    private var timer: Timer?
    private var saveCounter = 0
    var onSaveProgress: ((Episode, Double, Double) -> Void)?

    var currentCueText: String? {
        guard selectedSubtitle == -1 else { return nil }
        return externalCues.first { currentSec >= $0.start && currentSec <= $0.end }?.text
    }
    var isHLS: Bool { episode?.isHLS ?? false }

    func load(episode: Episode, url: URL, resumeSec: Double, defaultRate: Double) {
        self.episode = episode
        rate = defaultRate
        errorText = nil
        isBuffering = true
        currentSec = resumeSec
        durationSec = Double(episode.durationMin * 60)
        audioNames = []; subtitleNames = []
        selectedAudio = -1; selectedSubtitle = -2; externalCues = []

        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)

        let newItem = AVPlayerItem(url: url)
        newItem.preferredPeakBitRate = quality.peakBitRate
        // Buffer the whole episode ahead, even while paused: after a
        // pause everything is already in the buffer and seeking flies
        // without any explicit download. The buffer is a cache, not RAM
        // holding the file and not the offline 5 GB store.
        newItem.preferredForwardBufferDuration = 86_400
        newItem.canUseNetworkResourcesForLiveStreamingWhilePaused = true
        item = newItem
        player.replaceCurrentItem(with: newItem)
        player.allowsExternalPlayback = true
        // Start/seek as soon as the first fragments land instead of
        // waiting for a "safe" stall-free buffer.
        player.automaticallyWaitsToMinimizeStalling = false
        if resumeSec > 5 {
            player.seek(to: CMTime(seconds: resumeSec, preferredTimescale: 600))
        }
        player.rate = Float(rate)
        isPlaying = true
        startTimer()
        loadTracks(asset: newItem.asset)
        if let subtitleUrl = episode.subtitleUrl, let subURL = URL(string: subtitleUrl) {
            Task { await loadExternalSubtitles(url: subURL) }
        }
    }

    private func loadTracks(asset: AVAsset) {
        Task {
            if let group = try? await asset.loadMediaSelectionGroup(for: .audible) {
                audibleGroup = group
                audioNames = group.options.enumerated().map { Self.trackName($0.element.displayName, fallback: "Озвучка \($0.offset + 1)") }
                if let selected = item?.selectedMediaOption(in: group),
                   let idx = group.options.firstIndex(of: selected) {
                    selectedAudio = idx
                }
            }
            if let group = try? await asset.loadMediaSelectionGroup(for: .legible) {
                legibleGroup = group
                subtitleNames = group.options.enumerated().map { Self.trackName($0.element.displayName, fallback: "Субтитры \($0.offset + 1)") }
            }
        }
    }

    static func trackName(_ raw: String, fallback: String) -> String {
        let name = raw.trimmingCharacters(in: .whitespaces)
        if name.isEmpty || name.lowercased().contains("unknown") { return fallback }
        return name
    }

    private func loadExternalSubtitles(url: URL) async {
        guard let (data, _) = try? await URLSession.shared.data(from: url),
              let text = String(data: data, encoding: .utf8) else { return }
        externalCues = VTTParser.parse(text)
    }

    private func startTimer() {
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
    }

    private func tick() {
        let time = player.currentTime().seconds
        if time.isFinite { currentSec = time }
        if let duration = item?.duration.seconds, duration.isFinite, duration > 0 {
            durationSec = duration
        }
        isPlaying = player.rate > 0
        isBuffering = item?.isPlaybackBufferEmpty == true
            || item?.status == .unknown
        if item?.status == .failed {
            errorText = item?.error?.localizedDescription
                ?? "Поток не открылся. Проверь ссылку серии на сервере."
            isBuffering = false
        }
        saveCounter += 1
        if saveCounter >= 10 { // every ~5 seconds
            saveCounter = 0
            saveProgress()
        }
    }

    func saveProgress() {
        guard let episode, durationSec > 0 else { return }
        onSaveProgress?(episode, currentSec, durationSec)
    }

    func togglePlay() {
        if player.rate > 0 {
            player.pause()
            isPlaying = false
            saveProgress()
        } else {
            player.rate = Float(rate)
            isPlaying = true
        }
    }

    func seek(to seconds: Double) {
        let clamped = min(max(seconds, 0), max(durationSec, 0))
        // Small tolerance = seek lands on a nearby keyframe instantly
        // (fragments already buffered); zero tolerance stalls the seek
        // until the exact frame is decoded, even without downloading.
        player.seek(to: CMTime(seconds: clamped, preferredTimescale: 600),
                    toleranceBefore: CMTime(seconds: 1, preferredTimescale: 600),
                    toleranceAfter: CMTime(seconds: 1, preferredTimescale: 600))
        currentSec = clamped
    }

    func skip(_ delta: Double) { seek(to: currentSec + delta) }

    func setRate(_ newRate: Double) {
        rate = newRate
        if player.rate > 0 { player.rate = Float(newRate) }
    }

    func setQuality(_ newQuality: VideoQuality) {
        quality = newQuality
        item?.preferredPeakBitRate = newQuality.peakBitRate
    }

    func selectAudio(index: Int) {
        selectedAudio = index
        guard let group = audibleGroup, index >= 0, index < group.options.count
        else { return }
        item?.select(group.options[index], in: group)
    }

    func selectSubtitle(index: Int) {
        selectedSubtitle = index
        guard let group = legibleGroup else { return }
        if index >= 0, index < group.options.count {
            item?.select(group.options[index], in: group)
        } else {
            item?.select(nil, in: group)
        }
    }

    func stop() {
        saveProgress()
        timer?.invalidate()
        timer = nil
        if !pip.isActive {
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
    }
}

// MARK: - Player screen

struct PlayerView: View {
    var series: Series
    var initialEpisode: Episode
    var initialLocalURL: URL?

    @EnvironmentObject private var store: Store
    @EnvironmentObject private var downloads: DownloadService
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = PlayerModel()
    @State private var episode: Episode
    @State private var showControls = true
    @State private var scrubbing = false
    @State private var scrubValue: Double = 0
    @State private var hideTask: Task<Void, Never>?
    @State private var openPanel: PlayerPanel?
    @State private var pickedSeason: Int?
    @State private var selectedQuality: EpisodeQuality?

    enum PlayerPanel { case speed, audio, subtitles, quality, episodes }

    init(series: Series, episode: Episode, localURL: URL?) {
        self.series = series
        self.initialEpisode = episode
        self.initialLocalURL = localURL
        _episode = State(initialValue: episode)
    }

    private var nextEpisode: Episode? { series.nextEpisode(after: episode) }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            PlayerLayerView(player: model.player) { layer in
                model.pip.attach(playerLayer: layer)
            }
            .ignoresSafeArea()

            if let cue = model.currentCueText {
                VStack {
                    Spacer()
                    Text(cue)
                        .font(.headline)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 18).padding(.vertical, 10)
                        .background(.ultraThinMaterial,
                                    in: RoundedRectangle(cornerRadius: 14))
                        .padding(.horizontal, 24)
                        .padding(.bottom, showControls ? 150 : 36)
                }
                .transition(.opacity.combined(with: .offset(y: 14)))
            }

            if model.isBuffering && model.errorText == nil {
                ProgressView().tint(Theme.accent).scaleEffect(1.4)
                    .transition(.opacity.combined(with: .scale(scale: 0.6)))
            }

            if let error = model.errorText {
                VStack(spacing: 12) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.largeTitle).foregroundStyle(Theme.accent)
                    Text("Не удалось открыть серию").font(.headline).foregroundStyle(.white)
                    Text(error).font(.subheadline).foregroundStyle(.white.opacity(0.8))
                        .multilineTextAlignment(.center)
                    Button("Закрыть") { dismiss() }
                        .buttonStyle(.borderedProminent).tint(Theme.accent)
                }
                .padding(28)
                .transition(.opacity.combined(with: .scale(scale: 0.92)))
            } else if showControls {
                controls
                    .transition(.opacity
                        .combined(with: .scale(scale: 0.96))
                        .combined(with: .offset(y: 18)))
            }
        }
        .animation(.spring(response: 0.42, dampingFraction: 0.8),
                   value: showControls)
        .animation(.spring(response: 0.4, dampingFraction: 0.8),
                   value: openPanel)
        .animation(.easeInOut(duration: 0.25), value: model.isBuffering)
        .animation(.easeInOut(duration: 0.25), value: model.currentCueText)
        .statusBarHidden(true)
        .onTapGesture { toggleControls() }
        .onAppear { start(episode: initialEpisode, localURL: initialLocalURL) }
        .onDisappear {
            hideTask?.cancel()
            model.stop()
        }
    }

    private func start(episode newEpisode: Episode, localURL: URL?,
                       quality: EpisodeQuality? = nil, resumeOverride: Double? = nil) {
        episode = newEpisode
        selectedQuality = quality ?? newEpisode.readyQualities.first
        guard let url = localURL ?? downloads.localURL(for: newEpisode.id)
                ?? quality?.stream ?? newEpisode.stream else {
            model.errorText = "У серии нет ссылки на поток."
            return
        }
        let resume = store.progressFor(episodeID: newEpisode.id)
        let resumeSec = resumeOverride ?? ((resume?.isFinished == true) ? 0 : (resume?.positionSec ?? 0))
        let storeRef = store
        let seriesID = series.id
        model.onSaveProgress = { ep, pos, dur in
            storeRef.saveProgress(seriesID: seriesID, episodeID: ep.id,
                                  positionSec: pos, durationSec: dur)
        }
        model.pip.onActiveChanged = { active in model.pipActive = active }
        model.load(episode: newEpisode, url: url, resumeSec: resumeSec,
                   defaultRate: store.defaultSpeed)
        scheduleHide()
    }

    private func toggleControls() {
        if openPanel != nil {
            withAnimation(.spring(response: 0.38, dampingFraction: 0.82)) {
                openPanel = nil
            }
            scheduleHide(); return
        }
        withAnimation(.spring(response: 0.42, dampingFraction: 0.8)) {
            showControls.toggle()
        }
        if showControls { scheduleHide() }
    }

    private func togglePanel(_ panel: PlayerPanel) {
        withAnimation(.spring(response: 0.42, dampingFraction: 0.8)) {
            openPanel = openPanel == panel ? nil : panel
        }
        // While a panel is open the controls must not auto-hide:
        // that timer was closing/pulsating the old speed menu.
        if openPanel != nil { hideTask?.cancel() } else { scheduleHide() }
    }

    private func scheduleHide() {
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            if !Task.isCancelled {
                withAnimation(.easeInOut(duration: 0.38)) {
                    showControls = false
                    openPanel = nil
                }
            }
        }
    }

    private var controls: some View {
        VStack {
            HStack(alignment: .center) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.down")
                        .font(.headline.weight(.bold)).foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .glassCircle()
                }
                .buttonStyle(PressableButtonStyle())
                VStack(alignment: .leading, spacing: 2) {
                    Text(series.title).font(.headline).foregroundStyle(.white).lineLimit(1)
                    Text("\(episode.code) · \(episode.title)")
                        .font(.subheadline).foregroundStyle(.white.opacity(0.8)).lineLimit(1)
                }
                .padding(.horizontal, 14).padding(.vertical, 8)
                .glassPill()
                Spacer()
                if model.pip.isSupported {
                    Button { model.pip.toggle() } label: {
                        Image(systemName: model.pipActive
                              ? "pip.exit" : "pip.enter")
                            .font(.headline).foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .glassCircle(active: model.pipActive)
                    }
                    .buttonStyle(PressableButtonStyle())
                    .accessibilityLabel("Картинка в картинке")
                }
            }
            .padding(.horizontal)
            .padding(.top, 8)

            Spacer()

            HStack(spacing: 38) {
                    Button { model.skip(-10) } label: {
                        Image(systemName: "gobackward.10")
                            .font(.title2).foregroundStyle(.white)
                            .frame(width: 54, height: 54)
                            .glassCircle()
                    }
                    .buttonStyle(PressableButtonStyle())
                    Button { model.togglePlay() } label: {
                        Image(systemName: model.isPlaying ? "pause.fill" : "play.fill")
                            .contentTransition(.symbolEffect(.replace))
                            .font(.system(size: 34, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 72, height: 72)
                            .glassCircle(active: true)
                            .scaleEffect(model.isPlaying ? 1.0 : 1.08)
                            .animation(.spring(response: 0.35, dampingFraction: 0.6),
                                       value: model.isPlaying)
                            .shadow(color: Theme.accent.opacity(0.55), radius: 18)
                    }
                    .buttonStyle(PressableButtonStyle())
                    Button { model.skip(10) } label: {
                        Image(systemName: "goforward.10")
                            .font(.title2).foregroundStyle(.white)
                            .frame(width: 54, height: 54)
                            .glassCircle()
                    }
                    .buttonStyle(PressableButtonStyle())
            }

            Spacer()

            if let openPanel {
                panelView(openPanel)
                    .padding(.vertical, 6)
                    .background(Color.black.opacity(0.45),
                                in: RoundedRectangle(cornerRadius: 18))
                    .padding(.horizontal)
                    .id(openPanel)
                    .transition(.move(edge: .bottom)
                        .combined(with: .opacity)
                        .combined(with: .scale(scale: 0.96, anchor: .bottom)))
            }

            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    Text(formatTime(scrubbing ? scrubValue : model.currentSec))
                        .font(.caption.monospacedDigit()).foregroundStyle(.white)
                    Slider(
                        value: Binding(
                            get: { scrubbing ? scrubValue : model.currentSec },
                            set: { scrubValue = $0 }
                        ),
                        in: 0...max(model.durationSec, 1),
                        onEditingChanged: { editing in
                            scrubbing = editing
                            if editing { hideTask?.cancel() }
                            if !editing {
                                model.seek(to: scrubValue)
                                scheduleHide()
                            }
                        }
                    )
                    .tint(Theme.accent)
                    Text("-" + formatTime(max(model.durationSec
                        - (scrubbing ? scrubValue : model.currentSec), 0)))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(Theme.accentBright)
                }
                .padding(.horizontal, 14).padding(.vertical, 8)
                .glassPill()

                HStack(spacing: 6) {
                    episodesMenu
                    speedMenu
                    audioMenu
                    subtitleMenu
                    qualityMenu
                    if let next = nextEpisode {
                        Button {
                            model.saveProgress()
                            start(episode: next, localURL: nil)
                        } label: {
                            Label("След.", systemImage: "forward.end.fill")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1).fixedSize()
                                .padding(.horizontal, 10).padding(.vertical, 7)
                                .glassPill(active: true)
                        }
                    }
                }
                .font(.caption)
            }
            .padding(.horizontal)
            .padding(.bottom, 16)
        }
        .background(
            LinearGradient(colors: [.black.opacity(0.55), .clear, .black.opacity(0.65)],
                           startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
        )
    }

    // Each control is its own glass pill; choices open as a panel above
    // the row (no system Menu: it pulsated and closed under auto-hide).

    private func panelButton(_ panel: PlayerPanel, title: String,
                             icon: String) -> some View {
        Button { togglePanel(panel) } label: {
            Label(title, systemImage: icon)
                .foregroundStyle(.white)
                .lineLimit(1)
                .padding(.horizontal, 9).padding(.vertical, 7)
                .glassPill(active: openPanel == panel)
        }
        .buttonStyle(PressableButtonStyle())
    }

    private var speedMenu: some View {
        panelButton(.speed, title: String(format: "%.2g×", model.rate),
                    icon: "gauge.with.dots.needle.33percent")
    }
    private var audioMenu: some View {
        panelButton(.audio, title: "Озвучка", icon: "waveform")
    }
    private var subtitleMenu: some View {
        panelButton(.subtitles, title: "Субтитры", icon: "captions.bubble")
    }
    private var qualityMenu: some View {
        panelButton(.quality,
                    title: selectedQuality?.quality ?? episode.quality ?? "Качество",
                    icon: "slider.horizontal.3")
    }

    private var episodesMenu: some View {
        panelButton(.episodes,
                    title: "S\(episode.seasonNumber) · E\(episode.number)",
                    icon: "list.bullet.rectangle")
    }

    /// Выбор сезона и каждой серии отдельно прямо в плеере:
    /// сверху сезоны, ниже серии выбранного сезона, тап — серия играет.
    private var episodesPanel: some View {
        let seasons = series.seasons.sorted { $0.number < $1.number }
        let current = pickedSeason ?? episode.seasonNumber
        let season = seasons.first { $0.number == current } ?? seasons.first
        return VStack(alignment: .leading, spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(seasons) { item in
                        choice(item.displayTitle,
                               selected: item.number == season?.number) {
                            withAnimation(.spring(response: 0.4,
                                                  dampingFraction: 0.8)) {
                                pickedSeason = item.number
                            }
                        }
                    }
                }
                .padding(.horizontal)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach((season?.episodes ?? []).sorted { $0.number < $1.number }) { item in
                        choice("Серия \(item.number)",
                               selected: item.id == episode.id) {
                            model.saveProgress()
                            withAnimation(.easeInOut(duration: 0.3)) {
                                openPanel = nil
                            }
                            start(episode: item, localURL: nil)
                        }
                    }
                }
                .padding(.horizontal)
            }
        }
    }

    @ViewBuilder
    private func panelView(_ panel: PlayerPanel) -> some View {
        if panel == .episodes {
            episodesPanel
        } else {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                switch panel {
                case .episodes:
                    EmptyView()
                case .speed:
                    ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0],
                            id: \.self) { value in
                        choice(String(format: "%.2g×", value),
                               selected: model.rate == value) {
                            model.setRate(value)
                            store.defaultSpeed = value
                            togglePanel(.speed)
                        }
                    }
                case .audio:
                    if model.audioNames.isEmpty {
                        panelNote("Одна дорожка в потоке")
                    } else {
                        ForEach(Array(model.audioNames.enumerated()),
                                id: \.offset) { idx, name in
                            choice(name,
                                   selected: model.selectedAudio == idx) {
                                model.selectAudio(index: idx)
                                togglePanel(.audio)
                            }
                        }
                    }
                case .subtitles:
                    choice("Выкл", selected: model.selectedSubtitle == -2) {
                        model.selectSubtitle(index: -2)
                        togglePanel(.subtitles)
                    }
                    if !model.externalCues.isEmpty {
                        choice("Внешние (VTT)",
                               selected: model.selectedSubtitle == -1) {
                            model.selectSubtitle(index: -1)
                            togglePanel(.subtitles)
                        }
                    }
                    ForEach(Array(model.subtitleNames.enumerated()),
                            id: \.offset) { idx, name in
                        choice(name,
                               selected: model.selectedSubtitle == idx) {
                            model.selectSubtitle(index: idx)
                            togglePanel(.subtitles)
                        }
                    }
                    if model.subtitleNames.isEmpty
                        && model.externalCues.isEmpty {
                        panelNote("Субтитров в потоке нет")
                    }
                case .quality:
                    if episode.readyQualities.isEmpty {
                        panelNote("Качество задано файлом")
                    } else {
                        ForEach(episode.readyQualities) { quality in
                            choice(quality.quality,
                                   selected: selectedQuality?.id == quality.id) {
                                let pos = model.currentSec
                                togglePanel(.quality)
                                start(episode: episode, localURL: nil,
                                      quality: quality, resumeOverride: pos)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal)
            .padding(.vertical, 2)
        }
        }
    }

    private func choice(_ title: String, selected: Bool,
                        action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if selected {
                    Image(systemName: "checkmark")
                        .font(.caption.weight(.bold))
                }
                Text(title).lineLimit(1)
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(selected ? Theme.accentBright : .white)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .glassPill(active: selected)
        }
        .buttonStyle(PressableButtonStyle())
    }

    private func panelNote(_ text: String) -> some View {
        Text(text)
            .font(.subheadline).foregroundStyle(.white.opacity(0.85))
            .lineLimit(1)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .glassPill()
    }
}
