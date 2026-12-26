import Foundation
import Combine

/// Local state: accounts, per-account progress / favorites / notify
/// subscriptions, and settings. Persisted as one JSON file in
/// Application Support. Progress of different accounts never mixes.
@MainActor
final class Store: ObservableObject {
    @Published var accounts: [Account] = []
    @Published var currentAccountID: UUID?
    @Published var progress: [String: WatchProgress] = [:]   // progress.id -> value
    @Published var favorites: [String: [String]] = [:]       // accountID -> seriesIDs
    @Published var notifySeries: [String: [String]] = [:]    // accountID -> seriesIDs
    /// accountID -> seriesID -> WatchListStatus raw value ("Я смотрю" lists).
    @Published var watchlist: [String: [String: String]] = [:]

    // Settings (UserDefaults)
    @Published var catalogURL: String {
        didSet { UserDefaults.standard.set(catalogURL, forKey: "catalogURL") }
    }
    /// HTTPS endpoint of our bot server, e.g. https://host/gosakino/notify.
    /// The bot token lives on the server only, never in the app.
    @Published var botEndpoint: String {
        didSet { UserDefaults.standard.set(botEndpoint, forKey: "botEndpoint") }
    }
    @Published var botUsername: String {
        didSet { UserDefaults.standard.set(botUsername, forKey: "botUsername") }
    }
    @Published var notificationsEnabled: Bool {
        didSet { UserDefaults.standard.set(notificationsEnabled, forKey: "notificationsEnabled") }
    }
    @Published var defaultSpeed: Double {
        didSet { UserDefaults.standard.set(defaultSpeed, forKey: "defaultSpeed") }
    }
    /// Base URL of the GosaKino server for the admin menu (token not stored).
    @Published var adminServerURL: String {
        didSet { UserDefaults.standard.set(adminServerURL, forKey: "adminServerURL") }
    }

    init() {
        let d = UserDefaults.standard
        catalogURL = d.string(forKey: "catalogURL") ?? ""
        botEndpoint = d.string(forKey: "botEndpoint") ?? ""
        botUsername = d.string(forKey: "botUsername") ?? ""
        notificationsEnabled = d.object(forKey: "notificationsEnabled") as? Bool ?? true
        let speed = d.double(forKey: "defaultSpeed")
        defaultSpeed = speed > 0 ? speed : 1.0
        adminServerURL = d.string(forKey: "adminServerURL") ?? ""
        load()
        if accounts.isEmpty {
            // First account on the device is the owner (admin).
            let first = Account(name: "Гость", role: "owner")
            accounts = [first]
            currentAccountID = first.id
            save()
        }
        ensureOwner()
        if currentAccountID == nil { currentAccountID = accounts.first?.id }
    }

    var currentAccount: Account? {
        accounts.first { $0.id == currentAccountID } ?? accounts.first
    }

    /// Admin menu is visible only to the owner account.
    var isAdmin: Bool { currentAccount?.isAdmin == true }

    /// Migration: exactly the first account becomes owner if none is.
    private func ensureOwner() {
        guard !accounts.isEmpty, !accounts.contains(where: \.isOwner) else { return }
        accounts[0].role = "owner"
        save()
    }

    // MARK: Accounts

    @discardableResult
    func addAccount(name: String) -> Account {
        let palette = ["FF2E88", "FF5CA8", "B565D8", "4EA5D9", "7FB069", "FF8A5C"]
        let account = Account(name: name.isEmpty ? "Профиль" : name,
                              colorHex: palette[accounts.count % palette.count],
                              role: accounts.isEmpty ? "owner" : "viewer")
        accounts.append(account)
        currentAccountID = account.id
        save()
        return account
    }

    func renameAccount(_ id: UUID, name: String, inviteCode: String) {
        guard let idx = accounts.firstIndex(where: { $0.id == id }) else { return }
        if !name.trimmingCharacters(in: .whitespaces).isEmpty { accounts[idx].name = name }
        accounts[idx].inviteCode = inviteCode.trimmingCharacters(in: .whitespaces)
        save()
    }

