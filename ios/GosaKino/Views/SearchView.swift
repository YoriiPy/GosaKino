import SwiftUI

enum CatalogSort: String, CaseIterable, Identifiable {
    case popular = "По рейтингу"
    case newest = "Сначала новые"
    case year = "По году"
    case episodes = "Больше серий"
    case title = "По названию"
    var id: String { rawValue }
}

enum StatusFilter: String, CaseIterable, Identifiable {
    case all = "Все"
    case new = "Новое"
    case ongoing = "Онгоинги"
    case completed = "Завершённые"
    var id: String { rawValue }
    func matches(_ series: Series) -> Bool {
        switch self {
        case .all: return true
        case .new: return series.isNew
        case .ongoing: return series.isOngoing
        case .completed: return series.isCompleted
        }
    }
}

/// Search + catalog in one tab: glass search field, quick chips,
/// full filter sheet (genre, year, rating, status, lists, sort),
/// poster grid of results.
struct SearchView: View {
    @Binding var externalGenre: String?

    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var store: Store
    @State private var query = ""
    @State private var genre: String?
    @State private var year: Int?
    @State private var minRating: Double = 0
    @State private var status: StatusFilter = .all
    @State private var favoritesOnly = false
    @State private var watchingOnly = false
    @State private var sort: CatalogSort = .popular
    @State private var showFilters = false
    @FocusState private var searchFocused: Bool

    private var activeFilterCount: Int {
        [genre != nil, year != nil, minRating > 0, status != .all,
         favoritesOnly, watchingOnly].filter { $0 }.count
    }

    private var results: [Series] {
        var list = catalog.search(query)
        if let genre { list = list.filter { $0.genres.contains(genre) } }
        if let year { list = list.filter { $0.year == year } }
        if minRating > 0 { list = list.filter { $0.rating >= minRating } }
        list = list.filter { status.matches($0) }
        if favoritesOnly { list = list.filter { store.isFavorite($0.id) } }
        if watchingOnly {
            list = list.filter { store.status(for: $0.id) == .watching }
        }
        switch sort {
        case .popular: list.sort { $0.rating > $1.rating }
        case .newest:
            list.sort { ($0.isNew ? 1 : 0, $0.year) > ($1.isNew ? 1 : 0, $1.year) }
        case .year: list.sort { $0.year > $1.year }
        case .episodes: list.sort { $0.episodeCount > $1.episodeCount }
        case .title: list.sort { $0.title < $1.title }
        }
        return list
    }

