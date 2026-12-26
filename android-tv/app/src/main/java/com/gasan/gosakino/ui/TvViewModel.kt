package com.gasan.gosakino.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gasan.gosakino.data.Account
import com.gasan.gosakino.data.AccountRole
import com.gasan.gosakino.data.CatalogRepository
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Progress
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.Store
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TvUiState(
    val loading: Boolean = true,
    val catalog: List<Series> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val activeAccount: Account? = null,
    val progress: Map<String, Progress> = emptyMap(),
    val watching: Set<String> = emptySet(),
    val bookmarks: Set<String> = emptySet(),
    val ratings: Map<String, Int> = emptyMap(),
    val notifySet: Set<String> = emptySet(),
    val playerSpeed: Float = 1f,
) {
    val heroSeries: List<Series> get() = TvLogic.hero(catalog)

    /** Продолжить: начали, не досмотрели, свежие сверху. */
    val continueWatching: List<Pair<Series, Progress>>
        get() = progress.values
            .filter { !it.watched && it.positionMs > 5_000 }
            .sortedByDescending { it.updatedAtMs }
            .mapNotNull { p -> catalog.firstOrNull { it.id == p.seriesId }?.let { it to p } }
            .distinctBy { it.first.id }

    val newSeries: List<Series> get() = catalog.filter { it.isNew }
    val popularSeries: List<Series>
        get() = catalog.sortedWith(
            compareByDescending<Series> { it.popularity }.thenByDescending { it.rating }
        )
    val ongoingSeries: List<Series> get() = catalog.filter { it.isOngoing }
    val films: List<Series> get() = catalog.filter { it.isFilm }
    val watchingSeries: List<Series> get() = catalog.filter { it.id in watching }
    val bookmarkedSeries: List<Series> get() = catalog.filter { it.id in bookmarks }

    val watchedEpisodes: Int get() = progress.values.count { it.watched }
    val watchedHours: Long get() = progress.values.sumOf { it.positionMs } / 3_600_000

    fun nextEpisode(series: Series): Episode? =
        series.allEpisodes.firstOrNull { progress[it.id]?.watched != true }
            ?: series.allEpisodes.lastOrNull()

    /** С какой позиции продолжать серию (0 — сначала или уже досмотрена). */
    fun resumeMs(episode: Episode): Long {
        val p = progress[episode.id] ?: return 0L
        return if (p.watched || p.positionMs <= 5_000) 0L else p.positionMs
    }

    fun watchedFraction(series: Series): Float {
        if (series.episodeCount == 0) return 0f
        return series.allEpisodes.count { progress[it.id]?.watched == true }
            .toFloat() / series.episodeCount
    }
}

private data class Library(
    val progress: Map<String, Progress> = emptyMap(),
    val watching: Set<String> = emptySet(),
    val bookmarks: Set<String> = emptySet(),
    val ratings: Map<String, Int> = emptyMap(),
    val notifySet: Set<String> = emptySet(),
)

/**
 * Состояние GosaKino TV. Тот же Store и тот же JSON каталога, что на телефоне,
 * но без офлайна/уведомлений/админки: телевизор смотрит по сети с пульта.
 * Профиль на ТВ создаётся одной кнопкой — печатать код приглашения пультом
 * по буквам никто не будет; реальная проверка кода остаётся серверной задачей.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TvViewModel(app: Application) : AndroidViewModel(app) {

    private val store = Store(app)
    private val repository = CatalogRepository()

    private val catalog = MutableStateFlow<List<Series>>(emptyList())
    private val loading = MutableStateFlow(true)

    private val accountState = combine(store.accounts, store.activeAccountId) { accounts, activeId ->
        accounts to accounts.firstOrNull { it.id == activeId }
    }

    private val perAccount = accountState.flatMapLatest { (_, active) ->
        if (active == null) flowOf(Library())
        else combine(
            store.progress(active.id),
            store.watching(active.id),
            store.bookmarks(active.id),
            store.ratings(active.id),
            store.notifySet(active.id),
        ) { progress, watching, bookmarks, ratings, notify ->
            Library(progress, watching, bookmarks, ratings, notify)
        }
    }

    val state: StateFlow<TvUiState> = combine(
        catalog, loading, accountState, perAccount, store.playerSpeed,
    ) { cat, load, (accounts, active), library, speed ->
        TvUiState(
            loading = load,
            catalog = cat,
            accounts = accounts,
            activeAccount = active,
            progress = library.progress,
            watching = library.watching,
            bookmarks = library.bookmarks,
            ratings = library.ratings,
            notifySet = library.notifySet,
            playerSpeed = speed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvUiState())

    init {
        viewModelScope.launch {
            catalog.value = repository.load()
            loading.value = false
        }
    }

    fun reloadCatalog() {
        viewModelScope.launch {
            loading.value = true
            catalog.value = repository.load()
            loading.value = false
        }
    }

    /** Профиль одной кнопкой OK: первый — владелец, остальные — зрители. */
    fun createProfile(name: String) {
        val existing = state.value.accounts
        val account = Account(
            id = UUID.randomUUID().toString(),
            name = name,
            inviteCode = "GOSAKINO-DEMO",
            role = if (existing.isEmpty()) AccountRole.OWNER else AccountRole.VIEWER,
        )
        viewModelScope.launch { store.saveAccounts(existing + account, account.id) }
    }

    fun switchAccount(account: Account) {
        viewModelScope.launch { store.setActiveAccount(account.id) }
    }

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

    fun rate(seriesId: String, value: Int) {
        val active = state.value.activeAccount ?: return
        val current = state.value.ratings
        val updated = if (current[seriesId] == value) current - seriesId
        else current + (seriesId to value.coerceIn(1, 10))
        viewModelScope.launch { store.saveRatings(active.id, updated) }
    }

    fun clearProgress() {
        val active = state.value.activeAccount ?: return
        viewModelScope.launch { store.saveProgress(active.id, emptyMap()) }
    }

    fun setPlayerSpeed(value: Float) = viewModelScope.launch { store.setPlayerSpeed(value) }
}
