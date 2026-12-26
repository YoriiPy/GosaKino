import SwiftUI
import AVFoundation
import AVKit
import Combine

// MARK: - Quality

enum VideoQuality: String, CaseIterable, Identifiable {
    case auto = "Авто"
    case p360 = "360p"
    case p480 = "480p"
    case p720 = "720p"
    case p1080 = "1080p"
    var id: String { rawValue }
    /// HLS variant cap. 0 = no cap (auto). For MP4 the server file is fixed,
    /// quality choice has no effect and the UI says so.
    var peakBitRate: Double {
        switch self {
        case .auto: return 0
        case .p360: return 800_000
        case .p480: return 1_400_000
        case .p720: return 2_800_000
        case .p1080: return 5_000_000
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
        view.playerLayer.videoGravity = .resizeAspect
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
        item = newItem
        player.replaceCurrentItem(with: newItem)
        player.allowsExternalPlayback = true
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
                audioNames = group.options.map(\.displayName)
                if let selected = item?.selectedMediaOption(in: group),
                   let idx = group.options.firstIndex(of: selected) {
                    selectedAudio = idx
                }
            }
            if let group = try? await asset.loadMediaSelectionGroup(for: .legible) {
                legibleGroup = group
                subtitleNames = group.options.map(\.displayName)
            }
        }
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
        player.seek(to: CMTime(seconds: clamped, preferredTimescale: 600),
                    toleranceBefore: .zero, toleranceAfter: .zero)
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
            }

            if model.isBuffering && model.errorText == nil {
                ProgressView().tint(Theme.accent).scaleEffect(1.4)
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
            } else if showControls {
                controls
            }
        }
        .statusBarHidden(true)
        .onTapGesture { toggleControls() }
        .onAppear { start(episode: initialEpisode, localURL: initialLocalURL) }
        .onDisappear {
            hideTask?.cancel()
            model.stop()
        }
    }

    private func start(episode newEpisode: Episode, localURL: URL?) {
        episode = newEpisode
        guard let url = localURL ?? downloads.localURL(for: newEpisode.id)
                ?? newEpisode.stream else {
            model.errorText = "У серии нет ссылки на поток."
            return
        }
        let resume = store.progressFor(episodeID: newEpisode.id)
        let resumeSec = (resume?.isFinished == true) ? 0 : (resume?.positionSec ?? 0)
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
        withAnimation { showControls.toggle() }
        if showControls { scheduleHide() }
    }

    private func scheduleHide() {
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            if !Task.isCancelled {
                withAnimation { showControls = false }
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
                .buttonStyle(.plain)
                VStack(alignment: .leading, spacing: 2) {
                    Text(series.title).font(.headline).foregroundStyle(.white).lineLimit(1)
                    Text("\(episode.code) · \(episode.title)")
                        .font(.subheadline).foregroundStyle(.white.opacity(0.8)).lineLimit(1)
                }
                Spacer()
                if model.pip.isSupported {
                    Button { model.pip.toggle() } label: {
                        Image(systemName: model.pipActive
                              ? "pip.exit" : "pip.enter")
                            .font(.headline).foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .glassCircle(active: model.pipActive)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Картинка в картинке")
                }
            }
            .padding(.horizontal, 14).padding(.vertical, 10)
            .glassEffect(.regular, in: Capsule())
            .padding(.horizontal)
            .padding(.top, 8)

            Spacer()

            GlassEffectContainer(spacing: 26) {
                HStack(spacing: 26) {
                    Button { model.skip(-10) } label: {
                        Image(systemName: "gobackward.10")
                            .font(.title2).foregroundStyle(.white)
                            .frame(width: 62, height: 62)
                            .glassCircle()
                    }
                    .buttonStyle(.plain)
                    Button { model.togglePlay() } label: {
                        Image(systemName: model.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 34, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 84, height: 84)
                            .glassCircle(active: true)
                            .shadow(color: Theme.accent.opacity(0.55), radius: 18)
                    }
                    .buttonStyle(.plain)
                    Button { model.skip(10) } label: {
                        Image(systemName: "goforward.10")
                            .font(.title2).foregroundStyle(.white)
                            .frame(width: 62, height: 62)
                            .glassCircle()
                    }
                    .buttonStyle(.plain)
                }
            }

            Spacer()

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
                            if !editing { model.seek(to: scrubValue) }
                        }
                    )
                    .tint(Theme.accent)
                    Text("-" + formatTime(max(model.durationSec
                        - (scrubbing ? scrubValue : model.currentSec), 0)))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(Theme.accentBright)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                  HStack(spacing: 10) {
                    speedMenu
                    audioMenu
                    subtitleMenu
                    qualityMenu
                    Spacer()
                    if let next = nextEpisode {
                        Button {
                            model.saveProgress()
                            start(episode: next, localURL: nil)
                        } label: {
                            Label("Следующая", systemImage: "forward.end.fill")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 13).padding(.vertical, 8)
                                .glassPill(active: true)
                        }
                    }
                  }
                  .padding(.vertical, 2)
                }
                .font(.subheadline)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 24))
            .padding(.horizontal)
            .padding(.bottom, 16)
        }
        .background(
            LinearGradient(colors: [.black.opacity(0.55), .clear, .black.opacity(0.65)],
                           startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea()
        )
    }

    private var speedMenu: some View {
        Menu {
            ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0], id: \.self) { value in
                Button {
                    model.setRate(value)
                    store.defaultSpeed = value
                } label: {
                    if model.rate == value {
                        Label("\(value, specifier: "%.2g")×", systemImage: "checkmark")
                    } else {
                        Text("\(value, specifier: "%.2g")×")
                    }
                }
            }
        } label: {
            Label("\(model.rate, specifier: "%.2g")×", systemImage: "gauge.with.dots.needle.33percent")
                .foregroundStyle(.white)
                .padding(.horizontal, 11).padding(.vertical, 7)
                .glassPill()
        }
    }

    private var audioMenu: some View {
        Menu {
            if model.audioNames.isEmpty {
                Text("Одна дорожка в потоке")
            } else {
                ForEach(Array(model.audioNames.enumerated()), id: \.offset) { idx, name in
                    Button { model.selectAudio(index: idx) } label: {
                        if model.selectedAudio == idx {
                            Label(name, systemImage: "checkmark")
                        } else { Text(name) }
                    }
                }
            }
        } label: {
            Label("Озвучка", systemImage: "waveform").foregroundStyle(.white)
                .padding(.horizontal, 11).padding(.vertical, 7)
                .glassPill()
        }
    }

    private var subtitleMenu: some View {
        Menu {
            Button { model.selectSubtitle(index: -2) } label: {
                if model.selectedSubtitle == -2 {
                    Label("Выкл", systemImage: "checkmark")
                } else { Text("Выкл") }
            }
            if !model.externalCues.isEmpty {
                Button { model.selectSubtitle(index: -1) } label: {
                    if model.selectedSubtitle == -1 {
                        Label("Внешние (VTT)", systemImage: "checkmark")
                    } else { Text("Внешние (VTT)") }
                }
            }
            ForEach(Array(model.subtitleNames.enumerated()), id: \.offset) { idx, name in
                Button { model.selectSubtitle(index: idx) } label: {
                    if model.selectedSubtitle == idx {
                        Label(name, systemImage: "checkmark")
                    } else { Text(name) }
                }
            }
            if model.subtitleNames.isEmpty && model.externalCues.isEmpty {
                Text("Субтитров в потоке нет")
            }
        } label: {
            Label("Субтитры", systemImage: "captions.bubble").foregroundStyle(.white)
                .padding(.horizontal, 11).padding(.vertical, 7)
                .glassPill()
        }
    }

    private var qualityMenu: some View {
        Menu {
            ForEach(VideoQuality.allCases) { quality in
                Button { model.setQuality(quality) } label: {
                    if model.quality == quality {
                        Label(quality.rawValue, systemImage: "checkmark")
                    } else { Text(quality.rawValue) }
                }
            }
            if !model.isHLS {
                Text("MP4: качество задано файлом на сервере")
            }
        } label: {
            Label(model.quality.rawValue, systemImage: "slider.horizontal.3")
                .foregroundStyle(.white)
                .padding(.horizontal, 11).padding(.vertical, 7)
                .glassPill()
        }
    }
}