    private var years: [Int] {
        Array(Set(catalog.series.map(\.year).filter { $0 > 0 })).sorted(by: >)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    searchField
                    quickChips
                    if activeFilterCount > 0 { activeFiltersRow }
                    resultsSection
                }
                .padding(.horizontal, 18)
                .padding(.bottom, 32)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: query)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: genre)
                .animation(.spring(response: 0.45, dampingFraction: 0.82),
                           value: sort)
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
            .sheet(isPresented: $showFilters) { filterSheet }
            .onChange(of: externalGenre) { _, newValue in
                if let newValue {
                    genre = newValue
                    externalGenre = nil
                }
            }
            .onAppear {
                if let externalGenre {
                    genre = externalGenre
                    self.externalGenre = nil
                }
            }
        }
    }

    private var header: some View {
        HStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 3) {
                Wordmark(size: 22)
                Text("Поиск")
                    .font(.largeTitle.weight(.black))
                    .foregroundStyle(Theme.text)
            }
            Spacer()
            Button { showFilters = true } label: {
                ZStack(alignment: .topTrailing) {
                    Image(systemName: "slider.horizontal.3")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .frame(width: 48, height: 48)
                        .glassCircle(active: activeFilterCount > 0)
                    if activeFilterCount > 0 {
                        Text("\(activeFilterCount)")
                            .font(.caption2.weight(.black))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6).padding(.vertical, 2)
                            .background(Theme.accentGradient, in: Capsule())
                            .offset(x: 4, y: -4)
                    }
                }
            }
            .buttonStyle(PressableButtonStyle())
            .accessibilityLabel("Фильтры")
        }
        .padding(.top, 10)
    }

    private var searchField: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(searchFocused ? Theme.accentBright : Theme.muted)
            TextField("Название, оригинал, жанр…", text: $query)
                .foregroundStyle(Theme.text)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .focused($searchFocused)
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(Theme.muted)
                }
                .buttonStyle(PressableButtonStyle())
                .accessibilityLabel("Очистить поиск")
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 14)
        .glassEffect(.regular.interactive(), in: Capsule())
        .overlay(
            Capsule().stroke(
                searchFocused ? Theme.accent.opacity(0.8) : .clear, lineWidth: 1.5)
        )
    }

    private var quickChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 9) {
                HStack(spacing: 9) {
                    Chip(text: "Все", selected: status == .all && genre == nil) {
                        status = .all; genre = nil
                    }
                    ForEach([StatusFilter.new, .ongoing, .completed]) { item in
                        Chip(text: item.rawValue, selected: status == item) {
                            status = (status == item) ? .all : item
                        }
                    }
                    Chip(text: "Избранное", icon: "heart.fill",
                         selected: favoritesOnly) { favoritesOnly.toggle() }
                    ForEach(catalog.genres, id: \.self) { item in
                        Chip(text: item, selected: genre == item) {
                            genre = (genre == item) ? nil : item
                        }
                    }
                }
                .padding(.vertical, 4)
            }
        }
        .padding(.horizontal, -18)
        .contentMargins(.horizontal, 18, for: .scrollContent)
    }

    private var activeFiltersRow: some View {
        HStack(spacing: 8) {
            Text(activeSummary)
                .font(.caption.weight(.semibold))
                .foregroundStyle(Theme.accentBright)
                .lineLimit(1)
            Spacer()
            Button("Сбросить") { resetFilters() }
                .font(.caption.weight(.bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 12).padding(.vertical, 7)
                .glassPill(active: true)
                .buttonStyle(PressableButtonStyle())
        }
    }

    private var activeSummary: String {
        var parts: [String] = []
        if let genre { parts.append(genre) }
        if let year { parts.append(String(year)) }
        if minRating > 0 { parts.append("рейтинг от \(String(format: "%.1f", minRating))") }
        if status != .all { parts.append(status.rawValue.lowercased()) }
        if favoritesOnly { parts.append("избранное") }
        if watchingOnly { parts.append("я смотрю") }
        return parts.joined(separator: " · ")
    }

    private func resetFilters() {
        genre = nil; year = nil; minRating = 0; status = .all
        favoritesOnly = false; watchingOnly = false
    }

    @ViewBuilder
    private var resultsSection: some View {
        if results.isEmpty {
            EmptyState(
                icon: "magnifyingglass",
                title: "Ничего не нашлось",
                message: query.isEmpty
                    ? "С этими фильтрами в каталоге GosaKino пусто. Попробуй сбросить фильтры."
                    : "По запросу «\(query)» с этими фильтрами ничего нет.")
        } else {
            VStack(alignment: .leading, spacing: 14) {
                SectionHeader(
                    title: query.isEmpty ? "Каталог GosaKino" : "Найдено",
                    subtitle: "\(results.count) сериал(а) · \(sort.rawValue.lowercased())")
                LazyVGrid(
                    columns: [GridItem(.adaptive(minimum: 158, maximum: 210),
                                       spacing: 14, alignment: .top)],
                    alignment: .center, spacing: 20
                ) {
                    ForEach(results) { series in
                        NavigationLink(value: series) {
                            SeriesCard(series: series, width: 158)
                        }
                        .buttonStyle(PressableButtonStyle())
                    }
                }
            }
        }
    }

    // MARK: Filter sheet

    private var filterSheet: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    filterGroup(title: "Статус") {
                        FlowLayout(spacing: 9) {
                            ForEach(StatusFilter.allCases) { item in
                                Chip(text: item.rawValue, selected: status == item) {
                                    status = item
                                }
                            }
                        }
                    }
                    filterGroup(title: "Жанр") {
                        FlowLayout(spacing: 9) {
                            Chip(text: "Любой", selected: genre == nil) { genre = nil }
                            ForEach(catalog.genres, id: \.self) { item in
                                Chip(text: item, selected: genre == item) {
                                    genre = (genre == item) ? nil : item
                                }
                            }
                        }
                    }
                    filterGroup(title: "Год") {
                        FlowLayout(spacing: 9) {
                            Chip(text: "Любой", selected: year == nil) { year = nil }
                            ForEach(years, id: \.self) { item in
                                Chip(text: String(item), selected: year == item) {
                                    year = (year == item) ? nil : item
                                }
                            }
                        }
                    }
                    filterGroup(title: "Рейтинг от \(String(format: "%.1f", minRating))") {
                        HStack(spacing: 12) {
                            Image(systemName: "star")
                                .foregroundStyle(Theme.muted)
                            Slider(value: $minRating, in: 0...10, step: 0.5)
                                .tint(Theme.accent)
                            Image(systemName: "star.fill")
                                .foregroundStyle(Theme.accentBright)
                        }
                        .padding(14)
                        .glassCard(radius: 16)
                    }
                    filterGroup(title: "Мои списки") {
                        VStack(spacing: 0) {
                            Toggle(isOn: $favoritesOnly) {
                                Label("Только избранное", systemImage: "heart.fill")
                                    .foregroundStyle(Theme.text)
                            }
                            .tint(Theme.accent)
                            .padding(14)
                            Divider().overlay(.white.opacity(0.08))
                            Toggle(isOn: $watchingOnly) {
                                Label("Только «Я смотрю»",
                                      systemImage: "play.rectangle.on.rectangle.fill")
                                    .foregroundStyle(Theme.text)
                            }
                            .tint(Theme.accent)
                            .padding(14)
                        }
                        .glassCard(radius: 16)
                    }
                    filterGroup(title: "Сортировка") {
                        FlowLayout(spacing: 9) {
                            ForEach(CatalogSort.allCases) { item in
                                Chip(text: item.rawValue, selected: sort == item) {
                                    sort = item
                                }
                            }
                        }
                    }
                }
                .padding(20)
                .padding(.bottom, 90)
            }
            .background(AmbientBackground())
            .navigationTitle("Фильтры")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Сбросить") { resetFilters() }
                        .foregroundStyle(Theme.accentBright)
                }
            }
            .safeAreaInset(edge: .bottom) {
                Button { showFilters = false } label: {
                    Text("Показать \(results.count)")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 14)
                }
                .buttonStyle(.glassProminent)
                .tint(Theme.accent)
                .padding(.horizontal, 20)
                .padding(.bottom, 10)
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    private func filterGroup<Content: View>(
        title: String, @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: title)
            content()
        }
    }
}

/// Simple wrapping layout for chip groups (own code, no dependencies).
struct FlowLayout: Layout {
    var spacing: CGFloat = 9

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews,
                      cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0, x + size.width > maxWidth {
                x = 0; y += rowHeight + spacing; rowHeight = 0
            }
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: maxWidth == .infinity ? x : maxWidth,
                      height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize,
                       subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > bounds.minX, x + size.width > bounds.maxX {
                x = bounds.minX; y += rowHeight + spacing; rowHeight = 0
            }
            subview.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}
