import Foundation

// MARK: - Catalog models
// JSON contract is shared with Android (CatalogRepository.kt) and the server:
// { "series": [ { "id","title","year","genres":[],"rating","description","isNew",
//   "posterUrl"?,"backdropUrl"?,
//   "seasons":[ { "number":1, "episodes":[ { "id","number","title","durationMin",
//      "streamUrl","downloadUrl","subtitleUrl" } ] } ] } ] }
// Video itself lives on Telegram servers (file_id); streamUrl/downloadUrl are
// HTTPS URLs issued by our server (proxy/range), never a raw file_id.

struct CatalogResponse: Codable {
    var series: [Series]
}

struct Series: Identifiable, Codable, Hashable {
    var id: String
    var title: String
    var originalTitle: String?
    var description: String
    var year: Int
    var rating: Double
    var genres: [String]
    var posterUrl: String?
    var backdropUrl: String?
    var isNew: Bool
    /// "ongoing" | "completed" (optional in catalog JSON).
    var status: String?
    /// ISO-8601 date/datetime of the next episode (optional, for schedule).
    var nextEpisodeDate: String?
    /// Release weekday, 1 = Monday ... 7 = Sunday (optional, for schedule).
    var airWeekday: Int?
    var seasons: [Season]

    var isOngoing: Bool { status == "ongoing" }
    var isCompleted: Bool { status == "completed" }
    var statusTitle: String? {
        switch status {
        case "ongoing": return "Онгоинг"
        case "completed": return "Завершён"
        default: return nil
        }
    }
    var nextDate: Date? { CatalogDate.parse(nextEpisodeDate) }
    /// Weekday for the schedule screen: explicit field wins, else next date.
    var scheduleWeekday: Int? {
        if let airWeekday, (1...7).contains(airWeekday) { return airWeekday }
        guard let nextDate else { return nil }
        return CatalogDate.weekdayMondayFirst(nextDate)
    }

    var allEpisodes: [Episode] { seasons.flatMap(\.episodes) }
    var episodeCount: Int { allEpisodes.count }
    func episode(id: String) -> Episode? { allEpisodes.first { $0.id == id } }
    func nextEpisode(after episode: Episode) -> Episode? {
        let flat = allEpisodes
        guard let idx = flat.firstIndex(where: { $0.id == episode.id }),
              idx + 1 < flat.count else { return nil }
        return flat[idx + 1]
    }

    enum CodingKeys: String, CodingKey {
        case id, title, originalTitle, description, overview, year, rating
        case genres, posterUrl, backdropUrl, isNew, status, nextEpisodeDate
        case airWeekday, seasons
    }
    init(id: String, title: String, originalTitle: String? = nil, description: String,
         year: Int = 0, rating: Double = 0, genres: [String] = [],
         posterUrl: String? = nil, backdropUrl: String? = nil,
         isNew: Bool = false, status: String? = nil,
         nextEpisodeDate: String? = nil, airWeekday: Int? = nil,
         seasons: [Season]) {
        self.id = id; self.title = title; self.originalTitle = originalTitle
        self.description = description; self.year = year; self.rating = rating
        self.genres = genres; self.posterUrl = posterUrl; self.backdropUrl = backdropUrl
        self.isNew = isNew; self.status = status
        self.nextEpisodeDate = nextEpisodeDate; self.airWeekday = airWeekday
        self.seasons = seasons
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decode(String.self, forKey: .title)
        originalTitle = try c.decodeIfPresent(String.self, forKey: .originalTitle)
        description = try c.decodeIfPresent(String.self, forKey: .description)
            ?? c.decodeIfPresent(String.self, forKey: .overview) ?? ""
        year = try c.decodeIfPresent(Int.self, forKey: .year) ?? 0
        rating = try c.decodeIfPresent(Double.self, forKey: .rating) ?? 0
        genres = try c.decodeIfPresent([String].self, forKey: .genres) ?? []
        posterUrl = try c.decodeIfPresent(String.self, forKey: .posterUrl)
        backdropUrl = try c.decodeIfPresent(String.self, forKey: .backdropUrl)
        isNew = try c.decodeIfPresent(Bool.self, forKey: .isNew) ?? false
        status = try c.decodeIfPresent(String.self, forKey: .status)
        nextEpisodeDate = try c.decodeIfPresent(String.self, forKey: .nextEpisodeDate)
        airWeekday = try c.decodeIfPresent(Int.self, forKey: .airWeekday)
        seasons = try c.decodeIfPresent([Season].self, forKey: .seasons) ?? []
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id); try c.encode(title, forKey: .title)
        try c.encodeIfPresent(originalTitle, forKey: .originalTitle)
        try c.encode(description, forKey: .description)
        try c.encode(year, forKey: .year); try c.encode(rating, forKey: .rating)
        try c.encode(genres, forKey: .genres)
        try c.encodeIfPresent(posterUrl, forKey: .posterUrl)
        try c.encodeIfPresent(backdropUrl, forKey: .backdropUrl)
        try c.encode(isNew, forKey: .isNew)
        try c.encodeIfPresent(status, forKey: .status)
        try c.encodeIfPresent(nextEpisodeDate, forKey: .nextEpisodeDate)
        try c.encodeIfPresent(airWeekday, forKey: .airWeekday)
        try c.encode(seasons, forKey: .seasons)
    }
}

