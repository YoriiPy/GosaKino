import SwiftUI

/// GosaKino design system, written from scratch:
/// pure black background, hot-pink accent, white text, and Liquid Glass
/// materials (iOS 26 `glassEffect` for floating controls, system materials
/// for content cards so posters stay readable).
enum Theme {
    static let background = Color.black
    static let surface = Color(red: 0.055, green: 0.045, blue: 0.060)       // #0E0B0F
    static let surfaceRaised = Color(red: 0.105, green: 0.085, blue: 0.115)  // #1B151D
    static let accent = Color(red: 1.0, green: 0.18, blue: 0.53)             // #FF2E88
    static let accentBright = Color(red: 1.0, green: 0.36, blue: 0.66)       // #FF5CA8
    static let accentDeep = Color(red: 0.78, green: 0.08, blue: 0.38)        // #C71461
    static let text = Color.white
    static let muted = Color(red: 0.72, green: 0.68, blue: 0.72)
    static let danger = Color(red: 1.0, green: 0.35, blue: 0.35)

    static let cardRadius: CGFloat = 18
    static let posterRadius: CGFloat = 14

    static var accentGradient: LinearGradient {
        LinearGradient(colors: [accentBright, accent, accentDeep],
                       startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    /// Soft pink glow used behind heroes and the profile header.
    static var heroGlow: RadialGradient {
        RadialGradient(colors: [accent.opacity(0.13), .clear],
                       center: .topTrailing, startRadius: 0, endRadius: 420)
    }

    static func hex(_ hex: String) -> Color {
        var value: UInt64 = 0
        Scanner(string: hex).scanHexInt64(&value)
        return Color(
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255
        )
    }
}

// MARK: - Animations (1.1.6: visible everywhere, not just hero)

/// Button press: quick spring shrink to 0.92 + fade. Replaces `.plain`
/// on cards, chips and player controls so every tap is felt.
struct PressableButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.92 : 1.0)
            .opacity(configuration.isPressed ? 0.82 : 1.0)
            .animation(.spring(response: 0.28, dampingFraction: 0.62),
                       value: configuration.isPressed)
    }
}

/// Card entrance: fade + rise 22pt + scale from 0.94, springy.
struct CardAppear: ViewModifier {
    var delay: Double = 0
    @State private var shown = false
    func body(content: Content) -> some View {
        content
            .opacity(shown ? 1 : 0)
            .scaleEffect(shown ? 1 : 0.94)
            .offset(y: shown ? 0 : 22)
            .onAppear {
                withAnimation(.spring(response: 0.5, dampingFraction: 0.78)
                    .delay(delay)) { shown = true }
            }
    }
}

extension View {
    func cardAppear(delay: Double = 0) -> some View {
        modifier(CardAppear(delay: delay))
    }
}

// MARK: - Liquid Glass helpers

extension View {
    /// Content card: flat dark surface + thin gradient hairline + top
    /// highlight, all clipped to the card. No glassEffect/blur/shadows
    /// here: dozens of refractive cards in a ScrollView lagged and their
    /// specular overlays bled over neighbouring cards (profile bug).
    /// Real Liquid Glass stays on floating pills/circles only.
    func glassCard(radius: CGFloat = Theme.cardRadius) -> some View {
        background(Theme.surface, in: RoundedRectangle(cornerRadius: radius))
            .overlay(alignment: .top) {
                Capsule()
                    .fill(LinearGradient(
                        colors: [.clear, .white.opacity(0.55), .clear],
                        startPoint: .leading, endPoint: .trailing))
                    .frame(height: 1.5)
                    .padding(.horizontal, radius)
                    .padding(.top, 1)
            }
            .overlay(
                RoundedRectangle(cornerRadius: radius)
                    .stroke(
                        LinearGradient(
                            colors: [.white.opacity(0.28), .white.opacity(0.05),
                                     Theme.accent.opacity(0.22)],
                            startPoint: .topLeading, endPoint: .bottomTrailing),
                        lineWidth: 1)
            )
            .clipShape(RoundedRectangle(cornerRadius: radius))
    }

