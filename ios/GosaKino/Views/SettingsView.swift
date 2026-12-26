import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

struct SettingsView: View {
    @EnvironmentObject private var store: Store
    @EnvironmentObject private var catalog: CatalogService
    @EnvironmentObject private var downloads: DownloadService

    @State private var newAccountName = ""
    @State private var editingAccount: Account?
    @State private var notice: String?
    @State private var showImporter = false
    @State private var localAuthStatus: UNAuthorizationStatus = .notDetermined

    var body: some View {
        List {
            if let notice {
                Section {
                    Text(notice).font(.footnote)
                        .foregroundStyle(Theme.accentBright)
                }
            }
            accountsSection
            downloadsSection
            notificationsSection
            serverSection
            backupSection
            liveContainerSection
            aboutSection
        }
        .scrollContentBackground(.hidden)
        .background(AmbientBackground())
        .navigationTitle("Настройки GosaKino")
        .sheet(item: $editingAccount) { account in
            AccountEditView(account: account)
                .environmentObject(store)
        }
        .fileImporter(isPresented: $showImporter,
                      allowedContentTypes: [.json]) { result in
            switch result {
            case .success(let url):
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                do {
                    try store.importBackup(Data(contentsOf: url))
                    notice = "Бэкап импортирован: аккаунты, прогресс, избранное и списки восстановлены."
                } catch {
                    notice = "Импорт не удался: \(error.localizedDescription)"
                }
            case .failure(let error):
                notice = "Файл не выбран: \(error.localizedDescription)"
            }
        }
        .task {
            localAuthStatus = await NotificationService.localStatus()
        }
    }

    // MARK: Accounts

