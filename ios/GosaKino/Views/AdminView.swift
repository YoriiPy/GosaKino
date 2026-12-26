import SwiftUI
import UIKit

// MARK: - Draft models for the series layout (макет сериала)

private struct EpisodeDraft: Identifiable {
    var id = UUID()
    var number: String
    var title: String = ""
    var durationMin: String = ""
    var sourceURL: String = ""
    var fileID: String = ""
    var quality: String = ""
    var voice: String = ""
}

private struct SeasonDraft: Identifiable {
    var id = UUID()
    var number: String
    var title: String = ""
    var episodes: [EpisodeDraft] = []
}

/// Admin menu of GosaKino. Reachable only for the owner account
/// (`store.isAdmin`); a viewer never sees the entry, and the server
/// re-checks the role by token on save (403 for viewers).
///
/// Series layout: title, description, cover/backdrop preview, year,
/// rating, genres, seasons and episodes (episode source = link or
/// Telegram file_id). Saved in one call: POST/PUT /api/v1/admin/shows.
struct AdminView: View {
    @EnvironmentObject private var store: Store
    @EnvironmentObject private var catalog: CatalogService

    @State private var existingShowID: Int?
    @State private var title = ""
    @State private var originalTitle = ""
    @State private var descriptionText = ""
    @State private var posterURL = ""
    @State private var backdropURL = ""
    @State private var year = ""
    @State private var rating = ""
    @State private var genres = ""
    @State private var kind = "series"
    @State private var status = "ongoing"
    @State private var seasons: [SeasonDraft] = [
        SeasonDraft(number: "1", episodes: [EpisodeDraft(number: "1")])
    ]
    @State private var ownerToken = ""
    @State private var saving = false
    @State private var result: String?

    var body: some View {
        Group {
            if store.isAdmin {
                editor
            } else {
                denied
            }
        }
        .background(AmbientBackground())
        .navigationTitle("Админ GosaKino")
        .navigationBarTitleDisplayMode(.inline)
    }