struct Season: Identifiable, Codable, Hashable {
    var number: Int
    var title: String?
    var episodes: [Episode]
    var id: Int { number }
    var displayTitle: String { title ?? "Сезон \(number)" }

    enum CodingKeys: String, CodingKey { case number, title, episodes }
    init(number: Int, title: String? = nil, episodes: [Episode]) {
        self.number = number; self.title = title
        self.episodes = episodes.map { var e = $0; e.seasonNumber = number; return e }
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        number = try c.decodeIfPresent(Int.self, forKey: .number) ?? 1
        title = try c.decodeIfPresent(String.self, forKey: .title)
        let raw = try c.decodeIfPresent([Episode].self, forKey: .episodes) ?? []
        // Episode JSON may omit season; inject it from the parent season.
        let seasonNumber = number
        episodes = raw.map { var e = $0; if e.seasonNumber == 0 { e.seasonNumber = seasonNumber }; return e }
    }
}

struct Episode: Identifiable, Codable, Hashable {
    var id: String
    var seasonNumber: Int = 0
    var number: Int
    var title: String
    var description: String?
    var durationMin: Int = 0
    /// HTTPS HLS (.m3u8) or MP4 (server proxy of the Telegram file).
    /// Voice tracks / subtitles come from the stream's media selection groups.
    var streamUrl: String
    var downloadUrl: String?
    var subtitleUrl: String?
    var thumbnailUrl: String?
    /// ISO-8601 release date of this episode (optional).
    var releaseDate: String?
    var release: Date? { CatalogDate.parse(releaseDate) }

    var code: String { "S\(seasonNumber) E\(number)" }
    var stream: URL? { URL(string: streamUrl) }
    var download: URL? { URL(string: downloadUrl ?? streamUrl) }
    var isHLS: Bool { streamUrl.lowercased().contains(".m3u8") }