    /// Floating control pill in real Liquid Glass; pink-tinted when active.
    func glassPill(active: Bool = false) -> some View {
        glassEffect(
            active
                ? .regular.tint(Theme.accent.opacity(0.65)).interactive()
                : .regular.interactive(),
            in: Capsule()
        )
        .overlay(Capsule().stroke(
            LinearGradient(colors: [.white.opacity(0.85), .white.opacity(0.12),
                                    Theme.accent.opacity(0.35)],
                           startPoint: .topLeading, endPoint: .bottomTrailing),
            lineWidth: 1))
        .overlay(alignment: .top) {
            Capsule()
                .fill(LinearGradient(colors: [.clear, .white.opacity(0.9), .clear],
                                     startPoint: .leading, endPoint: .trailing))
                .frame(height: 1.6)
                .padding(.horizontal, 18).padding(.top, 1)
                .blur(radius: 0.4)
        }
        .shadow(color: .black.opacity(0.4), radius: 10, y: 4)
    }

    /// Round floating control (player, hero actions) in Liquid Glass.
    func glassCircle(active: Bool = false) -> some View {
        glassEffect(
            active
                ? .regular.tint(Theme.accent.opacity(0.65)).interactive()
                : .regular.interactive(),
            in: Circle()
        )
        .overlay(Circle().stroke(
            LinearGradient(colors: [.white.opacity(0.9), .white.opacity(0.10),
                                    Theme.accent.opacity(0.4)],
                           startPoint: .topLeading, endPoint: .bottomTrailing),
            lineWidth: 1))
        .overlay(alignment: .topLeading) {
            Ellipse()
                .fill(.white.opacity(0.55))
                .frame(width: 22, height: 10)
                .offset(x: 7, y: 4)
                .allowsHitTesting(false)
        }
        .shadow(color: .black.opacity(0.4), radius: 10, y: 4)
    }
}

/// Ambient backdrop the glass refracts: black + blurred pink/violet orbs.
/// Without something colourful behind it, Liquid Glass reads as flat grey.
struct AmbientBackground: View {
    var body: some View {
        ZStack {
            Theme.background
            Theme.heroGlow
        }
        .ignoresSafeArea()
    }
}

// MARK: - Posters and backdrops

struct PosterView: View {
    var urlString: String?
    var title: String
    var width: CGFloat = 132
    var height: CGFloat = 188
    var radius: CGFloat = Theme.posterRadius

    var body: some View {
        ZStack {
            placeholderGradient
            if let urlString, let url = URL(string: urlString) {
                AsyncImage(url: url) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                            .transition(.opacity)
                    default:
                        placeholder
                    }
                }
            } else {
                placeholder
            }
        }
        .frame(width: width, height: height)
        .clipped()
        .clipShape(RoundedRectangle(cornerRadius: radius))
        .overlay(
            RoundedRectangle(cornerRadius: radius)
                .stroke(.white.opacity(0.14), lineWidth: 1)
        )
        .shadow(color: .black.opacity(0.5), radius: 10, y: 5)
    }

    /// Own placeholder art: black-to-pink gradient, big initial, title.
    private var placeholderGradient: some View {
        LinearGradient(
            colors: [Theme.surfaceRaised, Color(red: 0.08, green: 0.07, blue: 0.09),
                     Theme.accentDeep.opacity(0.35), .black],
            startPoint: .topLeading, endPoint: .bottomTrailing)
    }

    private var placeholder: some View {
        VStack(spacing: 6) {
            Image(systemName: "film.fill")
                .font(.system(size: min(width, height) * 0.16, weight: .semibold))
                .foregroundStyle(Theme.accentBright.opacity(0.9))
            Text(String(title.prefix(1)).uppercased())
                .font(.system(size: min(width, height) * 0.34, weight: .black,
                              design: .rounded))
                .foregroundStyle(.white.opacity(0.92))
                .shadow(color: Theme.accent.opacity(0.8), radius: 12)
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white.opacity(0.85))
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .padding(.horizontal, 8)
        }
        .padding(6)
    }
}

/// Wide artwork (backdrop, episode still) with the same placeholder.
struct BackdropView: View {
    var urlString: String?
    var title: String
    var height: CGFloat = 210
    var radius: CGFloat = 0

