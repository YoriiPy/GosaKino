import SwiftUI

/// Profile: account header, watch statistics, level, genre taste,
/// list counters, downloads summary and entry into settings.
struct ProfileView: View {
    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var store: Store
    @EnvironmentObject private var downloads: DownloadService

    private var stats: ProfileStats { store.statistics(catalog: catalog.series) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    header
                    accountChips
                    levelCard
                    statsGrid
                    listsCard
                    genreTaste
                    downloadsCard
                    if store.isAdmin { adminLink }
                    settingsLink
                    Button(role: .destructive) { store.logout() } label: {
                        Label("Выйти из аккаунта", systemImage: "rectangle.portrait.and.arrow.right")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                            .glassPill()
                    }
                    .buttonStyle(.plain)
                    Text("GosaKino · твой личный кинотеатр")
                        .font(.caption).foregroundStyle(Theme.muted)
                        .frame(maxWidth: .infinity)
                        .padding(.top, 4)
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 32)
            }
            .background(
                ZStack {
                    Theme.background
                    Theme.heroGlow.opacity(0.65)
                }
                .ignoresSafeArea()
            )
            .navigationBarHidden(true)
            .navigationDestination(for: Series.self) { SeriesDetailView(series: $0) }
        }
    }

    // MARK: Header

    private var header: some View {
        HStack(spacing: 16) {
            if let account = store.currentAccount {
                AvatarView(account: account, size: 76)
                VStack(alignment: .leading, spacing: 4) {
                    Wordmark(size: 18)
                    Text(account.name)
                        .font(.title.weight(.black))
                        .foregroundStyle(Theme.text)
                        .lineLimit(1)
                    Text(profileSubtitle)
                        .font(.subheadline).foregroundStyle(Theme.muted)
                }
            }
            Spacer()
        }
        .padding(.top, 14)
    }

    private var profileSubtitle: String {
        if let email = store.currentAccount?.email {
            let role = store.currentAccount?.roleTitle ?? "зритель"
            return "\(role) · \(email)"
        }
        let role = store.currentAccount?.roleTitle ?? "зритель"
        let watching = store.count(withStatus: .watching)
        if watching > 0 { return "\(role) · смотрит сейчас: \(watching) сериал(а)" }
        return "Профиль GosaKino · \(role)"
    }

    private var accountChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 9) {
                HStack(spacing: 9) {
                    ForEach(store.accounts) { account in
                        Button { store.switchAccount(account.id) } label: {
                            HStack(spacing: 8) {
                                AvatarView(account: account, size: 28)
                                Text(account.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.white)
                                if account.id == store.currentAccountID {
                                    Image(systemName: "checkmark")
                                        .font(.caption.weight(.black))
                                        .foregroundStyle(Theme.accentBright)
                                }
                            }
                            .padding(.leading, 5).padding(.trailing, 14)
                            .padding(.vertical, 5)
                            .glassPill(active: account.id == store.currentAccountID)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 4)
            }
        }
        .padding(.horizontal, -18)
        .contentMargins(.horizontal, 18, for: .scrollContent)
    }

    // MARK: Level

    private var level: (title: String, nextAtMinutes: Int?) {
        switch stats.watchedMinutes {
        case ..<120: return ("Новичок GosaKino", 120)
        case ..<600: return ("Зритель", 600)
        case ..<1800: return ("Киноман", 1800)
        case ..<5000: return ("Сериальный марафонец", 5000)
        default: return ("Легенда GosaKino", nil)
        }
    }

    private var levelCard: some View {
        HStack(spacing: 18) {
            completionRing
            VStack(alignment: .leading, spacing: 6) {
                Label(level.title, systemImage: "crown.fill")
                    .font(.headline).foregroundStyle(Theme.accentBright)
                Text(watchedTimeText)
                    .font(.title3.weight(.bold)).foregroundStyle(Theme.text)
                if let next = level.nextAtMinutes {
                    ProgressBar(
                        fraction: Double(stats.watchedMinutes) / Double(next),
                        height: 6)
                    Text("До следующего уровня: \(max(next - stats.watchedMinutes, 0)) мин просмотра")
                        .font(.caption).foregroundStyle(Theme.muted)
                } else {
                    Text("Максимальный уровень. Так держать!")
                        .font(.caption).foregroundStyle(Theme.muted)
                }
            }
            Spacer()
        }
        .padding(18)
        .glassCard(radius: 22)
    }

    private var completionRing: some View {
        ZStack {
            Circle().stroke(.white.opacity(0.12), lineWidth: 9)
            Circle()
                .trim(from: 0, to: max(stats.completion, 0.001))
                .stroke(Theme.accentGradient,
                        style: StrokeStyle(lineWidth: 9, lineCap: .round))
                .rotationEffect(.degrees(-90))
                .shadow(color: Theme.accent.opacity(0.6), radius: 8)
            VStack(spacing: 0) {
                Text("\(Int(stats.completion * 100))%")
                    .font(.headline.weight(.black)).foregroundStyle(Theme.text)
                Text("досмотрено")
                    .font(.caption2).foregroundStyle(Theme.muted)
            }
        }
        .frame(width: 92, height: 92)
    }

    private var watchedTimeText: String {
        let minutes = stats.watchedMinutes
        if minutes < 60 { return "\(minutes) мин просмотра" }
        let hours = minutes / 60, rest = minutes % 60
        return rest == 0 ? "\(hours) ч просмотра"
                         : "\(hours) ч \(rest) мин просмотра"
    }

    // MARK: Statistics grid

    private var statsGrid: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Статистика",
                          subtitle: "Только твой профиль, чужие не видны")
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 12),
                                GridItem(.flexible(), spacing: 12)],
                      spacing: 12) {
                statCard(icon: "checkmark.circle.fill",
                         value: "\(stats.finishedEpisodes)",
                         label: "серий досмотрено")
                statCard(icon: "play.circle.fill",
                         value: "\(stats.startedEpisodes)",
                         label: "серий в процессе")
                statCard(icon: "tv.fill",
                         value: "\(stats.touchedSeries)",
                         label: "сериалов начато")
                statCard(icon: "trophy.fill",
                         value: "\(stats.completedSeries)",
                         label: "сериалов завершено")
                statCard(icon: "heart.fill",
                         value: "\(stats.favoriteCount)",
                         label: "в избранном")
                statCard(icon: "flame.fill",
                         value: "\(stats.activeDays)",
                         label: "дней с просмотром")
            }
        }
    }

    private func statCard(icon: String, value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Image(systemName: icon)
                .font(.title3).foregroundStyle(Theme.accentBright)
                .frame(width: 42, height: 42)
                .glassCircle()
            Text(value)
                .font(.title.weight(.black)).foregroundStyle(Theme.text)
            Text(label)
                .font(.caption).foregroundStyle(Theme.muted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .glassCard(radius: 18)
    }

    // MARK: Lists and taste

    private var listsCard: some View {
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(title: "Мои списки")
            VStack(spacing: 0) {
                ForEach(Array(WatchListStatus.allCases.enumerated()),
                        id: \.element.id) { index, status in
                    HStack(spacing: 12) {
                        Image(systemName: status.icon)
                            .foregroundStyle(Theme.accentBright)
                            .frame(width: 30)
                        Text(status.title).foregroundStyle(Theme.text)
                        Spacer()
                        Text("\(store.count(withStatus: status))")
                            .font(.headline.weight(.bold))
                            .foregroundStyle(Theme.accentBright)
                    }
                    .padding(.horizontal, 16).padding(.vertical, 13)
                    if index < WatchListStatus.allCases.count - 1 {
                        Divider().overlay(.white.opacity(0.08))
                            .padding(.leading, 58)
                    }
                }
            }
            .glassCard(radius: 18)
        }
    }

    private var genreCounts: [(genre: String, count: Int)] {
        let touched = Set(store.progress.values
            .filter { $0.accountID == store.currentAccount?.id }
            .map(\.seriesID))
        var counts: [String: Int] = [:]
        for series in catalog.series
        where touched.contains(series.id)
            || store.status(for: series.id) != nil
            || store.isFavorite(series.id) {
            for genre in series.genres { counts[genre, default: 0] += 1 }
        }
        return counts.map { (genre: $0.key, count: $0.value) }
            .sorted { $0.count > $1.count }
            .prefix(5).map { $0 }
    }

    @ViewBuilder
    private var genreTaste: some View {
        let genres = genreCounts
        if !genres.isEmpty {
            VStack(alignment: .leading, spacing: 13) {
                SectionHeader(title: "Твой вкус",
                              subtitle: "Жанры из списков и просмотров")
                VStack(spacing: 12) {
                    ForEach(genres, id: \.genre) { item in
                        HStack(spacing: 12) {
                            Text(item.genre)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Theme.text)
                                .frame(width: 110, alignment: .leading)
                                .lineLimit(1)
                            ProgressBar(
                                fraction: Double(item.count)
                                    / Double(max(genres.first?.count ?? 1, 1)),
                                height: 7)
                            Text("\(item.count)")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(Theme.accentBright)
                                .frame(width: 24, alignment: .trailing)
                        }
                    }
                }
                .padding(16)
                .glassCard(radius: 18)
            }
        }
    }

    // MARK: Downloads and settings

    private var downloadsCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("Офлайн-загрузки", systemImage: "arrow.down.circle.fill")
                    .font(.headline).foregroundStyle(Theme.text)
                Spacer()
                Text("\(formatBytes(downloads.usedBytes)) из \(formatBytes(Limits.offlineLimitBytes))")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.accentBright)
            }
            ProgressBar(fraction: Double(downloads.usedBytes)
                        / Double(Limits.offlineLimitBytes), height: 7)
            Text(downloads.sortedRecords.isEmpty
                 ? "Скачанных серий нет. Кнопка загрузки — на странице сериала."
                 : "Скачано серий: \(downloads.sortedRecords.filter { $0.state == .done }.count). Управление — в настройках.")
                .font(.caption).foregroundStyle(Theme.muted)
        }
        .padding(16)
        .glassCard(radius: 18)
    }

    /// Admin menu entry: owner account only, viewers never see it.
    private var adminLink: some View {
        NavigationLink {
            AdminView()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "lock.shield.fill")
                    .font(.headline).foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .glassCircle(active: true)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Админ GosaKino")
                        .font(.headline).foregroundStyle(Theme.text)
                    Text("Только владелец: макет сериала, обложка, описание, "
                         + "сезоны и эпизоды")
                        .font(.caption).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.leading)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Theme.muted)
            }
            .padding(14)
            .glassCard(radius: 18)
        }
        .buttonStyle(.plain)
    }

    private var settingsLink: some View {
        NavigationLink {
            SettingsView()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "gearshape.fill")
                    .font(.headline).foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .glassCircle(active: true)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Настройки GosaKino")
                        .font(.headline).foregroundStyle(Theme.text)
                    Text("Аккаунты, сервер, бот, загрузки, бэкап")
                        .font(.caption).foregroundStyle(Theme.muted)
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Theme.muted)
            }
            .padding(14)
            .glassCard(radius: 18)
        }
        .buttonStyle(.plain)
    }
}