    func deleteAccount(_ id: UUID) {
        guard accounts.count > 1 else { return }
        accounts.removeAll { $0.id == id }
        progress = progress.filter { $0.value.accountID != id }
        favorites[id.uuidString] = nil
        notifySeries[id.uuidString] = nil
        watchlist[id.uuidString] = nil
        if currentAccountID == id { currentAccountID = accounts.first?.id }
        ensureOwner()
        save()
    }

    func switchAccount(_ id: UUID) {
        currentAccountID = id
        save()
    }

    // MARK: Progress

    func progressFor(episodeID: String) -> WatchProgress? {
        guard let account = currentAccount else { return nil }
        return progress["\(account.id.uuidString)|\(episodeID)"]
    }

    func saveProgress(seriesID: String, episodeID: String,
                      positionSec: Double, durationSec: Double) {
        guard let account = currentAccount, durationSec > 0, positionSec >= 0 else { return }
        let item = WatchProgress(accountID: account.id, seriesID: seriesID,
                                 episodeID: episodeID, positionSec: positionSec,
                                 durationSec: durationSec)
        progress[item.id] = item
        // Starting an episode puts the series into "Смотрю" unless the user
        // already filed it under another status.
        if item.isStarted, status(for: seriesID) == nil {
            var list = watchlist[account.id.uuidString] ?? [:]
            list[seriesID] = WatchListStatus.watching.rawValue
            watchlist[account.id.uuidString] = list
        }
        save()
    }

    func clearProgress(episodeID: String) {
        guard let account = currentAccount else { return }
        progress["\(account.id.uuidString)|\(episodeID)"] = nil
        save()
    }

    /// "Продолжить" for the current account, newest first.
    func continueItems(catalog: [Series]) -> [ContinueItem] {
        guard let account = currentAccount else { return [] }
        let byID = Dictionary(uniqueKeysWithValues: catalog.map { ($0.id, $0) })
        return progress.values
            .filter { $0.accountID == account.id && $0.isStarted }
            .sorted { $0.updatedAt > $1.updatedAt }
            .compactMap { p in
                guard let series = byID[p.seriesID],
                      let episode = series.episode(id: p.episodeID) else { return nil }
                return ContinueItem(series: series, episode: episode, progress: p)
            }
    }

    /// Episode the big play button should start: in-progress first, then
    /// the first unfinished one, else the last episode.
    func resumeEpisode(for series: Series) -> Episode? {
        for episode in series.allEpisodes {
            if let progress = progressFor(episodeID: episode.id) {
                if progress.isStarted { return episode }
                if progress.isFinished { continue }
            }
            return episode
        }
        return series.allEpisodes.last
    }

    // MARK: Favorites & notify subscriptions

    func isFavorite(_ seriesID: String) -> Bool {
        guard let account = currentAccount else { return false }
        return favorites[account.id.uuidString]?.contains(seriesID) ?? false
    }

    func toggleFavorite(_ seriesID: String) {
        guard let account = currentAccount else { return }
        var list = favorites[account.id.uuidString] ?? []
        if let idx = list.firstIndex(of: seriesID) { list.remove(at: idx) }
        else { list.append(seriesID) }
        favorites[account.id.uuidString] = list
        save()
    }

    func favoriteSeries(catalog: [Series]) -> [Series] {
        guard let account = currentAccount else { return [] }
        let ids = favorites[account.id.uuidString] ?? []
        let byID = Dictionary(uniqueKeysWithValues: catalog.map { ($0.id, $0) })
        return ids.compactMap { byID[$0] }
    }

    func isNotifyOn(_ seriesID: String) -> Bool {
        guard let account = currentAccount else { return false }
        return notifySeries[account.id.uuidString]?.contains(seriesID) ?? false
    }

