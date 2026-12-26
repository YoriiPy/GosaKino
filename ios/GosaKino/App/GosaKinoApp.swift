import SwiftUI
import AVFoundation

@main
struct GosaKinoApp: App {
    @StateObject private var store = Store()
    @StateObject private var catalog = CatalogService()
    @StateObject private var downloads = DownloadService()

    init() {
        // Playback category up front so background audio / PiP have a chance
        // when the system allows them (LiveContainer may still kill us).
        try? AVAudioSession.sharedInstance().setCategory(.playback,
                                                        mode: .moviePlayback)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(store)
                .environmentObject(catalog)
                .environmentObject(downloads)
                .preferredColorScheme(.dark)
                .tint(Theme.accent)
                .task { await catalog.load(catalogURL: store.catalogURL) }
        }
    }
}

enum AppTab: Hashable {
    case home, search, schedule, watching, profile
}

/// Five tabs in the AniMovie-style layout, own implementation:
/// Главная · Поиск · Расписание · Я смотрю · Профиль.
/// The tab bar itself is system Liquid Glass on iOS 26.
struct RootView: View {
    @EnvironmentObject private var store: Store
    @State private var tab: AppTab = .home
    /// Genre picked on Home, applied as a filter in Search.
    @State private var searchGenre: String?

    var body: some View {
        ZStack {
        if !store.isLoggedIn {
            AuthView()
                .transition(.opacity.combined(with: .scale(scale: 0.97)))
        } else {
        TabView(selection: $tab) {
            Tab("Главная", systemImage: "house.fill", value: AppTab.home) {
                HomeView(
                    onGenre: { genre in
                        searchGenre = genre
                        withAnimation(.spring(response: 0.4, dampingFraction: 0.8)) {
                            tab = .search
                        }
                    },
                    onOpenSchedule: {
                        withAnimation(.spring(response: 0.4, dampingFraction: 0.8)) {
                            tab = .schedule
                        }
                    },
                    onOpenWatching: {
                        withAnimation(.spring(response: 0.4, dampingFraction: 0.8)) {
                            tab = .watching
                        }
                    }
                )
            }
            Tab("Поиск", systemImage: "magnifyingglass", value: AppTab.search) {
                SearchView(externalGenre: $searchGenre)
            }
            Tab("Расписание", systemImage: "calendar", value: AppTab.schedule) {
                ScheduleView()
            }
            Tab("Я смотрю", systemImage: "play.rectangle.on.rectangle.fill",
                value: AppTab.watching) {
                WatchingView()
            }
            Tab("Профиль", systemImage: "person.crop.circle.fill",
                value: AppTab.profile) {
                ProfileView()
            }
        }
        .background(AmbientBackground())
        .transition(.opacity.combined(with: .scale(scale: 1.03)))
        }
        }
        .animation(.spring(response: 0.5, dampingFraction: 0.82),
                   value: store.isLoggedIn)
        .animation(.spring(response: 0.4, dampingFraction: 0.8), value: tab)
    }
}

/// GosaKino wordmark: white "Gosa", pink "Kino".
struct Wordmark: View {
    var size: CGFloat = 26
    var body: some View {
        HStack(spacing: 0) {
            Text("Gosa")
                .foregroundStyle(.white)
            Text("Kino")
                .foregroundStyle(Theme.accentGradient)
        }
        .font(.system(size: size, weight: .black, design: .rounded))
        .shadow(color: Theme.accent.opacity(0.45), radius: 10)
        .accessibilityLabel("GosaKino")
    }
}