    private var denied: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Админ-меню GosaKino")
                .font(.title2.weight(.black)).foregroundStyle(Theme.text)
            Text("Отказ: этот экран только для владельца аккаунта. "
                 + "Твой аккаунт — зритель.")
                .foregroundStyle(Theme.muted)
            Spacer()
        }
        .padding(20)
    }

    private var editor: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                Text("Владелец: \(store.currentAccount?.name ?? "") · макет сериала")
                    .font(.subheadline).foregroundStyle(Theme.muted)

                picker
                preview
                seriesForm
                seasonsEditor
                serverForm
                telegramHint
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 36)
        }
    }

    // MARK: Existing series picker

    private var picker: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 9) {
                Chip(text: "＋ Новый сериал",
                     selected: existingShowID == nil && title.isEmpty) {
                    newSeries()
                }
                ForEach(catalog.series) { series in
                    Chip(text: series.title,
                         selected: existingShowID.map { String($0) } == series.id) {
                        load(series)
                    }
                }
            }
            .padding(.vertical, 4)
        }
        .padding(.horizontal, -18)
        .contentMargins(.horizontal, 18, for: .scrollContent)
    }

    // MARK: Preview mockup: cover, backdrop, description, seasons

    private var preview: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack(alignment: .topLeading) {
                BackdropView(
                    urlString: backdropURL.isEmpty ? nilOrPoster : backdropURL,
                    title: displayTitle, height: 150)
                Text("ПРЕВЬЮ МАКЕТА")
                    .font(.caption2.weight(.black))
                    .foregroundStyle(Theme.accentBright)
                    .padding(12)
            }
            HStack(alignment: .top, spacing: 14) {
                PosterView(urlString: posterURL.isEmpty ? nil : posterURL,
                           title: displayTitle, width: 96, height: 144)
                VStack(alignment: .leading, spacing: 6) {
                    Text(displayTitle)
                        .font(.title3.weight(.black))
                        .foregroundStyle(Theme.text)
                        .lineLimit(2)
                    Text(metaLine)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Theme.accentBright)
                    if !genreList.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(genreList, id: \.self) { genre in
                                    Chip(text: genre, selected: false) {}
                                }
                            }
                        }
                    }
                    Text(descriptionText.isEmpty
                         ? "Описание сериала появится здесь."
                         : descriptionText)
                        .font(.caption)
                        .foregroundStyle(Theme.muted)
                        .lineLimit(5)
                }
            }
            .padding(16)
            if !seasons.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(seasons) { season in
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Сезон \(season.number)"
                                 + (season.title.isEmpty ? "" : " · \(season.title)"))
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(Theme.text)
                            ForEach(season.episodes.prefix(4)) { ep in
                                Text("S\(season.number) E\(ep.number) "
                                     + (ep.title.isEmpty
                                        ? "Серия \(ep.number)" : ep.title)
                                     + sourceMark(ep))
                                    .font(.caption)
                                    .foregroundStyle(Theme.muted)
                            }
                            if season.episodes.count > 4 {
                                Text("…ещё \(season.episodes.count - 4)")
                                    .font(.caption).foregroundStyle(Theme.muted)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
            }
        }
        .glassCard(radius: 26)
    }

    private var displayTitle: String {
        title.trimmingCharacters(in: .whitespaces).isEmpty
            ? "Название сериала" : title
    }
    private var nilOrPoster: String? { posterURL.isEmpty ? nil : posterURL }
    private var genreList: [String] {
        genres.split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
    }
    private var metaLine: String {
        var parts: [String] = []
        if !year.isEmpty { parts.append(year) }
        if !rating.isEmpty { parts.append("★ \(rating)") }
        let episodes = seasons.reduce(0) { $0 + $1.episodes.count }
        parts.append("\(seasons.count) сез. · \(episodes) сер.")
        return parts.joined(separator: " · ")
    }
    private func sourceMark(_ ep: EpisodeDraft) -> String {
        if !ep.fileID.isEmpty { return " · file_id" }
        if !ep.sourceURL.isEmpty { return " · ссылка" }
        return " · без источника"
    }

    // MARK: Series form

    private var seriesForm: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: "Сериал")
            field("Название", text: $title)
            field("Оригинальное название", text: $originalTitle)
            VStack(alignment: .leading, spacing: 6) {
                Text("Описание сериала")
                    .font(.caption.weight(.semibold)).foregroundStyle(Theme.muted)
                TextEditor(text: $descriptionText)
                    .frame(minHeight: 84)
                    .scrollContentBackground(.hidden)
                    .padding(8)
                    .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 14))
                    .foregroundStyle(Theme.text)
            }
            field("Обложка (poster_url)", text: $posterURL,
                  prompt: "https://…/poster.jpg — превью обновится")
            field("Фон (backdrop_url)", text: $backdropURL,
                  prompt: "https://…/backdrop.jpg")
            HStack(spacing: 12) {
                field("Год", text: $year, keyboard: .numberPad)
                field("Рейтинг", text: $rating, keyboard: .decimalPad)
            }
            field("Жанры через запятую", text: $genres, prompt: "Драма, Триллер")
            HStack(spacing: 8) {
                Chip(text: "Сериал", selected: kind == "series") { kind = "series" }
                Chip(text: "Фильм", selected: kind == "film") { kind = "film" }
                Chip(text: "Онгоинг", selected: status == "ongoing") { status = "ongoing" }
                Chip(text: "Завершён", selected: status == "completed") {
                    status = "completed"
                }
            }
        }
    }

    // MARK: Seasons and episodes

    private var seasonsEditor: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(
                title: "Сезоны и эпизоды",
                subtitle: "У эпизода ссылка или Telegram file_id. "
                    + "Серии удобнее закидывать через бота — подсказка ниже.")
            ForEach($seasons) { $season in
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 10) {
                        field("Сезон №", text: $season.number, keyboard: .numberPad)
                            .frame(width: 92)
                        field("Название сезона", text: $season.title)
                        Button(role: .destructive) {
                            seasons.removeAll { $0.id == season.id }
                        } label: {
                            Image(systemName: "trash").foregroundStyle(Theme.danger)
                        }
                    }
                    ForEach($season.episodes) { $ep in
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 10) {
                                field("Сер. №", text: $ep.number, keyboard: .numberPad)
                                    .frame(width: 82)
                                field("Название серии", text: $ep.title)
                                field("Мин", text: $ep.durationMin, keyboard: .numberPad)
                                    .frame(width: 70)
                                Button(role: .destructive) {
                                    $season.wrappedValue.episodes.removeAll { $0.id == ep.id }
                                } label: {
                                    Image(systemName: "trash")
                                        .foregroundStyle(Theme.danger)
                                }
                            }
                            field("Ссылка на серию (source_url)", text: $ep.sourceURL,
                                  prompt: "https://…/s01e01.mp4")
                            field("Telegram file_id", text: $ep.fileID,
                                  prompt: "если серия уже в Telegram")
                            HStack(spacing: 12) {
                                field("Качество", text: $ep.quality, prompt: "1080p")
                                field("Озвучка", text: $ep.voice, prompt: "дубляж")
                            }
                        }
                        .padding(.vertical, 4)
                    }
                    Button {
                        let next = (season.episodes
                            .compactMap { Int($0.number) }.max() ?? 0) + 1
                        $season.wrappedValue.episodes
                            .append(EpisodeDraft(number: "\(next)"))
                    } label: {
                        Label("Эпизод", systemImage: "plus")
                    }
                    .foregroundStyle(Theme.accentBright)
                }
                .padding(14)
                .glassCard(radius: 22)
            }
            Button {
                let next = (seasons.compactMap { Int($0.number) }.max() ?? 0) + 1
                seasons.append(SeasonDraft(
                    number: "\(next)", episodes: [EpisodeDraft(number: "1")]))
            } label: {
                Label("Добавить сезон", systemImage: "plus")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .tint(Theme.accent)
        }
    }

    // MARK: Server save

    private var serverForm: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: "Сервер GosaKino")
            field("Адрес сервера", text: $store.adminServerURL,
                  prompt: "https://твой-сервер")
            VStack(alignment: .leading, spacing: 6) {
                Text("Токен владельца сервера")
                    .font(.caption.weight(.semibold)).foregroundStyle(Theme.muted)
                SecureField("Bearer-токен после логина владельцем, не хранится",
                            text: $ownerToken)
                    .textFieldStyle(.roundedBorder)
            }
            Button {
                save()
            } label: {
                Text(saving ? "Сохраняю…" : "Сохранить макет на сервер")
                    .font(.headline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.borderedProminent)
            .tint(Theme.accent)
            .disabled(saving)
            Button {
                UIPasteboard.general.string =
                    String(data: layoutJSON(), encoding: .utf8)
                result = "JSON макета скопирован"
            } label: {
                Text("Скопировать JSON макета").frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .tint(Theme.accent)
            if let result {
                Text(result)
                    .font(.subheadline)
                    .foregroundStyle(Theme.accentBright)
            }
        }
    }

    private var telegramHint: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Серии через Telegram-бота")
                .font(.headline).foregroundStyle(Theme.text)
            Text("• Файл: пришли боту видео с подписью «Название S01E01» — "
                 + "в каталог ляжет file_id, видео останется в Telegram.\n"
                 + "• Ссылка: «Название S01E01 https://…» одним сообщением "
                 + "или /add Название S01E01 https://…\n"
                 + "• Принимает только твой admin Telegram ID "
                 + "(SERII_TELEGRAM_ADMIN_ID на сервере). Остальным — отказ, "
                 + "в каталог ничего не попадает.\n"
                 + "• В боте: /admin — эта же подсказка.")
                .font(.caption)
                .foregroundStyle(Theme.muted)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .glassCard(radius: 22)
    }

    // MARK: Actions

    private func field(_ label: String, text: Binding<String>,
                       prompt: String = "",
                       keyboard: UIKeyboardType = .default) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label)
                .font(.caption.weight(.semibold)).foregroundStyle(Theme.muted)
            TextField(prompt, text: text)
                .keyboardType(keyboard)
                .autocorrectionDisabled()
                .textFieldStyle(.roundedBorder)
        }
    }

    private func newSeries() {
        existingShowID = nil
        title = ""; originalTitle = ""; descriptionText = ""
        posterURL = ""; backdropURL = ""; year = ""; rating = ""; genres = ""
        kind = "series"; status = "ongoing"
        seasons = [SeasonDraft(number: "1", episodes: [EpisodeDraft(number: "1")])]
        result = nil
    }

    private func load(_ series: Series) {
        existingShowID = Int(series.id)
        title = series.title
        originalTitle = series.originalTitle ?? ""
        descriptionText = series.description
        posterURL = series.posterUrl ?? ""
        backdropURL = series.backdropUrl ?? ""
        year = series.year > 0 ? "\(series.year)" : ""
        rating = series.rating > 0 ? "\(series.rating)" : ""
        genres = series.genres.joined(separator: ", ")
        status = series.isOngoing ? "ongoing" : "completed"
        seasons = series.seasons.map { season in
            SeasonDraft(number: "\(season.number)", title: season.title ?? "",
                        episodes: season.episodes.map { ep in
                            // Server stream proxy is not a source: owner adds
                            // a link/file_id here or uploads via the bot.
                            let source = ep.streamUrl.contains("/api/v1/stream/")
                                ? "" : ep.streamUrl
                            return EpisodeDraft(
                                number: "\(ep.number)", title: ep.title,
                                durationMin: ep.durationMin > 0
                                    ? "\(ep.durationMin)" : "",
                                sourceURL: source)
                        })
        }
        if seasons.isEmpty {
            seasons = [SeasonDraft(number: "1",
                                   episodes: [EpisodeDraft(number: "1")])]
        }
        result = existingShowID.map {
            "Редактируем «\(series.title)» (id \($0) на сервере)"
        } ?? "«\(series.title)» подгружен как черновик: сохранится новым сериалом"
    }

    private func layoutJSON() -> Data {
        let seasonsJSON: [[String: Any]] = seasons.map { season in
            [
                "season_number": Int(season.number) ?? 1,
                "title": season.title.trimmingCharacters(in: .whitespaces),
                "episodes": season.episodes.map { ep -> [String: Any] in
                    var e: [String: Any] = [
                        "episode_number": Int(ep.number) ?? 1,
                        "title": ep.title.trimmingCharacters(in: .whitespaces),
                        "duration_min": Int(ep.durationMin) ?? 0,
                    ]
                    if !ep.sourceURL.isEmpty { e["source_url"] = ep.sourceURL }
                    if !ep.fileID.isEmpty { e["telegram_file_id"] = ep.fileID }
                    if !ep.quality.isEmpty { e["quality"] = ep.quality }
                    if !ep.voice.isEmpty { e["voice"] = ep.voice }
                    return e
                },
            ]
        }
        let root: [String: Any] = [
            "title": title.trimmingCharacters(in: .whitespaces),
            "original_title": originalTitle,
            "description": descriptionText,
            "poster_url": posterURL.trimmingCharacters(in: .whitespaces),
            "backdrop_url": backdropURL.trimmingCharacters(in: .whitespaces),
            "year": Int(year) ?? 0,
            "rating": Double(rating.replacingOccurrences(of: ",", with: ".")) ?? 0,
            "genres": genreList,
            "kind": kind,
            "status": status,
            "seasons": seasonsJSON,
        ]
        return (try? JSONSerialization.data(withJSONObject: root)) ?? Data()
    }

    private func save() {
        guard !title.trimmingCharacters(in: .whitespaces).isEmpty else {
            result = "Название сериала пустое"
            return
        }
        saving = true
        result = nil
        Task {
            let text = await AdminService.saveShowLayout(
                serverURL: store.adminServerURL, ownerToken: ownerToken,
                existingShowID: existingShowID, layoutJSON: layoutJSON())
            saving = false
            result = text
            if text.hasPrefix("Готово") {
                await catalog.load(catalogURL: store.catalogURL)
            }
        }
    }
}