    func toggleNotify(_ seriesID: String) {
        guard let account = currentAccount else { return }
        var list = notifySeries[account.id.uuidString] ?? []
        if let idx = list.firstIndex(of: seriesID) { list.remove(at: idx) }
        else { list.append(seriesID) }
        notifySeries[account.id.uuidString] = list
        save()
    }

    // MARK: Watch list ("Я смотрю")

    func status(for seriesID: String) -> WatchListStatus? {
        guard let account = currentAccount,
              let raw = watchlist[account.id.uuidString]?[seriesID]
        else { return nil }
        return WatchListStatus(rawValue: raw)
    }

    func setStatus(_ status: WatchListStatus?, for seriesID: String) {
        guard let account = currentAccount else { return }
        var list = watchlist[account.id.uuidString] ?? [:]
        list[seriesID] = status?.rawValue
        watchlist[account.id.uuidString] = list
        save()
    }

    func series(withStatus status: WatchListStatus,
                catalog: [Series]) -> [Series] {
        guard let account = currentAccount else { return [] }
        let ids = watchlist[account.id.uuidString] ?? [:]
        return catalog.filter { ids[$0.id] == status.rawValue }
    }

    func count(withStatus status: WatchListStatus) -> Int {
        guard let account = currentAccount else { return 0 }
        return (watchlist[account.id.uuidString] ?? [:]).values
            .filter { $0 == status.rawValue }.count
    }

    /// Profile statistics for the current account only.
    func statistics(catalog: [Series]) -> ProfileStats {
        guard let account = currentAccount else { return ProfileStats() }
        return ProfileStats.compute(
            progress: progress.values.filter { $0.accountID == account.id },
            catalog: catalog,
            favoriteCount: favorites[account.id.uuidString]?.count ?? 0)
    }

    // MARK: Backup JSON

    func exportBackup() -> Data? {
        let backup = Backup(accounts: accounts, currentAccountID: currentAccountID,
                            progress: Array(progress.values),
                            favorites: favorites, notifySeries: notifySeries,
                            watchlist: watchlist)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        return try? encoder.encode(backup)
    }

    func importBackup(_ data: Data) throws {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let backup = try decoder.decode(Backup.self, from: data)
        accounts = backup.accounts.isEmpty ? accounts : backup.accounts
        ensureOwner()
        currentAccountID = backup.currentAccountID ?? accounts.first?.id
        progress = Dictionary(uniqueKeysWithValues: backup.progress.map { ($0.id, $0) })
        favorites = backup.favorites
        notifySeries = backup.notifySeries
        watchlist = backup.watchlist ?? [:]
        save()
    }

    // MARK: Persistence

    private struct Persisted: Codable {
        var accounts: [Account]
        var currentAccountID: UUID?
        var progress: [WatchProgress]
        var favorites: [String: [String]]
        var notifySeries: [String: [String]]
        var watchlist: [String: [String: String]]?  // optional: older files
    }

    private var fileURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory,
                                           in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("gosakino-store.json")
    }

    private func load() {
        guard let data = try? Data(contentsOf: fileURL),
              let decoded = try? JSONDecoder().decode(Persisted.self, from: data)
        else { return }
        accounts = decoded.accounts
        currentAccountID = decoded.currentAccountID
        progress = Dictionary(uniqueKeysWithValues: decoded.progress.map { ($0.id, $0) })
        favorites = decoded.favorites
        notifySeries = decoded.notifySeries
        watchlist = decoded.watchlist ?? [:]
    }

    private func save() {
        let persisted = Persisted(accounts: accounts, currentAccountID: currentAccountID,
                                  progress: Array(progress.values),
                                  favorites: favorites, notifySeries: notifySeries,
                                  watchlist: watchlist)
        if let data = try? JSONEncoder().encode(persisted) {
            try? data.write(to: fileURL, options: .atomic)
        }
    }
}