    enum CodingKeys: String, CodingKey {
        case id, season, seasonNumber, number, title, description
        case durationMin, streamUrl, downloadUrl, subtitleUrl, thumbnailUrl
        case releaseDate
    }
    init(id: String, seasonNumber: Int = 0, number: Int, title: String,
         description: String? = nil, durationMin: Int = 0, streamUrl: String,
         downloadUrl: String? = nil, subtitleUrl: String? = nil,
         thumbnailUrl: String? = nil, releaseDate: String? = nil) {
        self.id = id; self.seasonNumber = seasonNumber; self.number = number
        self.title = title; self.description = description; self.durationMin = durationMin
        self.streamUrl = streamUrl; self.downloadUrl = downloadUrl
        self.subtitleUrl = subtitleUrl; self.thumbnailUrl = thumbnailUrl
        self.releaseDate = releaseDate
    }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        seasonNumber = try c.decodeIfPresent(Int.self, forKey: .seasonNumber)
            ?? c.decodeIfPresent(Int.self, forKey: .season) ?? 0
        number = try c.decodeIfPresent(Int.self, forKey: .number) ?? 1
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? "Серия \(number)"
        description = try c.decodeIfPresent(String.self, forKey: .description)
        durationMin = try c.decodeIfPresent(Int.self, forKey: .durationMin) ?? 0
        streamUrl = try c.decode(String.self, forKey: .streamUrl)
        downloadUrl = try c.decodeIfPresent(String.self, forKey: .downloadUrl)
        subtitleUrl = try c.decodeIfPresent(String.self, forKey: .subtitleUrl)
        thumbnailUrl = try c.decodeIfPresent(String.self, forKey: .thumbnailUrl)
        releaseDate = try c.decodeIfPresent(String.self, forKey: .releaseDate)
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id); try c.encode(seasonNumber, forKey: .seasonNumber)
        try c.encode(number, forKey: .number); try c.encode(title, forKey: .title)
        try c.encodeIfPresent(description, forKey: .description)
        try c.encode(durationMin, forKey: .durationMin)
        try c.encode(streamUrl, forKey: .streamUrl)
        try c.encodeIfPresent(downloadUrl, forKey: .downloadUrl)
        try c.encodeIfPresent(subtitleUrl, forKey: .subtitleUrl)
        try c.encodeIfPresent(thumbnailUrl, forKey: .thumbnailUrl)
        try c.encodeIfPresent(releaseDate, forKey: .releaseDate)
    }
}

// MARK: - Local accounts, progress, favorites
// Accounts are local profiles (a couple of users, progress is per-account and
// never mixed). inviteCode optionally links a profile to the Telegram bot
// for notifications; no password/token is stored in the app.

struct Account: Identifiable, Codable, Hashable {
    var id: UUID = UUID()
    var name: String
    var colorHex: String = "FF2E88"
    var inviteCode: String = ""
    var createdAt: Date = Date()
    /// "owner" | "viewer"; nil in old backups/files = viewer, and Store
    /// promotes the first account to owner on load (migration).
    /// Admin menu is owner-only in the app; the server re-checks the role
    /// by its own token on every write and answers viewers 403.
    var role: String?
    var isOwner: Bool { role == "owner" }
    var isAdmin: Bool { isOwner }
    var roleTitle: String { isOwner ? "владелец" : "зритель" }
    var initial: String {
        String(name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased()
    }
}

struct WatchProgress: Identifiable, Codable, Hashable {
    var accountID: UUID
    var seriesID: String
    var episodeID: String
    var positionSec: Double
    var durationSec: Double
    var updatedAt: Date = Date()

