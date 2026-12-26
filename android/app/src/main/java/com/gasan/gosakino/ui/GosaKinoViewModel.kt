package com.gasan.gosakino.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gasan.gosakino.data.Account
import com.gasan.gosakino.data.AccountRole
import com.gasan.gosakino.data.AdminApi
import com.gasan.gosakino.data.CatalogRepository
import com.gasan.gosakino.data.DownloadedEpisode
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Invite
import com.gasan.gosakino.data.Progress
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.Store
import com.gasan.gosakino.work.DownloadWorker
import com.gasan.gosakino.work.Notifications
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val loading: Boolean = true,
    val catalog: List<Series> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val activeAccount: Account? = null,
    val progress: Map<String, Progress> = emptyMap(),
    /** «Я смотрю». */
    val watching: Set<String> = emptySet(),
    /** «В закладки». */
    val bookmarks: Set<String> = emptySet(),
    /** Своя оценка 1..10 по id тайтла. */
    val ratings: Map<String, Int> = emptyMap(),
    /** «Уведомлять о новых сериях». */
    val notifySet: Set<String> = emptySet(),
    val wifiOnly: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val playerSpeed: Float = 1f,
    val adminServerUrl: String = "",
    val downloads: List<DownloadedEpisode> = emptyList(),
    val downloadingIds: Set<String> = emptySet(),
    val message: String? = null,
) {
    /** Админ-меню видно только владельцу аккаунта. */
    val isAdmin: Boolean get() = activeAccount?.isAdmin == true

    val continueWatching: List<Pair<Series, Progress>>
        get() = progress.values
            .filter { !it.watched && it.positionMs > 5_000 }
            .sortedByDescending { it.updatedAtMs }
            .mapNotNull { p -> catalog.firstOrNull { it.id == p.seriesId }?.let { it to p } }

    /** Герой главной: самые рейтинговые новинки/онгоинги. */
    val heroSeries: List<Series>
        get() = catalog
            .sortedWith(compareByDescending<Series> { it.isNew }.thenByDescending { it.rating })
            .take(5)

    val newSeries: List<Series> get() = catalog.filter { it.isNew }

    /** Лента «Новые серии»: последние вышедшие эпизоды всех тайтлов. */
    val newEpisodes: List<Pair<Series, Episode>>
        get() = catalog
            .flatMap { s -> s.allEpisodes.map { e -> s to e } }
            .filter { it.second.addedAtEpochDay > 0 }
            .sortedByDescending { it.second.addedAtEpochDay }
            .take(14)

    val popularSeries: List<Series>
        get() = catalog.sortedWith(
            compareByDescending<Series> { it.popularity }.thenByDescending { it.rating }
        )

    val ongoingSeries: List<Series> get() = catalog.filter { it.isOngoing }

    val watchingSeries: List<Series> get() = catalog.filter { it.id in watching }
    val bookmarkedSeries: List<Series> get() = catalog.filter { it.id in bookmarks }
    val offlineUsedBytes: Long get() = downloads.sumOf { it.sizeBytes }

    // --- Статистика профиля и уровень ---
    val watchedEpisodes: Int get() = progress.values.count { it.watched }

    val watchedMinutes: Long
        get() = progress.values.sumOf { it.positionMs } / 60_000

    /** Уровень: каждые 10 просмотренных серий — новый. */
    val level: Int get() = 1 + watchedEpisodes / 10

    /** Прогресс внутри уровня 0..1 (для розовой полосы). */
    val levelFraction: Float get() = (watchedEpisodes % 10) / 10f

    /** Сколько серий осталось до следующего уровня. */
    val episodesToNextLevel: Int get() = 10 - (watchedEpisodes % 10)

    /** Онгоинги на конкретный день недели (1 = Пн … 7 = Вс). */
    fun scheduleFor(weekday: Int): List<Series> =
        ongoingSeries.filter { it.releaseWeekday == weekday }
            .sortedBy { it.releaseTime ?: "99:99" }

    /** Доля просмотренного по тайтлу 0..1 (для «Я смотрю»). */
    fun watchedFraction(series: Series): Float {
        if (series.episodeCount == 0) return 0f
        val done = series.allEpisodes.count { progress[it.id]?.watched == true }
        return done.toFloat() / series.episodeCount
    }

    /** Следующая непросмотренная серия тайтла. */
    fun nextEpisode(series: Series): Episode? =
        series.allEpisodes.firstOrNull { progress[it.id]?.watched != true }
            ?: series.allEpisodes.lastOrNull()
}

/** Библиотека одного аккаунта одним объектом — чтобы combine не разваливался. */
private data class Library(
    val progress: Map<String, Progress> = emptyMap(),
    val watching: Set<String> = emptySet(),
    val bookmarks: Set<String> = emptySet(),
    val ratings: Map<String, Int> = emptyMap(),
    val notifySet: Set<String> = emptySet(),
)