    var body: some View {
        GeometryReader { geo in
            PosterView(urlString: urlString, title: title,
                       width: geo.size.width, height: height, radius: radius)
        }
        .frame(height: height)
    }
}

// MARK: - Small components

struct ProgressBar: View {
    var fraction: Double
    var height: CGFloat = 4
    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(.white.opacity(0.18))
                Capsule().fill(Theme.accentGradient)
                    .frame(width: geo.size.width * min(max(fraction, 0), 1))
                    .animation(.spring(response: 0.45, dampingFraction: 0.85),
                               value: fraction)
            }
        }
        .frame(height: height)
    }
}

/// Filter / season chip: Liquid Glass pill, pink when selected.
struct Chip: View {
    var text: String
    var icon: String? = nil
    var selected: Bool
    var action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if let icon { Image(systemName: icon).font(.caption.weight(.bold)) }
                Text(text).font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(selected ? .white : Theme.text.opacity(0.9))
            .padding(.horizontal, 15).padding(.vertical, 9)
            .glassPill(active: selected)
            .animation(.spring(response: 0.35, dampingFraction: 0.7),
                       value: selected)
        }
        .buttonStyle(PressableButtonStyle())
    }
}

/// Small glass meta pill (year, rating, status...) over artwork.
struct MetaPill: View {
    var text: String
    var icon: String? = nil
    var pink: Bool = false
    var body: some View {
        HStack(spacing: 4) {
            if let icon { Image(systemName: icon).font(.caption2.weight(.bold)) }
            Text(text).font(.caption.weight(.bold))
        }
        .foregroundStyle(pink ? Theme.accentBright : .white)
        .padding(.horizontal, 9).padding(.vertical, 5)
        .glassEffect(.regular, in: Capsule())
    }
}

struct NewBadge: View {
    var body: some View {
        Text("НОВОЕ")
            .font(.caption2.weight(.black))
            .foregroundStyle(.white)
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(Theme.accentGradient, in: Capsule())
            .shadow(color: Theme.accent.opacity(0.55), radius: 8)
    }
}

struct SectionHeader: View {
    var title: String
    var subtitle: String? = nil
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 8) {
                Capsule().fill(Theme.accentGradient).frame(width: 4, height: 20)
                Text(title).font(.title3.weight(.bold)).foregroundStyle(Theme.text)
            }
            if let subtitle {
                Text(subtitle).font(.caption).foregroundStyle(Theme.muted)
                    .padding(.leading, 12)
            }
        }
    }
}

struct EmptyState: View {
    var icon: String
    var title: String
    var message: String
    var body: some View {
        VStack(spacing: 12) {
            Image(systemName: icon)
                .font(.system(size: 34, weight: .semibold))
                .foregroundStyle(Theme.accentBright)
                .frame(width: 78, height: 78)
                .glassCircle()
            Text(title).font(.headline).foregroundStyle(Theme.text)
            Text(message)
                .font(.subheadline).foregroundStyle(Theme.muted)
                .multilineTextAlignment(.center)
        }
        .padding(28)
        .frame(maxWidth: .infinity)
    }
}

struct AvatarView: View {
    var account: Account
    var size: CGFloat = 36
    var body: some View {
        ZStack {
            Circle().fill(
                LinearGradient(colors: [Theme.hex(account.colorHex),
                                        Theme.accentDeep],
                               startPoint: .topLeading, endPoint: .bottomTrailing))
            Text(account.initial)
                .font(.system(size: size * 0.42, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
        }
        .frame(width: size, height: size)
        .overlay(Circle().stroke(.white.opacity(0.35), lineWidth: 1))
        .shadow(color: Theme.accent.opacity(0.45), radius: 8)
    }
}

// MARK: - Series card and row (shared by home, search, lists)

struct SeriesCard: View {
    var series: Series
    var width: CGFloat = 132
    @EnvironmentObject private var store: Store

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            ZStack(alignment: .topLeading) {
                PosterView(urlString: series.posterUrl, title: series.title,
                           width: width, height: width * 1.42)
                HStack {
                    if series.isNew { NewBadge() }
                    Spacer()
                    if let status = store.status(for: series.id) {
                        Image(systemName: status.icon)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(.white)
                            .padding(6)
                            .glassCircle(active: true)
                    }
                }
                .padding(7)
                .frame(width: width)
            }
            Text(series.title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.text).lineLimit(2)
                .frame(height: 38, alignment: .topLeading)
            HStack(spacing: 6) {
                if series.year > 0 { Text(String(series.year)) }
                if series.rating > 0 {
                    Label(String(format: "%.1f", series.rating),
                          systemImage: "star.fill")
                        .foregroundStyle(Theme.accentBright)
                }
                if let status = series.statusTitle { Text(status) }
            }
            .font(.caption).foregroundStyle(Theme.muted)
            .lineLimit(1)
        }
        .frame(width: width, alignment: .leading)
        .cardAppear()
    }
}

