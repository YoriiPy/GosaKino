import Foundation

/// Admin API of the GosaKino server: save a whole series layout in one call.
///
/// POST {base}/api/v1/admin/shows       — create (title, description, poster,
///                                        backdrop, seasons -> episodes)
/// PUT  {base}/api/v1/admin/shows/{id}  — update existing
///
/// Needs the server owner account's Bearer token. The server re-checks the
/// role itself: a viewer token gets 403 owner_only, so hiding the menu in
/// the app is convenience, not the protection. The token is never stored.
enum AdminService {

    /// Strip trailing slashes and a trailing /api/v1 from the server address.
    static func normalizeBase(_ raw: String) -> String {
        var base = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while base.hasSuffix("/") { base.removeLast() }
        if base.hasSuffix("/api/v1") {
            base = String(base.dropLast("/api/v1".count))
            while base.hasSuffix("/") { base.removeLast() }
        }
        return base
    }

    /// Returns a human-readable result line for the admin screen.
    static func saveShowLayout(serverURL: String, ownerToken: String,
                               existingShowID: Int?, layoutJSON: Data) async -> String {
        let base = normalizeBase(serverURL)
        if base.isEmpty { return "Укажи адрес сервера GosaKino" }
        guard base.hasPrefix("http://") || base.hasPrefix("https://") else {
            return "Адрес сервера должен начинаться с https://"
        }
        let token = ownerToken.trimmingCharacters(in: .whitespacesAndNewlines)
        if token.isEmpty {
            return "Введи токен владельца сервера (логин на сервере)"
        }
        let path = existingShowID.map { "/api/v1/admin/shows/\($0)" }
            ?? "/api/v1/admin/shows"
        guard let url = URL(string: base + path) else {
            return "Адрес сервера не разобрался: \(base)"
        }
        var request = URLRequest(url: url)
        request.httpMethod = existingShowID == nil ? "POST" : "PUT"
        request.timeoutInterval = 15
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.httpBody = layoutJSON
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            let json = (try? JSONSerialization.jsonObject(with: data))
                as? [String: Any]
            if (200..<300).contains(code) {
                let title = json?["title"] as? String ?? ""
                return "Готово: макет «\(title)» сохранён на сервере GosaKino"
            }
            switch code {
            case 401:
                return "Сервер: токен не принят (401). Войди владельцем заново"
            case 403:
                return "Сервер: отказ, это не аккаунт владельца (403)"
            default:
                let error = json?["error"] as? String ?? ""
                return "Сервер ответил \(code)" + (error.isEmpty ? "" : " (\(error))")
            }
        } catch {
            return "Не достучался до сервера: \(error.localizedDescription)"
        }
    }
}
