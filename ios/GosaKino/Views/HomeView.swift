import SwiftUI

/// Home: full-bleed "Новое" hero carousel, then continue / my list /
/// new / ongoing / popular rails and genre shortcuts into Search.
struct HomeView: View {
    var onGenre: (String) -> Void = { _ in }
    var onOpenSchedule: () -> Void = {}
    var onOpenWatching: () -> Void = {}

    @EnvironmentObject private var store: Store
    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var downloads: DownloadService
    @State private var playback: PlaybackRequest?
    @State private var heroIndex = 0

    private var continueItems: [ContinueItem] {
        store.continueItems(catalog: catalog.series)
    }
    /// Hero = newest first, capped so the carousel stays snappy.
    private var heroItems: [Series] {
        let fresh = catalog.series.filter(\.isNew)
        let pool = fresh.isEmpty ? catalog.series : fresh
        return Array(pool.sorted { $0.rating > $1.rating }.prefix(5))
    }
    private var watching: [Series] {
        store.series(withStatus: .watching, catalog: catalog.series)
    }
    private var newSeries: [Series] { catalog.series.filter(\.isNew) }
    private var ongoing: [Series] { catalog.series.filter(\.isOngoing) }
    private var topSeries: [Series] {
        catalog.series.sorted { $0.rating > $1.rating }
    }
    private var favorites: [Series] { store.favoriteSeries(catalog: catalog.series) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    if heroItems.isEmpty { emptyHero } else { hero }
                    notices
                    if !continueItems.isEmpty { continueSection }
                    if !watching.isEmpty {
                        rail(title: "Я смотрю", subtitle: "Твои онгоинги под рукой",
                             items: watching, actionTitle: "Все",
                             action: onOpenWatching)
                    }
                    if !newSeries.isEmpty {
                        rail(title: "Новое", subtitle: "Свежие поступления GosaKino",
                             items: newSeries)
                    }
                    if !ongoing.isEmpty {
                        rail(title: "Онгоинги", subtitle: "Эпизоды ещё выходят",
                             items: ongoing, actionTitle: "Расписание",
                             action: onOpenSchedule)
                    }
                    if !favorites.isEmpty {
                        rail(title: "Избранное", subtitle: nil, items: favorites)
                    }
                    rail(title: "Популярное", subtitle: "По рейтингу зрителей",
                         items: topSeries)
                    genresSection
                }
                .padding(.bottom, 32)
            }
            .background(AmbientBackground())
            .navigationBarHidden(true)
            .navigationDestination(for: Series.self) { SeriesDetailView(series: $0) }
            .refreshable { await catalog.load(catalogURL: store.catalogURL) }
            .fullScreenCover(item: $playback) { request in
                PlayerView(series: request.series, episode: request.episode,
                           localURL: request.localURL)
            }
            .task(id: heroItems.count) { await autoAdvanceHero() }
        }
    }

    private var emptyHero: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack { Wordmark(); Spacer(); AccountSwitcher() }
            Text("Пока пусто")
                .font(.system(size: 34, weight: .black, design: .rounded))
                .foregroundStyle(.white)
            Text("Сериалы появятся здесь после загрузки через бота @VideoSoboyBot.")
                .font(.subheadline).foregroundStyle(.white.opacity(0.75))
        }
        .padding(.horizontal, 18).padding(.top, 12)
    }

    // MARK: Hero "Новое"

    private var hero: some View {
        ZStack(alignment: .top) {
            TabView(selection: $heroIndex) {
                ForEach(Array(heroItems.enumerated()), id: \.element.id) { index, series in
                    heroPage(series).tag(index)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .frame(height: 520)
            .animation(.easeInOut(duration: 0.45), value: heroIndex)

            HStack {
                Wordmark()
                Spacer()
                AccountSwitcher()
            }
            .padding(.horizontal, 18)
            .padding(.top, 8)
        }
    }

    private func heroPage(_ series: Series) -> some View {
        ZStack(alignment: .bottomLeading) {
            BackdropView(urlString: series.backdropUrl ?? series.posterUrl,
                         title: series.title, height: 520)
            LinearGradient(
                colors: [.black.opacity(0.55), .clear, .clear,
                         .black.opacity(0.72), .black],
                startPoint: .top, endPoint: .bottom)
            Theme.heroGlow.opacity(0.55)

            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    if series.isNew { NewBadge() }
                    if let status = series.statusTitle {
                        MetaPill(text: status, icon: "antenna.radiowaves.left.and.right")
                    }
                    if series.rating > 0 {
                        MetaPill(text: String(format: "%.1f", series.rating),
                                 icon: "star.fill", pink: true)
                    }
                }
                Text(series.title)
                    .font(.system(size: 36, weight: .black, design: .rounded))
                    .foregroundStyle(.white)
                    .lineLimit(2)
                    .shadow(color: .black.opacity(0.6), radius: 8, y: 2)
                Text(heroMeta(series))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.85))
                if !series.description.isEmpty {
                    Text(series.description)
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.75))
                        .lineLimit(2)
                }
                heroActions(series)
                heroIndicators
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 20)
        }
        .frame(height: 520)
        .clipped()
    }

    private func heroMeta(_ series: Series) -> String {
        [series.year > 0 ? String(series.year) : nil,
         series.genres.joined(separator: " · "),
         "\(series.seasons.count) сез. · \(series.episodeCount) сер."]
            .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: "  •  ")
    }

    private func heroActions(_ series: Series) -> some View {
        HStack(spacing: 12) {
            if let episode = store.resumeEpisode(for: series) {
                Button {
                    playback = PlaybackRequest(
                        series: series, episode: episode,
                        localURL: downloads.localURL(for: episode.id))
                } label: {
                    Label("Смотреть \(episode.code)", systemImage: "play.fill")
                        .font(.headline)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 18).padding(.vertical, 12)
                }
                .buttonStyle(.glassProminent)
                .tint(Theme.accent)
            }
            NavigationLink(value: series) {
                Label("Подробнее", systemImage: "info.circle")
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16).padding(.vertical, 12)
                    .glassPill()
            }
            .buttonStyle(PressableButtonStyle())
            Button { store.toggleFavorite(series.id) } label: {
                Image(systemName: store.isFavorite(series.id)
                      ? "heart.fill" : "heart")
                    .font(.headline)
                    .foregroundStyle(store.isFavorite(series.id)
                                     ? Theme.accentBright : .white)
                    .frame(width: 46, height: 46)
                    .glassCircle(active: store.isFavorite(series.id))
            }
            .buttonStyle(PressableButtonStyle())
            .accessibilityLabel("В избранное")
            Spacer()
        }
    }

    private var heroIndicators: some View {
        HStack(spacing: 6) {
            ForEach(heroItems.indices, id: \.self) { index in
                Capsule()
                    .fill(index == heroIndex
                          ? AnyShapeStyle(Theme.accentGradient)
                          : AnyShapeStyle(Color.white.opacity(0.35)))
                    .frame(width: index == heroIndex ? 24 : 8, height: 5)
                    .animation(.spring(duration: 0.35), value: heroIndex)
            }
        }
        .padding(.top, 2)
    }

    private func autoAdvanceHero() async {
        guard heroItems.count > 1 else { return }
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            guard !Task.isCancelled, heroItems.count > 1 else { return }
            withAnimation(.easeInOut(duration: 0.5)) {
                heroIndex = (heroIndex + 1) % heroItems.count
            }
        }
    }

    // MARK: Notices

    @ViewBuilder
    private var notices: some View {
        if let error = catalog.errorText {
            noticeRow(icon: "wifi.exclamationmark", text: error)
        } else if catalog.series.isEmpty {
            noticeRow(icon: "film.stack",
                      text: "Каталог пуст. Добавь сериал через бота @VideoSoboyBot кнопкой «В онлайн кинотеатр», адрес сервера — в «Профиль → Настройки».")
        }
    }

    private func noticeRow(icon: String, text: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon).foregroundStyle(Theme.accentBright)
            Text(text).font(.footnote).foregroundStyle(.white.opacity(0.85))
            Spacer()
        }
        .padding(13)
        .glassCard(radius: 14)
        .padding(.horizontal, 18)
    }

    // MARK: Rails

    private var continueSection: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Продолжить",
                          subtitle: "Остановился — GosaKino запомнил место")
                .padding(.horizontal, 18)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 14) {
                    ForEach(continueItems) { item in
                        continueCard(item)
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private func continueCard(_ item: ContinueItem) -> some View {
        Button {
            playback = PlaybackRequest(
                series: item.series, episode: item.episode,
                localURL: downloads.localURL(for: item.episode.id))
        } label: {
            VStack(alignment: .leading, spacing: 7) {
                ZStack {
                    PosterView(urlString: item.series.backdropUrl
                               ?? item.series.posterUrl,
                               title: item.series.title,
                               width: 248, height: 140, radius: 16)
                    Image(systemName: "play.fill")
                        .font(.title3)
                        .foregroundStyle(.white)
                        .frame(width: 52, height: 52)
                        .glassCircle(active: true)
                    VStack {
                        Spacer()
                        ProgressBar(fraction: item.progress.fraction, height: 5)
                            .padding(.horizontal, 10).padding(.bottom, 9)
                    }
                    .frame(width: 248, height: 140)
                }
                Text(item.series.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.text).lineLimit(1)
                Text("\(item.episode.code) · осталось \(formatTime(max(item.progress.durationSec - item.progress.positionSec, 0)))")
                    .font(.caption).foregroundStyle(Theme.muted)
            }
            .frame(width: 248, alignment: .leading)
        }
        .buttonStyle(PressableButtonStyle())
        .contextMenu {
            Button(role: .destructive) {
                store.clearProgress(episodeID: item.episode.id)
            } label: {
                Label("Убрать из «Продолжить»", systemImage: "xmark.circle")
            }
            NavigationLink(value: item.series) {
                Label("Страница сериала", systemImage: "info.circle")
            }
        }
    }

    private func rail(title: String, subtitle: String?, items: [Series],
                      actionTitle: String? = nil,
                      action: (() -> Void)? = nil) -> some View {
        VStack(alignment: .leading, spacing: 13) {
            HStack(alignment: .bottom) {
                SectionHeader(title: title, subtitle: subtitle)
                Spacer()
                if let actionTitle, let action {
                    Button(action: action) {
                        HStack(spacing: 3) {
                            Text(actionTitle)
                            Image(systemName: "chevron.right").font(.caption2.weight(.bold))
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.accentBright)
                    }
                    .buttonStyle(PressableButtonStyle())
                }
            }
            .padding(.horizontal, 18)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 14) {
                    ForEach(items) { series in
                        NavigationLink(value: series) { SeriesCard(series: series) }
                            .buttonStyle(PressableButtonStyle())
                    }
                }
                .padding(.horizontal, 18)
            }
        }
    }

    private var genresSection: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Жанры", subtitle: "Откроется поиск с фильтром")
                .padding(.horizontal, 18)
            ScrollView(.horizontal, showsIndicators: false) {
                GlassEffectContainer(spacing: 9) {
                    HStack(spacing: 9) {
                        ForEach(catalog.genres, id: \.self) { genre in
                            Chip(text: genre, selected: false) { onGenre(genre) }
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.vertical, 4)
                }
            }
        }
    }
}

/// Account switcher in the hero corner: avatar in glass, menu of profiles.
struct AccountSwitcher: View {
    @EnvironmentObject private var store: Store
    var body: some View {
        Menu {
            ForEach(store.accounts) { account in
                Button { store.switchAccount(account.id) } label: {
                    if account.id == store.currentAccountID {
                        Label(account.name, systemImage: "checkmark")
                    } else { Text(account.name) }
                }
            }
        } label: {
            HStack(spacing: 8) {
                if let account = store.currentAccount {
                    AvatarView(account: account, size: 32)
                    Text(account.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                }
                Image(systemName: "chevron.down")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(.white.opacity(0.8))
            }
            .padding(.leading, 5).padding(.trailing, 12).padding(.vertical, 5)
            .glassPill()
        }
    }
}