    var id: String { "\(accountID.uuidString)|\(episodeID)" }
    var fraction: Double {
        guard durationSec > 0 else { return 0 }
        return min(max(positionSec / durationSec, 0), 1)
    }
    var isFinished: Bool { fraction >= 0.92 }
    var isStarted: Bool { positionSec > 10 && !isFinished }
}

struct ContinueItem: Identifiable {
    var series: Series
    var episode: Episode
    var progress: WatchProgress
    var id: String { progress.id }
}

struct PlaybackRequest: Identifiable {
    var series: Series
    var episode: Episode
    var localURL: URL?
    var id: String { episode.id + (localURL?.path ?? "") }
}

// MARK: - Downloads

enum DownloadState: String, Codable {
    case queued, downloading, paused, done, failed
}

struct DownloadRecord: Identifiable, Codable, Hashable {
    var episodeID: String
    var seriesID: String
    var seriesTitle: String
    var episodeCode: String
    var episodeTitle: String
    var remoteURL: String
    var relativePath: String?
    var state: DownloadState = .queued
    var progress: Double = 0
    var bytes: Int64 = 0
    var errorText: String?
    var updatedAt: Date = Date()
    var id: String { episodeID }
}

enum Limits {
    /// Hard offline ceiling for the whole app (same as Android).
    static let offlineLimitBytes: Int64 = 5 * 1024 * 1024 * 1024
}

// MARK: - Backup JSON (export/import, same idea as Android)

struct Backup: Codable {
    var version: Int = 1
    var exportedAt: Date = Date()
    var accounts: [Account]
    var currentAccountID: UUID?
    var progress: [WatchProgress]
    /// accountID -> seriesIDs
    var favorites: [String: [String]]
    /// accountID -> seriesIDs subscribed to new-episode notifications
    var notifySeries: [String: [String]]
    /// accountID -> seriesID -> WatchListStatus raw value (optional: old
    /// backups without this field still import).
    var watchlist: [String: [String: String]]?
}

// MARK: - Watch list ("Я смотрю") and profile statistics

enum WatchListStatus: String, CaseIterable, Identifiable {
    case watching, planned, completed, dropped
    var id: String { rawValue }
    var title: String {
        switch self {
        case .watching: return "Смотрю"
        case .planned: return "В планах"
        case .completed: return "Просмотрено"
        case .dropped: return "Брошено"
        }
    }
    var icon: String {
        switch self {
        case .watching: return "play.circle.fill"
        case .planned: return "bookmark.fill"
        case .completed: return "checkmark.circle.fill"
        case .dropped: return "xmark.circle.fill"
        }
    }
}

/// Pure statistics for the profile screen, computed from local progress.
struct ProfileStats {
    var startedEpisodes = 0
    var finishedEpisodes = 0
    var watchedMinutes = 0
    var touchedSeries = 0
    var completedSeries = 0
    var activeDays = 0
    var favoriteCount = 0
    /// Finished share of all episodes in series the user has touched.
    var completion: Double = 0

    static func compute(progress: [WatchProgress], catalog: [Series],
                        favoriteCount: Int) -> ProfileStats {
        var stats = ProfileStats()
        stats.favoriteCount = favoriteCount
        stats.startedEpisodes = progress.filter(\.isStarted).count
        stats.finishedEpisodes = progress.filter(\.isFinished).count
        stats.watchedMinutes = Int(progress.reduce(0) { $0 + $1.positionSec } / 60)
        let touchedIDs = Set(progress.map(\.seriesID))
        stats.touchedSeries = touchedIDs.count
        let finishedIDs = Set(progress.filter(\.isFinished).map(\.episodeID))
        var totalEpisodes = 0
        for series in catalog where touchedIDs.contains(series.id) {
            totalEpisodes += series.episodeCount
            if series.episodeCount > 0,
               series.allEpisodes.allSatisfy({ finishedIDs.contains($0.id) }) {
                stats.completedSeries += 1
            }
        }
        stats.completion = totalEpisodes > 0
            ? Double(stats.finishedEpisodes) / Double(totalEpisodes) : 0
        let calendar = Calendar.current
        stats.activeDays = Set(progress.map {
            calendar.startOfDay(for: $0.updatedAt)
        }).count
        return stats
    }
}

/// Catalog dates: full ISO-8601 or plain yyyy-MM-dd.
enum CatalogDate {
    static func parse(_ raw: String?) -> Date? {
        guard let raw, !raw.isEmpty else { return nil }
        let iso = ISO8601DateFormatter()
        if let date = iso.date(from: raw) { return date }
        let day = DateFormatter()
        day.calendar = Calendar(identifier: .gregorian)
        day.locale = Locale(identifier: "en_US_POSIX")
        day.dateFormat = "yyyy-MM-dd"
        return day.date(from: raw)
    }
    /// 1 = Monday ... 7 = Sunday.
    static func weekdayMondayFirst(_ date: Date) -> Int {
        let sundayFirst = Calendar.current.component(.weekday, from: date)
        return (sundayFirst + 5) % 7 + 1
    }
}

// MARK: - Demo catalog
// Legal public test streams only, clearly labelled demo, so player / speed /
// tracks / quality / PiP / progress / offline can be checked before the
// server catalog exists. Mirrors the Android demo set.

enum DemoCatalog {
    private static let hlsMux = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
    private static let hlsApple = "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8"
    private static let mp4Bunny = "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4"
    private static let mp4Sintel = "https://storage.googleapis.com/exoplayer-test-media-0/sintel.mp4"

