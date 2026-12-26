import SwiftUI

/// "Я смотрю": personal lists (Смотрю / В планах / Просмотрено / Брошено)
/// with progress, next episode and one-tap continue.
struct WatchingView: View {
    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var store: Store
    @EnvironmentObject private var downloads: DownloadService
    @State private var selected: WatchListStatus = .watching
    @State private var playback: PlaybackRequest?

    private var items: [Series] {
        store.series(withStatus: selected, catalog: catalog.series)
    }
    private var continueItems: [ContinueItem] {
        store.continueItems(catalog: catalog.series)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    header
                    statusChips
                    if selected == .watching, !continueItems.isEmpty {
                        continueSection
                    }
                    if items.isEmpty {
                        EmptyState(icon: selected.icon,
                                   title: emptyTitle,
                                   message: emptyMessage)
                    } else {
                        VStack(spacing: 12) {
                            ForEach(items) { series in
                                watchingRow(series)
                            }
                        }
                    }
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 32)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: selected)
            }
            .background(
                ZStack {
                    Theme.background
                    Theme.heroGlow.opacity(0.5)
                }
                .ignoresSafeArea()
            )
            .navigationBarHidden(true)
            .navigationDestination(for: Series.self) { SeriesDetailView(series: $0) }
            .fullScreenCover(item: $playback) { request in
                PlayerView(series: request.series, episode: request.episode,
                           localURL: request.localURL)
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 3) {
            Wordmark(size: 22)
            Text("Я смотрю")
                .font(.largeTitle.weight(.black))
                .foregroundStyle(Theme.text)
            Text(headerSubtitle)
                .font(.subheadline).foregroundStyle(Theme.muted)
        }
        .padding(.top, 10)
    }

    private var headerSubtitle: String {
        let watching = store.count(withStatus: .watching)
        if watching == 0 { return "Твои списки в GosaKino" }
        return "Сейчас в процессе: \(watching)"
    }

    private var statusChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 9) {
                HStack(spacing: 9) {
                    ForEach(WatchListStatus.allCases) { status in
                        Chip(text: "\(status.title) · \(store.count(withStatus: status))",
                             icon: status.icon,
                             selected: selected == status) {
                            withAnimation(.spring(duration: 0.35)) {
                                selected = status
                            }
                        }
                    }
                }
                .padding(.vertical, 4)
            }
        }
        .padding(.horizontal, -18)
        .contentMargins(.horizontal, 18, for: .scrollContent)
    }

    private var continueSection: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Продолжить с места остановки")
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 14) {
                    ForEach(continueItems) { item in
                        Button { play(item.series, item.episode) } label: {
                            VStack(alignment: .leading, spacing: 7) {
                                ZStack {
                                    PosterView(
                                        urlString: item.series.backdropUrl
                                            ?? item.series.posterUrl,
                                        title: item.series.title,
                                        width: 220, height: 124, radius: 16)
                                    Image(systemName: "play.fill")
                                        .font(.title3).foregroundStyle(.white)
                                        .frame(width: 50, height: 50)
                                        .glassCircle(active: true)
                                    VStack {
                                        Spacer()
                                        ProgressBar(fraction: item.progress.fraction,
                                                    height: 5)
                                            .padding(.horizontal, 10)
                                            .padding(.bottom, 9)
                                    }
                                    .frame(width: 220, height: 124)
                                }
                                Text(item.series.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Theme.text).lineLimit(1)
                                Text("\(item.episode.code) · осталось \(formatTime(max(item.progress.durationSec - item.progress.positionSec, 0)))")
                                    .font(.caption).foregroundStyle(Theme.muted)
                            }
                            .frame(width: 220, alignment: .leading)
                        }
                        .buttonStyle(PressableButtonStyle())
                    }
                }
            }
            .padding(.horizontal, -18)
            .contentMargins(.horizontal, 18, for: .scrollContent)
        }
    }

    private func watchingRow(_ series: Series) -> some View {
        let finished = series.allEpisodes.filter {
            store.progressFor(episodeID: $0.id)?.isFinished == true
        }.count
        let resume = store.resumeEpisode(for: series)
        return HStack(spacing: 13) {
            NavigationLink(value: series) {
                HStack(spacing: 13) {
                    PosterView(urlString: series.posterUrl, title: series.title,
                               width: 62, height: 88, radius: 11)
                    VStack(alignment: .leading, spacing: 5) {
                        Text(series.title)
                            .font(.headline).foregroundStyle(Theme.text)
                            .lineLimit(2)
                        Text(rowMeta(series, finished: finished, resume: resume))
                            .font(.caption).foregroundStyle(Theme.muted)
                            .lineLimit(2)
                        if series.episodeCount > 0 {
                            ProgressBar(
                                fraction: Double(finished)
                                    / Double(series.episodeCount),
                                height: 5)
                        }
                        Text("Просмотрено \(finished) из \(series.episodeCount)")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(Theme.accentBright)
                    }
                }
            }
            .buttonStyle(PressableButtonStyle())
            Spacer(minLength: 4)
            VStack(spacing: 10) {
                if let resume {
                    Button { play(series, resume) } label: {
                        Image(systemName: "play.fill")
                            .font(.headline).foregroundStyle(.white)
                            .frame(width: 46, height: 46)
                            .glassCircle(active: true)
                    }
                    .buttonStyle(PressableButtonStyle())
                    .accessibilityLabel("Смотреть \(resume.code)")
                }
                Menu {
                    ForEach(WatchListStatus.allCases) { status in
                        Button { store.setStatus(status, for: series.id) } label: {
                            Label(status.title, systemImage: status.icon)
                        }
                    }
                    Button {
                        store.toggleFavorite(series.id)
                    } label: {
                        Label(store.isFavorite(series.id)
                              ? "Убрать из избранного" : "В избранное",
                              systemImage: "heart")
                    }
                    Button(role: .destructive) {
                        store.setStatus(nil, for: series.id)
                    } label: {
                        Label("Убрать из списка", systemImage: "trash")
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.headline).foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .glassCircle()
                }
                .accessibilityLabel("Действия со списком")
            }
        }
        .padding(12)
        .glassCard(radius: 18)
    }

    private func rowMeta(_ series: Series, finished: Int,
                         resume: Episode?) -> String {
        var parts: [String] = []
        if let resume, finished < series.episodeCount {
            parts.append("следующая \(resume.code)")
        }
        if let next = series.nextDate, series.isOngoing {
            parts.append("новая серия \(formatDateShort(next))")
        } else if let status = series.statusTitle {
            parts.append(status.lowercased())
        }
        if series.rating > 0 {
            parts.append(String(format: "★ %.1f", series.rating))
        }
        return parts.joined(separator: " · ")
    }

    private func play(_ series: Series, _ episode: Episode) {
        playback = PlaybackRequest(
            series: series, episode: episode,
            localURL: downloads.localURL(for: episode.id))
    }

    private var emptyTitle: String {
        switch selected {
        case .watching: return "Пока ничего не смотришь"
        case .planned: return "В планах пусто"
        case .completed: return "Просмотренного пока нет"
        case .dropped: return "Брошенного нет — и хорошо"
        }
    }

    private var emptyMessage: String {
        switch selected {
        case .watching:
            return "Начни серию на главной или в поиске — GosaKino сам добавит сериал сюда и запомнит место."
        case .planned:
            return "На странице сериала нажми «В список → В планах», чтобы не потерять."
        case .completed:
            return "Досмотри сериал до конца или отметь его вручную на его странице."
        case .dropped:
            return "Сюда попадают сериалы, которые ты решил не продолжать."
        }
    }
}