struct SeriesRow: View {
    var series: Series
    var trailing: String? = nil
    @EnvironmentObject private var store: Store

    var body: some View {
        HStack(spacing: 13) {
            PosterView(urlString: series.posterUrl, title: series.title,
                       width: 56, height: 80, radius: 10)
            VStack(alignment: .leading, spacing: 4) {
                Text(series.title)
                    .font(.headline).foregroundStyle(Theme.text).lineLimit(2)
                Text(metaLine)
                    .font(.caption).foregroundStyle(Theme.muted).lineLimit(1)
                HStack(spacing: 8) {
                    Text("\(series.seasons.count) сез. · \(series.episodeCount) сер.")
                    if let status = store.status(for: series.id) {
                        Label(status.title, systemImage: status.icon)
                            .foregroundStyle(Theme.accentBright)
                    }
                }
                .font(.caption).foregroundStyle(Theme.muted)
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 6) {
                if series.rating > 0 {
                    Label(String(format: "%.1f", series.rating),
                          systemImage: "star.fill")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(Theme.accentBright)
                }
                if let trailing {
                    Text(trailing).font(.caption2.weight(.semibold))
                        .foregroundStyle(Theme.muted)
                }
            }
        }
        .padding(10)
        .glassCard(radius: 16)
        .cardAppear()
    }

    private var metaLine: String {
        [series.year > 0 ? String(series.year) : nil,
         series.genres.isEmpty ? nil : series.genres.joined(separator: ", "),
         series.statusTitle]
            .compactMap { $0 }.joined(separator: " · ")
    }
}

/// Menu that files a series into a "Я смотрю" list (or removes it).
struct WatchStatusMenu: View {
    var series: Series
    @EnvironmentObject private var store: Store

    var body: some View {
        Menu {
            ForEach(WatchListStatus.allCases) { status in
                Button { store.setStatus(status, for: series.id) } label: {
                    if store.status(for: series.id) == status {
                        Label(status.title, systemImage: "checkmark")
                    } else {
                        Label(status.title, systemImage: status.icon)
                    }
                }
            }
            if store.status(for: series.id) != nil {
                Button(role: .destructive) {
                    store.setStatus(nil, for: series.id)
                } label: {
                    Label("Убрать из списка", systemImage: "trash")
                }
            }
        } label: {
            let current = store.status(for: series.id)
            Label(current?.title ?? "В список",
                  systemImage: current?.icon ?? "plus")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 14).padding(.vertical, 11)
                .glassPill(active: current != nil)
        }
    }
}

// MARK: - Formatting

func formatTime(_ seconds: Double) -> String {
    guard seconds.isFinite, seconds >= 0 else { return "0:00" }
    let total = Int(seconds)
    let h = total / 3600, m = (total % 3600) / 60, s = total % 60
    if h > 0 { return String(format: "%d:%02d:%02d", h, m, s) }
    return String(format: "%d:%02d", m, s)
}

func formatBytes(_ bytes: Int64) -> String {
    ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
}

func formatDateShort(_ date: Date) -> String {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "ru_RU")
    formatter.dateFormat = "d MMMM"
    return formatter.string(from: date)
}

/// 1 = Monday ... 7 = Sunday.
func weekdayName(_ weekday: Int, short: Bool = false) -> String {
    let full = ["Понедельник", "Вторник", "Среда", "Четверг",
                "Пятница", "Суббота", "Воскресенье"]
    let brief = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"]
    guard (1...7).contains(weekday) else { return "" }
    return short ? brief[weekday - 1] : full[weekday - 1]
}
