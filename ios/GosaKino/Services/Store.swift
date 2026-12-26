import Foundation
import Combine
import CryptoKit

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
    /// Signed-in session (registration / login screen gates the app).
    @Published var isLoggedIn: Bool {
        didSet { UserDefaults.standard.set(isLoggedIn, forKey: "isLoggedIn") }
    }

    init() {
        let d = UserDefaults.standard
        // Default: our server catalog, so published series show up without
        // manual setup. A manually entered address still wins.
        let savedCatalog = d.string(forKey: "catalogURL") ?? ""
        catalogURL = savedCatalog.isEmpty ? "https://serverniderlands.duckdns.org:8443/gosakino/catalog.json" : savedCatalog
        botEndpoint = d.string(forKey: "botEndpoint") ?? ""
        botUsername = d.string(forKey: "botUsername") ?? ""
        notificationsEnabled = d.object(forKey: "notificationsEnabled") as? Bool ?? true
        let speed = d.double(forKey: "defaultSpeed")
        defaultSpeed = speed > 0 ? speed : 1.0
        let savedAdmin = d.string(forKey: "adminServerURL") ?? ""
        adminServerURL = savedAdmin.isEmpty ? "https://serverniderlands.duckdns.org:8443/gosakino" : savedAdmin
        isLoggedIn = d.bool(forKey: "isLoggedIn")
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

    // MARK: Registration / login
    // Password is stored only as salted SHA-256. Email code: if the
    // GosaKino server address is set, the code is requested from
    // POST <server>/auth/email-code (server sends the mail); without a
    // server the code is verified locally and shown to the owner in the
    // UI, clearly labelled, so registration still works offline.

    private static func hash(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8))
            .map { String(format: "%02x", $0) }.joined()
    }

    /// Returns an error text, or nil on success. First registered
    /// account keeps the owner role (migrates the guest profile).
    func register(name: String, email: String, password: String) -> String? {
        let mail = email.trimmingCharacters(in: .whitespaces).lowercased()
        guard mail.contains("@"), mail.contains(".") else {
            return "Введи нормальную почту"
        }
        guard password.count >= 6 else { return "Пароль минимум 6 символов" }
        if accounts.contains(where: { $0.email == mail }) {
            return "Эта почта уже зарегистрирована, войди"
        }
        let salt = UUID().uuidString
        let cleanName = name.trimmingCharacters(in: .whitespaces)
        if let idx = accounts.firstIndex(where: { !$0.isRegistered }) {
            if !cleanName.isEmpty { accounts[idx].name = cleanName }
            accounts[idx].email = mail
            accounts[idx].passwordSalt = salt
            accounts[idx].passwordHash = Self.hash(salt + password)
            accounts[idx].emailVerified = false
            currentAccountID = accounts[idx].id
        } else {
            var account = addAccount(name: cleanName.isEmpty ? "Профиль" : cleanName)
            account.email = mail
            account.passwordSalt = salt
            account.passwordHash = Self.hash(salt + password)
            account.emailVerified = false
            if let idx = accounts.firstIndex(where: { $0.id == account.id }) {
                accounts[idx] = account
            }
            currentAccountID = account.id
        }
        ensureOwner()
        save()
        return nil
    }

    func login(email: String, password: String) -> String? {
        let mail = email.trimmingCharacters(in: .whitespaces).lowercased()
        guard let account = accounts.first(where: { $0.email == mail }),
              let salt = account.passwordSalt,
              account.passwordHash == Self.hash(salt + password) else {
            return "Почта или пароль не подходят"
        }
        currentAccountID = account.id
        isLoggedIn = true
        save()
        return nil
    }

    func logout() { isLoggedIn = false }

    // MARK: Bot login (phone button -> Telegram bot -> Start -> sync)
    // The app generates a one-time code and opens
    // https://t.me/VideoSoboyBot?start=gosakino_<code>. The user presses
    // Start, the bot confirms the code on the GosaKino server
    // (POST /api/v1/auth/bot-login/confirm, admin id only), and the app
    // polls /auth/bot-login/status. Without a server address the confirm
    // button completes the local sign-in and is labelled as such in UI.
    func makeBotLoginCode() -> String {
        let alphabet = Array("ABCDEFGHJKMNPQRSTUVWXYZ23456789")
        let code = String((0..<8).map { _ in alphabet.randomElement()! })
        let d = UserDefaults.standard
        d.set(Self.hash(code), forKey: "botLoginCodeHash")
        d.set(Date().timeIntervalSince1970 + 600, forKey: "botLoginExpiry")
        return code
    }

    /// Polls the server once; true when the bot confirmed the code.
    /// No server configured -> false (UI offers the local confirm).
    func botLoginConfirmed(code: String) async -> Bool {
        let base = adminServerURL.trimmingCharacters(in: .whitespaces)
        guard !base.isEmpty,
              let url = URL(string: base
                + "/api/v1/auth/bot-login/status?code=" + code)
        else { return false }
        guard let (data, response) = try? await URLSession.shared.data(from: url),
              (response as? HTTPURLResponse)?.statusCode == 200,
              let obj = try? JSONSerialization.jsonObject(with: data)
                as? [String: Any]
        else { return false }
        return (obj["status"] as? String) == "confirmed"
    }

    /// Completes sign-in after the bot sync: migrates the guest profile
    /// (keeps owner role for the first account), marks logged in.
    func loginViaBot(name: String) {
        let clean = name.trimmingCharacters(in: .whitespaces)
        if let idx = accounts.firstIndex(where: { !$0.isRegistered }) {
            if !clean.isEmpty { accounts[idx].name = clean }
            currentAccountID = accounts[idx].id
        } else if currentAccount == nil {
            _ = addAccount(name: clean.isEmpty ? "Профиль" : clean)
        }
        ensureOwner()
        isLoggedIn = true
        save()
    }

    /// Creates a 6-digit code, stores only its hash + expiry (10 min),
    /// and asks the server to mail it when a server address is set.
    /// Returns the code only in local mode (no server), else nil.
    func requestEmailCode() async -> String? {
        guard let account = currentAccount, let mail = account.email else {
            return nil
        }
        let code = String(format: "%06d", Int.random(in: 0...999_999))
        let d = UserDefaults.standard
        d.set(Self.hash(mail + code), forKey: "emailCodeHash")
        d.set(Date().timeIntervalSince1970 + 600, forKey: "emailCodeExpiry")
        let base = adminServerURL.trimmingCharacters(in: .whitespaces)
        if let url = URL(string: base + "/auth/email-code"), !base.isEmpty {
            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try? JSONSerialization.data(
                withJSONObject: ["email": mail, "code": code])
            if let (_, response) = try? await URLSession.shared.data(for: request),
               (response as? HTTPURLResponse)?.statusCode == 200 {
                return nil  // server mailed it
            }
        }
        return code  // local mode: UI shows it, labelled as such
    }

    func verifyEmailCode(_ code: String) -> Bool {
        guard let account = currentAccount, let mail = account.email else {
            return false
        }
        let d = UserDefaults.standard
        guard d.double(forKey: "emailCodeExpiry") > Date().timeIntervalSince1970,
              d.string(forKey: "emailCodeHash")
                == Self.hash(mail + code.trimmingCharacters(in: .whitespaces))
        else { return false }
        if let idx = accounts.firstIndex(where: { $0.id == account.id }) {
            accounts[idx].emailVerified = true
        }
        isLoggedIn = true
        save()
        return true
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