    private var accountsSection: some View {
        Section {
            ForEach(store.accounts) { account in
                HStack(spacing: 12) {
                    AvatarView(account: account, size: 38)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(account.name).foregroundStyle(Theme.text)
                        Text(account.roleTitle + " · " + (account.inviteCode.isEmpty
                             ? "код бота не задан" : "код бота: \(account.inviteCode)"))
                            .font(.caption).foregroundStyle(Theme.muted)
                    }
                    Spacer()
                    if account.id == store.currentAccountID {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundStyle(Theme.accent)
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture { store.switchAccount(account.id) }
                .swipeActions(edge: .trailing) {
                    if store.accounts.count > 1 {
                        Button(role: .destructive) {
                            store.deleteAccount(account.id)
                        } label: { Label("Удалить", systemImage: "trash") }
                    }
                    Button { editingAccount = account } label: {
                        Label("Изменить", systemImage: "pencil")
                    }
                    .tint(Theme.accent)
                }
            }
            HStack {
                TextField("Имя нового профиля", text: $newAccountName)
                    .foregroundStyle(Theme.text)
                Button("Добавить") {
                    let name = newAccountName.trimmingCharacters(in: .whitespaces)
                    guard !name.isEmpty else { return }
                    store.addAccount(name: name)
                    newAccountName = ""
                }
                .foregroundStyle(Theme.accent)
            }
        } header: {
            Text("Аккаунты")
        } footer: {
            Text("Профили локальные: у каждого свой прогресс, избранное и подписки. Друг другу прогресс не виден.")
        }
        .listRowBackground(Theme.surface)
    }

    // MARK: Downloads

    private var downloadsSection: some View {
        Section {
            HStack {
                Text("Офлайн: \(formatBytes(downloads.usedBytes)) из \(formatBytes(Limits.offlineLimitBytes))")
                    .foregroundStyle(Theme.text)
                Spacer()
            }
            ProgressBar(fraction: Double(downloads.usedBytes)
                        / Double(Limits.offlineLimitBytes))
            if downloads.sortedRecords.isEmpty {
                Text("Скачанных серий нет. Кнопка загрузки — на странице сериала.")
                    .font(.footnote).foregroundStyle(Theme.muted)
            }
            ForEach(downloads.sortedRecords) { record in
                VStack(alignment: .leading, spacing: 4) {
                    Text("\(record.seriesTitle) · \(record.episodeCode)")
                        .foregroundStyle(Theme.text).lineLimit(1)
                    Text(downloadStatus(record))
                        .font(.caption).foregroundStyle(Theme.muted)
                    if record.state == .downloading {
                        ProgressBar(fraction: record.progress)
                    }
                    if let error = record.errorText {
                        Text(error).font(.caption).foregroundStyle(Theme.danger)
                    }
                }
                .swipeActions(edge: .trailing) {
                    Button(role: .destructive) {
                        downloads.delete(episodeID: record.episodeID)
                    } label: { Label("Удалить", systemImage: "trash") }
                }
            }
        } header: {
            Text("Загрузки")
        } footer: {
            Text("Пауза отменяет загрузку, повторный старт качает файл заново. DRM-потоки не скачиваются.")
        }
        .listRowBackground(Theme.surface)
    }

    private func downloadStatus(_ record: DownloadRecord) -> String {
        switch record.state {
        case .done: return "готово · \(formatBytes(record.bytes))"
        case .downloading: return "качается · \(Int(record.progress * 100))%"
        case .paused: return "на паузе"
        case .queued: return "в очереди"
        case .failed: return "ошибка"
        }
    }

    // MARK: Notifications via bot

    private var notificationsSection: some View {
        Section {
            Toggle("Уведомления о новых сериях", isOn: $store.notificationsEnabled)
                .tint(Theme.accent)
                .foregroundStyle(Theme.text)
            TextField("Сервер бота, https://…/notify", text: $store.botEndpoint)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .foregroundStyle(Theme.text)
            TextField("Имя бота в Telegram, без @", text: $store.botUsername)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .foregroundStyle(Theme.text)
            if let botURL = NotificationService.botURL(username: store.botUsername) {
                Link(destination: botURL) {
                    Label("Открыть бота в Telegram", systemImage: "paperplane.fill")
                        .foregroundStyle(Theme.accent)
                }
            }
            Button("Проверить связь с ботом") {
                Task { await pingBot() }
            }
            .foregroundStyle(Theme.accent)
            HStack {
                Text("Локальные уведомления iOS")
                    .foregroundStyle(Theme.text)
                Spacer()
                Text(localStatusText).foregroundStyle(Theme.muted)
            }
            if localAuthStatus != .authorized {
                Button("Разрешить локальные уведомления") {
                    Task {
                        _ = await NotificationService.requestLocalPermission()
                        localAuthStatus = await NotificationService.localStatus()
                    }
                }
                .foregroundStyle(Theme.accent)
            }
        } header: {
            Text("Уведомления через бота")
        } footer: {
            Text("Push в само приложение невозможен без подписи и APNs. Рабочий путь: подписка уходит на сервер бота, бот пишет в Telegram. Токен бота в приложении не хранится. Подписка на сериал — колокольчик на его странице, код профиля задаётся в аккаунте.")
        }
        .listRowBackground(Theme.surface)
    }

    private var localStatusText: String {
        switch localAuthStatus {
        case .authorized, .provisional, .ephemeral: return "разрешены"
        case .denied: return "запрещены в iOS"
        default: return "не запрошены"
        }
    }

    private func pingBot() async {
        guard let account = store.currentAccount else { return }
        notice = await NotificationService.sendToBot(
            endpoint: store.botEndpoint,
            event: .init(event: "ping", inviteCode: account.inviteCode,
                         accountName: account.name, seriesID: nil,
                         seriesTitle: nil, episodeID: nil))
    }

    // MARK: Server catalog

    private var serverSection: some View {
        Section {
            TextField("Адрес каталога, https://…/catalog.json",
                      text: $store.catalogURL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .foregroundStyle(Theme.text)
            Button {
                Task { await catalog.load(catalogURL: store.catalogURL) }
            } label: {
                HStack {
                    Text(catalog.isLoading ? "Загружаю…" : "Перезагрузить каталог")
                    Spacer()
                    Text(catalog.series.isEmpty ? "каталог пуст" : "сериалов: \(catalog.series.count)")
                        .foregroundStyle(Theme.muted)
                }
                .foregroundStyle(Theme.accent)
            }
            if let error = catalog.errorText {
                Text(error).font(.footnote).foregroundStyle(Theme.accentBright)
            }
        } header: {
            Text("Сервер")
        } footer: {
            Text("Пустой адрес — каталог пуст, демо-сериалов нет. Видео хранится на серверах Telegram, сервер отдаёт только каталог и ссылки на поток.")
        }
        .listRowBackground(Theme.surface)
    }

    // MARK: Backup

    private var backupSection: some View {
        Section {
            if let url = backupFileURL() {
                ShareLink(item: url) {
                    Label("Экспорт бэкапа JSON", systemImage: "square.and.arrow.up")
                        .foregroundStyle(Theme.accent)
                }
            }
            Button {
                showImporter = true
            } label: {
                Label("Импорт бэкапа JSON", systemImage: "square.and.arrow.down")
                    .foregroundStyle(Theme.accent)
            }
        } header: {
            Text("Бэкап")
        } footer: {
            Text("Аккаунты, прогресс, избранное и подписки одним файлом. Скачанные серии в бэкап не входят.")
        }
        .listRowBackground(Theme.surface)
    }

    private func backupFileURL() -> URL? {
        guard let data = store.exportBackup() else { return nil }
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("gosakino-backup.json")
        try? data.write(to: url, options: .atomic)
        return url
    }

    // MARK: Honest LiveContainer limits

    private var liveContainerSection: some View {
        Section {
            limitRow("Push-уведомления",
                     "нет APNs без подписи — только бот в Telegram и локальные уведомления")
            limitRow("PiP и фон",
                     "только если даст система: LiveContainer может убить фон, PiP может не стартовать")
            limitRow("Загрузки в фоне",
                     "iOS/LiveContainer могут остановить скачивание при сворачивании")
            limitRow("Данные",
                     "живут в контейнере LiveContainer: удаление приложения или сброс контейнера сотрёт прогресс и загрузки — делай бэкап JSON")
            limitRow("Подпись",
                     "IPA неподписанная: ставится через LiveContainer/AltStore/SideStore, не из App Store")
        } header: {
            Text("Ограничения LiveContainer — честно")
        }
        .listRowBackground(Theme.surface)
    }

    private func limitRow(_ title: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(title).font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.text)
            Text(text).font(.footnote).foregroundStyle(Theme.muted)
        }
        .padding(.vertical, 2)
    }