private data class Settings(
    val wifiOnly: Boolean,
    val notificationsEnabled: Boolean,
    val playerSpeed: Float,
    val adminServerUrl: String,
)

private data class Base(
    val catalog: List<Series>,
    val loading: Boolean,
    val downloads: List<DownloadedEpisode>,
    val downloadingIds: Set<String>,
    val message: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class GosaKinoViewModel(app: Application) : AndroidViewModel(app) {

    private val store = Store(app)
    private val repository = CatalogRepository()

    private val catalog = MutableStateFlow<List<Series>>(emptyList())
    private val loading = MutableStateFlow(true)
    private val downloads = MutableStateFlow<List<DownloadedEpisode>>(emptyList())
    private val downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    private val message = MutableStateFlow<String?>(null)

    private val accountState = combine(store.accounts, store.activeAccountId) { accounts, activeId ->
        accounts to accounts.firstOrNull { it.id == activeId }
    }

    private val perAccount = accountState.flatMapLatest { (_, active) ->
        if (active == null) {
            flowOf(Library())
        } else {
            combine(
                store.progress(active.id),
                store.watching(active.id),
                store.bookmarks(active.id),
                store.ratings(active.id),
                store.notifySet(active.id),
            ) { progress, watching, bookmarks, ratings, notify ->
                Library(progress, watching, bookmarks, ratings, notify)
            }
        }
    }

    val state: StateFlow<UiState> = combine(
        combine(catalog, loading, downloads, downloadingIds, message) { c, l, d, dl, m ->
            Base(c, l, d, dl, m)
        },
        accountState,
        perAccount,
        combine(
            store.wifiOnly, store.notificationsEnabled, store.playerSpeed,
            store.adminServerUrl,
        ) { w, n, speed, adminUrl -> Settings(w, n, speed, adminUrl) },
    ) { base, (accounts, active), library, settings ->
        UiState(
            catalog = base.catalog,
            loading = base.loading,
            downloads = base.downloads,
            downloadingIds = base.downloadingIds,
            message = base.message,
            accounts = accounts,
            activeAccount = active,
            progress = library.progress,
            watching = library.watching,
            bookmarks = library.bookmarks,
            ratings = library.ratings,
            notifySet = library.notifySet,
            wifiOnly = settings.wifiOnly,
            notificationsEnabled = settings.notificationsEnabled,
            playerSpeed = settings.playerSpeed,
            adminServerUrl = settings.adminServerUrl,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    init {
        viewModelScope.launch {
            catalog.value = repository.load()
            loading.value = false
            refreshDownloads()
        }
    }

    // --- Аккаунты и приглашения ---

    /** Возвращает текст ошибки или null, если вход выполнен. */
    fun loginWithInvite(name: String, rawCode: String): String? {
        val code = Invite.normalize(rawCode)
        if (name.isBlank()) return "Введи имя"
        if (!Invite.isValid(code)) {
            return "Код должен быть вида GOSAKINO-XXXXXX (демо: GOSAKINO-DEMO)"
        }
        val existing = state.value.accounts
        // Тот же код + то же имя = тот же аккаунт, прогресс не теряется.
        val found = existing.firstOrNull {
            it.inviteCode == code && it.name.equals(name.trim(), ignoreCase = true)
        }
        viewModelScope.launch {
            if (found != null) {
                store.setActiveAccount(found.id)
            } else {
                // Первый аккаунт устройства — владелец (админ), дальше зрители.
                val role = if (existing.isEmpty()) AccountRole.OWNER else AccountRole.VIEWER
                val account = Account(UUID.randomUUID().toString(), name.trim(), code, role)
                store.saveAccounts(existing + account, account.id)
            }
        }
        return null
    }

    fun switchAccount(account: Account) {
        viewModelScope.launch { store.setActiveAccount(account.id) }
    }

    fun logout() {
        viewModelScope.launch { store.setActiveAccount(null) }
    }

    // --- Прогресс и библиотека (на аккаунт) ---

    fun saveProgress(seriesId: String, episodeId: String, positionMs: Long, durationMs: Long) {
        val active = state.value.activeAccount ?: return
        if (durationMs <= 0 || positionMs < 0) return
        val updated = state.value.progress + (episodeId to Progress(
            seriesId = seriesId,
            episodeId = episodeId,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAtMs = System.currentTimeMillis(),
        ))
        viewModelScope.launch { store.saveProgress(active.id, updated) }
        // Начал смотреть — сам попал в «Я смотрю» (как в AniMovie-подобных).
        if (seriesId !in state.value.watching) toggleWatching(seriesId)
    }

    private fun toggleInSet(
        seriesId: String,
        current: Set<String>,
        save: suspend (String, Set<String>) -> Unit,
    ) {
        val active = state.value.activeAccount ?: return
        val updated = if (seriesId in current) current - seriesId else current + seriesId
        viewModelScope.launch { save(active.id, updated) }
    }

    fun toggleWatching(seriesId: String) =
        toggleInSet(seriesId, state.value.watching, store::saveWatching)

    fun toggleBookmark(seriesId: String) =
        toggleInSet(seriesId, state.value.bookmarks, store::saveBookmarks)

    fun toggleNotify(seriesId: String) =
        toggleInSet(seriesId, state.value.notifySet, store::saveNotifySet)

    /** Оценка 1..10; повторный тап по той же цифре снимает оценку. */
    fun rate(seriesId: String, value: Int) {
        val active = state.value.activeAccount ?: return
        val current = state.value.ratings
        val updated = if (current[seriesId] == value) current - seriesId
        else current + (seriesId to value.coerceIn(1, 10))
        viewModelScope.launch { store.saveRatings(active.id, updated) }
    }

    // --- Настройки ---

    fun setWifiOnly(value: Boolean) = viewModelScope.launch { store.setWifiOnly(value) }
    fun setNotificationsEnabled(value: Boolean) =
        viewModelScope.launch { store.setNotificationsEnabled(value) }

    fun setPlayerSpeed(value: Float) = viewModelScope.launch { store.setPlayerSpeed(value) }

    fun testNewEpisodeNotification() {
        val series = state.value.watchingSeries.firstOrNull()
            ?: state.value.bookmarkedSeries.firstOrNull()
            ?: state.value.catalog.firstOrNull()
        if (series != null && state.value.notificationsEnabled) {
            Notifications.notifyNewEpisode(
                getApplication(), series.title,
                series.allEpisodes.lastOrNull()?.label ?: "S1 E1"
            )
            message.value = "Уведомление отправлено"
        }
    }

    // --- Офлайн ---

    fun download(series: Series, episode: Episode) {
        val context = getApplication<Application>()
        if (episode.downloadUrl.endsWith(".m3u8")) {
            message.value = "Для этой серии нет файла для офлайна (только поток)"
            return
        }
        downloadingIds.update { it + episode.id }
        DownloadWorker.enqueue(
            context = context,
            episodeId = episode.id,
            url = episode.downloadUrl,
            title = "${series.title} · ${episode.label}",
            wifiOnly = state.value.wifiOnly,
        )
        message.value = if (state.value.wifiOnly) {
            "Скачивание поставлено в очередь — начнётся по Wi-Fi"
        } else {
            "Скачивание началось"
        }
    }

    fun cancelDownload(episodeId: String) {
        DownloadWorker.cancel(getApplication(), episodeId)
        downloadingIds.update { it - episodeId }
    }

    fun deleteDownload(episodeId: String) {
        DownloadWorker.fileFor(getApplication(), episodeId).delete()
        refreshDownloads()
    }

    fun refreshDownloads() {
        val context = getApplication<Application>()
        val byEpisode = state.value.catalog.flatMap { s ->
            s.allEpisodes.map { e -> e.id to (s.title to e.label) }
        }.toMap()
        val files = DownloadWorker.downloadsDir(context).listFiles()
            ?.filter { it.extension == "mp4" && it.length() > 0 }
            ?: emptyList()
        downloads.value = files.map { file ->
            val episodeId = file.nameWithoutExtension
            val (title, label) = byEpisode[episodeId] ?: ("Серия" to episodeId)
            DownloadedEpisode(episodeId, title, label, file.absolutePath, file.length())
        }.sortedBy { it.seriesTitle }
        // Скачанные больше не показываем как «качается».
        downloadingIds.update { it - downloads.value.map { d -> d.episodeId }.toSet() }
    }

    fun localFilePath(episodeId: String): String? {
        val file = DownloadWorker.fileFor(getApplication(), episodeId)
        return if (file.exists() && file.length() > 0) file.absolutePath else null
    }

    fun consumeMessage() {
        message.value = null
    }

    // --- Админ-меню (только владелец; сервер проверяет роль ещё раз) ---

    fun setAdminServerUrl(value: String) =
        viewModelScope.launch { store.setAdminServerUrl(value) }

    /**
     * Сохранить макет сериала на сервер GosaKino.
     * [existingShowId] != null — обновить существующий, иначе создать.
     * Токен владельца вводится в админ-экране и на устройстве не хранится.
     */
    fun saveShowLayout(
        serverUrl: String,
        ownerToken: String,
        existingShowId: Long?,
        layoutJson: String,
        onResult: (String) -> Unit,
    ) {
        if (!state.value.isAdmin) {
            onResult("Отказ: админ-меню только для владельца")
            return
        }
        viewModelScope.launch {
            val result = AdminApi.saveShowLayout(serverUrl, ownerToken, existingShowId, layoutJson)
            onResult(result)
            if (result.startsWith("Готово")) {
                catalog.value = repository.load()
            }
        }
    }

    companion object {
        /** Сегодняшний день недели: 1 = Пн … 7 = Вс. */
        fun todayWeekday(): Int = LocalDate.now().dayOfWeek.value
        fun todayEpochDay(): Long = LocalDate.now().toEpochDay()
    }
}
