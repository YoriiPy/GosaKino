import SwiftUI

/// Series page: backdrop hero, poster + meta, glass actions
/// (play / list / favorite / bell), seasons and episode rows
/// with progress and offline download, similar titles.
struct SeriesDetailView: View {
    var series: Series
    @EnvironmentObject private var store: Store
    @EnvironmentObject private var downloads: DownloadService
    @EnvironmentObject private var catalog: CatalogService
    @State private var seasonNumber: Int
    @State private var playback: PlaybackRequest?
    @State private var notice: String?
    @State private var descriptionExpanded = false
    @State private var episodesReversed = false
    @State private var showEditor = false

    init(series: Series) {
        self.series = series
        _seasonNumber = State(initialValue: series.seasons.first?.number ?? 1)
    }

    private var season: Season? {
        series.seasons.first { $0.number == seasonNumber } ?? series.seasons.first
    }

    private var similar: [Series] {
        catalog.series
            .filter { $0.id != series.id
                && !Set($0.genres).isDisjoint(with: series.genres) }
            .sorted { $0.rating > $1.rating }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                hero
                actions
                    .padding(.horizontal, 18)
                if let notice {
                    Text(notice)
                        .font(.footnote).foregroundStyle(Theme.accentBright)
                        .padding(12)
                        .glassCard(radius: 14)
                        .padding(.horizontal, 18)
                }
                metaPills
                if !series.description.isEmpty { descriptionBlock }
                infoCard
                seasonsBlock
                if !similar.isEmpty { similarRail }
            }
            .padding(.bottom, 36)
            .animation(.spring(response: 0.45, dampingFraction: 0.82),
                       value: seasonNumber)
            .animation(.spring(response: 0.4, dampingFraction: 0.85),
                       value: descriptionExpanded)
        }
        .background(AmbientBackground())
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .fullScreenCover(item: $playback) { request in
            PlayerView(series: request.series, episode: request.episode,
                       localURL: request.localURL)
        }
        .sheet(isPresented: $showEditor) {
            NavigationStack { AdminView() }
        }
    }

    // MARK: Hero

    private var hero: some View {
        ZStack(alignment: .bottomLeading) {
            BackdropView(urlString: series.backdropUrl ?? series.posterUrl,
                         title: series.title, height: 360)
            LinearGradient(
                colors: [.black.opacity(0.45), .clear, .black.opacity(0.55), .black],
                startPoint: .top, endPoint: .bottom)
            Theme.heroGlow.opacity(0.5)

            HStack(alignment: .bottom, spacing: 16) {
                PosterView(urlString: series.posterUrl, title: series.title,
                           width: 112, height: 160)
                VStack(alignment: .leading, spacing: 7) {
                    HStack(spacing: 8) {
                        if series.isNew { NewBadge() }
                        if let status = series.statusTitle {
                            MetaPill(text: status,
                                     icon: "antenna.radiowaves.left.and.right")
                        }
                    }
                    Text(series.title)
                        .font(.system(size: 28, weight: .black, design: .rounded))
                        .foregroundStyle(.white)
                        .lineLimit(3)
                        .shadow(color: .black.opacity(0.6), radius: 8, y: 2)
                    if let original = series.originalTitle, !original.isEmpty {
                        Text(original)
                            .font(.subheadline).foregroundStyle(.white.opacity(0.75))
                            .lineLimit(1)
                    }
                    Text(heroMeta)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.9))
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 16)
        }
        .frame(height: 360)
        .clipped()
    }

    private var heroMeta: String {
        [series.year > 0 ? String(series.year) : nil,
         series.rating > 0 ? String(format: "★ %.1f", series.rating) : nil,
         "\(series.seasons.count) сез. · \(series.episodeCount) сер."]
            .compactMap { $0 }.joined(separator: "  •  ")
    }

    // MARK: Actions

    private var actions: some View {
        VStack(spacing: 12) {
            HStack(spacing: 12) {
                if let episode = store.resumeEpisode(for: series) {
                    Button { play(episode) } label: {
                        let started = store.progressFor(episodeID: episode.id)?
                            .isStarted == true
                        Label(started ? "Продолжить \(episode.code)"
                                      : "Смотреть \(episode.code)",
                              systemImage: "play.fill")
                            .font(.headline)
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 13)
                    }
                    .buttonStyle(.glassProminent)
                    .tint(Theme.accent)
                }
                iconButton(
                    icon: store.isFavorite(series.id) ? "heart.fill" : "heart",
                    active: store.isFavorite(series.id),
                    label: "В избранное"
                ) { store.toggleFavorite(series.id) }
                iconButton(
                    icon: store.isNotifyOn(series.id) ? "bell.fill" : "bell",
                    active: store.isNotifyOn(series.id),
                    label: "Уведомлять о новых сериях через бота"
                ) { Task { await toggleNotify() } }
            }
            HStack(spacing: 12) {
                if store.isAdmin {
                    Button { showEditor = true } label: {
                        Label("Редактор", systemImage: "pencil.and.list.clipboard")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .padding(.horizontal, 14).padding(.vertical, 10)
                            .glassPill(active: true)
                    }
                    .buttonStyle(PressableButtonStyle())
                }
                WatchStatusMenu(series: series)
                if let next = series.nextDate, series.isOngoing {
                    Label("Новая серия \(formatDateShort(next))",
                          systemImage: "calendar.badge.clock")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Theme.accentBright)
                        .lineLimit(1)
                }
                Spacer()
            }
        }
    }

    private func iconButton(icon: String, active: Bool, label: String,
                            action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.headline)
                .foregroundStyle(active ? Theme.accentBright : .white)
                .frame(width: 52, height: 52)
                .glassCircle(active: active)
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityLabel(label)
    }

    private func play(_ episode: Episode) {
        playback = PlaybackRequest(
            series: series, episode: episode,
            localURL: downloads.localURL(for: episode.id))
    }

    private func toggleNotify() async {
        let turningOn = !store.isNotifyOn(series.id)
        store.toggleNotify(series.id)
        guard store.notificationsEnabled else {
            notice = "Подписка сохранена локально. Уведомления выключены в настройках профиля."
            return
        }
        guard let account = store.currentAccount else { return }
        notice = await NotificationService.sendToBot(
            endpoint: store.botEndpoint,
            event: .init(event: turningOn ? "subscribe" : "unsubscribe",
                         inviteCode: account.inviteCode,
                         accountName: account.name,
                         seriesID: series.id, seriesTitle: series.title,
                         episodeID: nil))
    }

    // MARK: Meta, description, info

    private var metaPills: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    if series.rating > 0 {
                        MetaPill(text: String(format: "%.1f", series.rating),
                                 icon: "star.fill", pink: true)
                    }
                    if series.year > 0 {
                        MetaPill(text: String(series.year), icon: "calendar")
                    }
                    ForEach(series.genres, id: \.self) { genre in
                        MetaPill(text: genre)
                    }
                    if let weekday = series.scheduleWeekday, series.isOngoing {
                        MetaPill(text: "выходит: \(weekdayName(weekday).lowercased())",
                                 icon: "clock.fill")
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 4)
            }
        }
    }

    private var descriptionBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            SectionHeader(title: "Описание")
            Text(series.description)
                .font(.body)
                .foregroundStyle(.white.opacity(0.9))
                .lineLimit(descriptionExpanded ? nil : 4)
            Button(descriptionExpanded ? "Свернуть" : "Читать полностью") {
                withAnimation { descriptionExpanded.toggle() }
            }
            .font(.subheadline.weight(.bold))
            .foregroundStyle(Theme.accentBright)
            .buttonStyle(PressableButtonStyle())
        }
        .padding(.horizontal, 18)
    }

    private var infoCard: some View {
        VStack(spacing: 0) {
            infoRow("Статус", series.statusTitle ?? "—")
            Divider().overlay(.white.opacity(0.08)).padding(.leading, 16)
            infoRow("Сезонов / серий",
                    "\(series.seasons.count) / \(series.episodeCount)")
            if let next = series.nextDate {
                Divider().overlay(.white.opacity(0.08)).padding(.leading, 16)
                infoRow("Следующая серия", formatDateShort(next))
            }
            if let original = series.originalTitle, !original.isEmpty {
                Divider().overlay(.white.opacity(0.08)).padding(.leading, 16)
                infoRow("Оригинальное название", original)
            }
        }
        .glassCard(radius: 18)
        .padding(.horizontal, 18)
    }

    private func infoRow(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title).font(.subheadline).foregroundStyle(Theme.muted)
            Spacer()
            Text(value).font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.text)
                .multilineTextAlignment(.trailing)
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
    }

    // MARK: Seasons and episodes

    private var seasonsBlock: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                SectionHeader(title: "Эпизоды",
                              subtitle: season.map {
                                  "\($0.displayTitle) · \($0.episodes.count) сер."
                              })
                Spacer()
                Button {
                    withAnimation { episodesReversed.toggle() }
                } label: {
                    Image(systemName: episodesReversed
                          ? "arrow.up.arrow.down.circle.fill"
                          : "arrow.up.arrow.down.circle")
                        .font(.title3)
                        .foregroundStyle(episodesReversed
                                         ? Theme.accentBright : .white)
                        .frame(width: 42, height: 42)
                        .glassCircle(active: episodesReversed)
                }
                .buttonStyle(PressableButtonStyle())
                .accessibilityLabel("Порядок серий")
            }
            .padding(.horizontal, 18)

            if series.seasons.count > 1 {
                ScrollView(.horizontal, showsIndicators: false) {
                    GlassEffectContainer(spacing: 9) {
                        HStack(spacing: 9) {
                            ForEach(series.seasons) { item in
                                Chip(text: item.displayTitle,
                                     selected: item.number == seasonNumber) {
                                    withAnimation(.spring(duration: 0.35)) {
                                        seasonNumber = item.number
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 18)
                        .padding(.vertical, 4)
                    }
                }
            }

            if let season {
                let episodes = episodesReversed
                    ? Array(season.episodes.reversed()) : season.episodes
                VStack(spacing: 11) {
                    ForEach(episodes) { episode in
                        episodeRow(episode)
                    }
                }
                .padding(.horizontal, 18)
            } else {
                EmptyState(icon: "film", title: "Серий пока нет",
                           message: "Каталог ещё не отдал эпизоды этого сериала.")
            }
        }
    }

    private func episodeRow(_ episode: Episode) -> some View {
        let progress = store.progressFor(episodeID: episode.id)
        let record = downloads.record(for: episode.id)
        return HStack(spacing: 13) {
            Button { play(episode) } label: {
                HStack(spacing: 13) {
                    ZStack {
                        PosterView(urlString: episode.thumbnailUrl
                                   ?? series.backdropUrl ?? series.posterUrl,
                                   title: series.title,
                                   width: 116, height: 66, radius: 12)
                        Image(systemName: progress?.isFinished == true
                              ? "checkmark" : "play.fill")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 38)
                            .glassCircle(active: progress?.isFinished == true)
                        if let progress, progress.isStarted {
                            VStack {
                                Spacer()
                                ProgressBar(fraction: progress.fraction, height: 4)
                                    .padding(.horizontal, 8).padding(.bottom, 7)
                            }
                            .frame(width: 116, height: 66)
                        }
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(episode.number). \(episode.title)")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(progress?.isFinished == true
                                             ? Theme.muted : Theme.text)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                        HStack(spacing: 8) {
                            Text(episode.code)
                            if episode.durationMin > 0 {
                                Text("\(episode.durationMin) мин")
                            }
                            if let release = episode.release {
                                Text(formatDateShort(release))
                            }
                            if downloads.isDownloaded(episode.id) {
                                Label("офлайн", systemImage: "arrow.down.circle.fill")
                                    .foregroundStyle(Theme.accentBright)
                            }
                            if progress?.isFinished == true {
                                Text("просмотрено")
                                    .foregroundStyle(Theme.accentBright)
                            }
                        }
                        .font(.caption).foregroundStyle(Theme.muted)
                        if let progress, progress.isStarted {
                            Text("осталось \(formatTime(max(progress.durationSec - progress.positionSec, 0)))")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(Theme.accentBright)
                        }
                    }
                }
            }
            .buttonStyle(PressableButtonStyle())
            Spacer(minLength: 4)
            downloadButton(episode: episode, record: record)
        }
        .padding(11)
        .glassCard(radius: 16)
    }

    @ViewBuilder
    private func downloadButton(episode: Episode, record: DownloadRecord?) -> some View {
        switch record?.state {
        case .done:
            Menu {
                Button(role: .destructive) {
                    downloads.delete(episodeID: episode.id)
                } label: { Label("Удалить загрузку", systemImage: "trash") }
            } label: {
                Image(systemName: "checkmark.circle.fill")
                    .font(.title3).foregroundStyle(Theme.accentBright)
                    .frame(width: 40, height: 40)
                    .glassCircle(active: true)
            }
        case .downloading:
            Button { downloads.pause(episodeID: episode.id) } label: {
                ZStack {
                    Circle().stroke(.white.opacity(0.2), lineWidth: 3)
                    Circle()
                        .trim(from: 0, to: record?.progress ?? 0)
                        .stroke(Theme.accent,
                                style: StrokeStyle(lineWidth: 3, lineCap: .round))
                        .rotationEffect(.degrees(-90))
                    Image(systemName: "pause.fill")
                        .font(.caption2).foregroundStyle(.white)
                }
                .frame(width: 36, height: 36)
            }
            .buttonStyle(PressableButtonStyle())
            .accessibilityLabel("Пауза загрузки")
        default:
            Button {
                if let error = downloads.start(series: series, episode: episode) {
                    notice = error
                } else {
                    notice = nil
                }
            } label: {
                Image(systemName: record?.state == .failed
                      ? "exclamationmark.arrow.circlepath" : "arrow.down.circle")
                    .font(.title3).foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .glassCircle()
            }
            .buttonStyle(PressableButtonStyle())
            .accessibilityLabel("Скачать для офлайна")
        }
    }

    private var similarRail: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Похожее",
                          subtitle: "Те же жанры в GosaKino")
                .padding(.horizontal, 18)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 14) {
                    ForEach(similar) { item in
                        NavigationLink(value: item) { SeriesCard(series: item) }
                            .buttonStyle(PressableButtonStyle())
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }
}