    private var aboutSection: some View {
        Section {
            HStack {
                Text("GosaKino").foregroundStyle(Theme.text)
                Spacer()
                Text("1.0.0").foregroundStyle(Theme.muted)
            }
            HStack {
                Text("Скорость по умолчанию").foregroundStyle(Theme.text)
                Spacer()
                Text("\(store.defaultSpeed, specifier: "%.2g")×")
                    .foregroundStyle(Theme.muted)
            }
        } header: {
            Text("О приложении")
        }
        .listRowBackground(Theme.surface)
    }
}

struct AccountEditView: View {
    var account: Account
    @EnvironmentObject private var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var inviteCode: String

    init(account: Account) {
        self.account = account
        _name = State(initialValue: account.name)
        _inviteCode = State(initialValue: account.inviteCode)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Профиль") {
                    TextField("Имя", text: $name)
                    TextField("Код приглашения для бота", text: $inviteCode)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                Section {
                    Text("Код связывает профиль с твоим Telegram на сервере бота, чтобы уведомления о новых сериях приходили именно тебе. Паролей в приложении нет.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Аккаунт")
            .scrollContentBackground(.hidden)
            .background(AmbientBackground())
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Готово") {
                        store.renameAccount(account.id, name: name,
                                            inviteCode: inviteCode)
                        dismiss()
                    }
                }
                ToolbarItem(placement: .cancellationAction) {
                    Button("Отмена") { dismiss() }
                }
            }
        }
    }
}
