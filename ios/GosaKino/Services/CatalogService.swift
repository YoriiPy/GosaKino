import Foundation
import Combine

/// Catalog loading. If a catalog URL is set in settings, fetch JSON from our
/// server (SQLite catalog; streamUrl points at the server proxy of the
/// Telegram file). No demo catalog: empty URL / failure = empty catalog,
/// series are added through the bot. Same contract as Android TV.
@MainActor
final class CatalogService: ObservableObject {
    @Published var series: [Series] = []
        @Published var isLoading: Bool = false
    @Published var errorText: String?
    @Published var lastLoadedAt: Date?

    func load(catalogURL: String) async {
        let trimmed = catalogURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let url = URL(string: trimmed) else {
            series = []
            errorText = nil
            return
        }
        isLoading = true
        defer { isLoading = false }
        do {
            var request = URLRequest(url: url)
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            request.timeoutInterval = 15
            let (data, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
                throw NSError(domain: "GosaKino", code: http.statusCode,
                              userInfo: [NSLocalizedDescriptionKey: "Сервер ответил \(http.statusCode)"])
            }
            let decoded = try JSONDecoder().decode(CatalogResponse.self, from: data)
            series = decoded.series
            errorText = nil
            lastLoadedAt = Date()
        } catch {
            // Keep whatever we already show; surface the error honestly.
            errorText = "Каталог не загрузился: \(error.localizedDescription)."
        }
    }

    var genres: [String] {
        Array(Set(series.flatMap(\.genres))).sorted()
    }

    func search(_ query: String) -> [Series] {
        let q = query.trimmingCharacters(in: .whitespaces).lowercased()
        guard !q.isEmpty else { return series }
        return series.filter {
            $0.title.lowercased().contains(q)
                || ($0.originalTitle?.lowercased().contains(q) ?? false)
                || $0.genres.contains { $0.lowercased().contains(q) }
                || $0.description.lowercased().contains(q)
        }
    }
}
