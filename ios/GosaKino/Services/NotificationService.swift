import Foundation
import UserNotifications

/// Notifications.
/// Honest limits: an unsigned IPA / LiveContainer build has no APNs push
/// entitlement, so real remote push to this app is impossible. The working
/// route is the Telegram bot: the app POSTs subscription events to our bot
/// server (token stays on the server), and the bot messages the user in
/// Telegram when a new episode appears. Local notifications work only while
/// iOS lets the app run / on a schedule set in advance.
enum NotificationService {

    static func requestLocalPermission() async -> Bool {
        let center = UNUserNotificationCenter.current()
        return (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
    }

    static func localStatus() async -> UNAuthorizationStatus {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    /// Schedule a local reminder (e.g. "новая серия" check reminder).
    static func scheduleLocal(title: String, body: String, after seconds: TimeInterval) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(seconds, 60),
                                                        repeats: false)
        let request = UNNotificationRequest(identifier: UUID().uuidString,
                                            content: content, trigger: trigger)
        UNUserNotificationCenter.current().add(request)
    }

    struct BotEvent: Codable {
        var event: String            // subscribe | unsubscribe | favorite | progress
        var inviteCode: String       // links profile to Telegram user on the server
        var accountName: String
        var seriesID: String?
        var seriesTitle: String?
        var episodeID: String?
    }

    /// POST an event to the bot server. Returns a human-readable result.
    @discardableResult
    static func sendToBot(endpoint: String, event: BotEvent) async -> String {
        let trimmed = endpoint.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let url = URL(string: trimmed) else {
            return "Адрес сервера бота не задан в настройках — уведомление не отправлено."
        }
        guard url.scheme == "https" else {
            return "Сервер бота должен быть по HTTPS — уведомление не отправлено."
        }
        if event.inviteCode.isEmpty {
            return "У профиля нет кода приглашения — бот не знает, кому писать. Задай код в настройках профиля."
        }
        do {
            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.timeoutInterval = 10
            request.httpBody = try JSONEncoder().encode(event)
            let (_, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) {
                return "Бот получил подписку."
            }
            let code = (response as? HTTPURLResponse)?.statusCode ?? -1
            return "Сервер бота ответил \(code) — подписка не подтверждена."
        } catch {
            return "Сервер бота недоступен: \(error.localizedDescription)"
        }
    }

    static func botURL(username: String) -> URL? {
        let name = username.trimmingCharacters(in: CharacterSet(charactersIn: "@ \n"))
        guard !name.isEmpty else { return nil }
        return URL(string: "https://t.me/\(name)")
    }
}
