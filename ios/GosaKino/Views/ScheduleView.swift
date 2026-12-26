import SwiftUI

/// Release schedule: week strip, what's out on the selected day,
/// "only mine" filter (watching / favorite / subscribed), bell toggles.
struct ScheduleView: View {
    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var store: Store
    @State private var selectedWeekday = CatalogDate.weekdayMondayFirst(Date())
    @State private var mineOnly = false
    @State private var notice: String?

    private var todayWeekday: Int { CatalogDate.weekdayMondayFirst(Date()) }

    private var scheduled: [Series] {
        catalog.series.filter { $0.scheduleWeekday != nil }
    }

    private func items(for weekday: Int) -> [Series] {
        scheduled
            .filter { $0.scheduleWeekday == weekday }
            .filter { !mineOnly || isMine($0) }
            .sorted {
                ($0.nextDate ?? .distantFuture, -$0.rating)
                    < ($1.nextDate ?? .distantFuture, -$1.rating)
            }
    }

    private func isMine(_ series: Series) -> Bool {
        store.status(for: series.id) == .watching
            || store.isFavorite(series.id)
            || store.isNotifyOn(series.id)
    }

    /// Date of the given weekday in the current week (Monday first).
    private func date(for weekday: Int) -> Date {
        let calendar = Calendar.current
        let today = calendar.startOfDay(for: Date())
        return calendar.date(byAdding: .day,
                             value: weekday - todayWeekday, to: today) ?? today
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    header
                    weekStrip
                    if let notice {
                        Text(notice)
                            .font(.footnote).foregroundStyle(Theme.accentBright)
                            .padding(12)
                            .glassCard(radius: 14)
                    }
                    daySection(weekday: selectedWeekday, isSelectedDay: true)
                    if scheduled.isEmpty {
                        noScheduleData
                    } else {
                        ForEach(1...7, id: \.self) { weekday in
                            if weekday != selectedWeekday, !items(for: weekday).isEmpty {
                                daySection(weekday: weekday, isSelectedDay: false)
                            }
                        }
                    }
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 32)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: selectedWeekday)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: mineOnly)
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
            .refreshable { await catalog.load(catalogURL: store.catalogURL) }
        }
    }

    private var header: some View {
        HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 3) {
                Wordmark(size: 22)
                Text("Расписание")
                    .font(.largeTitle.weight(.black))
                    .foregroundStyle(Theme.text)
                Text(todaySummary)
                    .font(.subheadline).foregroundStyle(Theme.muted)
            }
            Spacer()
            Chip(text: "Только мои", icon: "heart.fill", selected: mineOnly) {
                mineOnly.toggle()
            }
        }
        .padding(.top, 10)
    }

    private var todaySummary: String {
        let count = items(for: todayWeekday).count
        if count == 0 { return "Сегодня новых серий нет" }
        return "Сегодня выходит: \(count)"
    }

    private var weekStrip: some View {
        GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                ForEach(1...7, id: \.self) { weekday in
                    Button {
                        withAnimation(.spring(duration: 0.35)) {
                            selectedWeekday = weekday
                        }
                    } label: {
                        VStack(spacing: 3) {
                            Text(weekdayName(weekday, short: true))
                                .font(.caption.weight(.bold))
                            Text("\(Calendar.current.component(.day, from: date(for: weekday)))")
                                .font(.headline.weight(.black))
                            Circle()
                                .fill(weekday == todayWeekday
                                      ? Theme.accentBright : .clear)
                                .frame(width: 5, height: 5)
                        }
                        .foregroundStyle(selectedWeekday == weekday
                                         ? .white : Theme.muted)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .glassEffect(
                            selectedWeekday == weekday
                                ? .regular.tint(Theme.accent.opacity(0.65)).interactive()
                                : .regular.interactive(),
                            in: RoundedRectangle(cornerRadius: 16))
                    }
                    .buttonStyle(PressableButtonStyle())
                    .accessibilityLabel(weekdayName(weekday))
                }
            }
        }
    }

    @ViewBuilder
    private func daySection(weekday: Int, isSelectedDay: Bool) -> some View {
        let dayItems = items(for: weekday)
        VStack(alignment: .leading, spacing: 13) {
            SectionHeader(
                title: dayTitle(weekday),
                subtitle: formatDateShort(date(for: weekday))
                    + (dayItems.isEmpty ? "" : " · \(dayItems.count) сериал(а)"))
            if dayItems.isEmpty {
                if isSelectedDay {
                    EmptyState(
                        icon: "calendar.badge.clock",
                        title: mineOnly ? "У твоих сериалов в этот день тихо"
                                        : "В этот день тихо",
                        message: mineOnly
                            ? "Отметь сериал как «Смотрю», в избранное или колокольчиком — и он появится здесь."
                            : "Новых серий в этот день недели не запланировано.")
                }
            } else {
                ForEach(dayItems) { series in
                    HStack(spacing: 10) {
                        NavigationLink(value: series) {
                            SeriesRow(series: series,
                                      trailing: releaseLabel(series))
                        }
                        .buttonStyle(PressableButtonStyle())
                        bellButton(series)
                    }
                }
            }
        }
    }

    private func dayTitle(_ weekday: Int) -> String {
        if weekday == todayWeekday { return "Сегодня" }
        if weekday == todayWeekday % 7 + 1 { return "Завтра" }
        return weekdayName(weekday)
    }

    private func releaseLabel(_ series: Series) -> String? {
        guard let next = series.nextDate else {
            return series.scheduleWeekday.map { "по \(weekdayName($0, short: true).lowercased())" }
        }
        let calendar = Calendar.current
        if calendar.isDateInToday(next) { return "сегодня" }
        if calendar.isDateInTomorrow(next) { return "завтра" }
        return formatDateShort(next)
    }

    private func bellButton(_ series: Series) -> some View {
        Button { Task { await toggleNotify(series) } } label: {
            Image(systemName: store.isNotifyOn(series.id)
                  ? "bell.fill" : "bell")
                .font(.headline)
                .foregroundStyle(store.isNotifyOn(series.id)
                                 ? Theme.accentBright : .white)
                .frame(width: 46, height: 46)
                .glassCircle(active: store.isNotifyOn(series.id))
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityLabel("Уведомлять о новых сериях")
    }

    private func toggleNotify(_ series: Series) async {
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

    private var noScheduleData: some View {
        VStack(alignment: .leading, spacing: 13) {
            EmptyState(
                icon: "calendar",
                title: "Расписание пока пустое",
                message: "Серверный каталог ещё не отдаёт даты выхода (nextEpisodeDate / airWeekday). Как только появятся — GosaKino разложит серии по дням недели.")
            let fresh = catalog.series.filter(\.isNew)
            if !fresh.isEmpty {
                SectionHeader(title: "Новое в каталоге")
                ForEach(fresh) { series in
                    NavigationLink(value: series) { SeriesRow(series: series) }
                        .buttonStyle(PressableButtonStyle())
                }
            }
        }
    }
}