    /// Demo schedule dates are relative to today so the schedule screen
    /// always has something on "today / this week".
    private static func dateString(offsetDays: Int) -> String {
        let date = Calendar.current.date(byAdding: .day, value: offsetDays,
                                         to: Date()) ?? Date()
        return ISO8601DateFormatter().string(from: date)
    }
    private static func weekday(offsetDays: Int) -> Int {
        let date = Calendar.current.date(byAdding: .day, value: offsetDays,
                                         to: Date()) ?? Date()
        return CatalogDate.weekdayMondayFirst(date)
    }

    private static func eps(_ prefix: String, _ season: Int, _ count: Int,
                            stream: String, file: String) -> [Episode] {
        (1...count).map { n in
            Episode(id: "\(prefix)-s\(season)e\(n)", seasonNumber: season, number: n,
                    title: "Серия \(n)", durationMin: 42 + n,
                    streamUrl: stream, downloadUrl: file)
        }
    }

    static let series: [Series] = [
        Series(id: "demo-pink", title: "Розовый город",
               description: "Демо-сериал: проверка сезонов, серий, плеера и прогресса.",
               year: 2026, rating: 8.7, genres: ["Драма", "Триллер"], isNew: true,
               status: "ongoing", nextEpisodeDate: dateString(offsetDays: 0),
               airWeekday: weekday(offsetDays: 0),
               seasons: [Season(number: 1, episodes: eps("pink", 1, 6, stream: hlsMux, file: mp4Bunny)),
                         Season(number: 2, episodes: eps("pink", 2, 4, stream: hlsMux, file: mp4Bunny))]),
        Series(id: "demo-north", title: "Северный ветер",
               description: "Демо-сериал: второй поток HLS, дорожки озвучки в плеере.",
               year: 2025, rating: 8.1, genres: ["Приключения"], isNew: true,
               status: "ongoing", nextEpisodeDate: dateString(offsetDays: 1),
               airWeekday: weekday(offsetDays: 1),
               seasons: [Season(number: 1, episodes: eps("north", 1, 8, stream: hlsApple, file: mp4Sintel))]),
        Series(id: "demo-night", title: "Ночная смена",
               description: "Демо-сериал для каталога, поиска и избранного.",
               year: 2024, rating: 7.9, genres: ["Детектив", "Драма"],
               status: "completed",
               seasons: [Season(number: 1, episodes: eps("night", 1, 5, stream: hlsMux, file: mp4Sintel)),
                         Season(number: 2, episodes: eps("night", 2, 5, stream: hlsApple, file: mp4Bunny)),
                         Season(number: 3, episodes: eps("night", 3, 3, stream: hlsMux, file: mp4Bunny))]),
        Series(id: "demo-space", title: "Тихая орбита",
               description: "Демо-сериал: качество и субтитры выбираются по трекам потока.",
               year: 2026, rating: 9.0, genres: ["Фантастика"], isNew: true,
               status: "ongoing", nextEpisodeDate: dateString(offsetDays: 3),
               airWeekday: weekday(offsetDays: 3),
               seasons: [Season(number: 1, episodes: eps("space", 1, 6, stream: hlsApple, file: mp4Sintel))]),
        Series(id: "demo-kitchen", title: "Кухня на районе",
               description: "Демо-сериал для сетки каталога.",
               year: 2023, rating: 7.4, genres: ["Комедия"],
               status: "ongoing", nextEpisodeDate: dateString(offsetDays: 5),
               airWeekday: weekday(offsetDays: 5),
               seasons: [Season(number: 1, episodes: eps("kitchen", 1, 10, stream: hlsMux, file: mp4Bunny))]),
        Series(id: "demo-river", title: "Река времени",
               description: "Демо-сериал для офлайн-скачивания и лимита 5 ГБ.",
               year: 2022, rating: 8.4, genres: ["Фэнтези", "Драма"],
               status: "completed",
               seasons: [Season(number: 1, episodes: eps("river", 1, 7, stream: hlsApple, file: mp4Bunny))]),
    ]
}
