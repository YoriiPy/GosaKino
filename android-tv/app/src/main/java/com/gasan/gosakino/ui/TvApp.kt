package com.gasan.gosakino.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.material3.CircularProgressIndicator
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.gasan.gosakino.BuildConfig
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.TitleKind
import com.gasan.gosakino.player.TvPlayerScreen

enum class TvTab(val label: String, val icon: ImageVector) {
    HOME("Главная", Icons.Filled.Home),
    CATALOG("Каталог", Icons.Filled.List),
    SEARCH("Поиск", Icons.Filled.Search),
    MY("Моё", Icons.Filled.Favorite),
    PROFILE("Профиль", Icons.Filled.Person),
}

private sealed interface Route {
    data class Main(val tab: TvTab) : Route
    data class Detail(val seriesId: String) : Route
    data class Player(val seriesId: String, val episodeId: String) : Route
}

/**
 * Корень GosaKino TV: левая навигация пультом, герой главной,
 * каталог, поиск буквенной сеткой, «Моё», профиль, тайтл и плеер.
 * Никакого тача: фокус, стрелки, OK и Назад — весь интерфейс.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvApp(vm: TvViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var route by remember { mutableStateOf<Route>(Route.Main(TvTab.HOME)) }

    Box(Modifier.fillMaxSize().background(Pink.Bg)) {
        AmbientBackground()
        when {
            state.loading && state.catalog.isEmpty() -> Splash()
            !state.loggedIn -> AuthGate(state, vm)
            else -> when (val r = route) {
                is Route.Player -> {
                    val series = state.catalog.firstOrNull { it.id == r.seriesId }
                    val episode = series?.episode(r.episodeId)
                    if (series != null && episode != null) {
                        TvPlayerScreen(
                            series = series,
                            episode = episode,
                            startPositionMs = state.resumeMs(episode),
                            initialSpeed = state.playerSpeed,
                            onSpeedChange = vm::setPlayerSpeed,
                            onProgress = { pos, dur -> vm.saveProgress(series.id, episode.id, pos, dur) },
                            onNextEpisode = { next -> route = Route.Player(series.id, next.id) },
                            onBack = { route = Route.Detail(series.id) },
                        )
                    } else {
                        LaunchedEffect(Unit) { route = Route.Main(TvTab.HOME) }
                    }
                }
                is Route.Detail -> {
                    val series = state.catalog.firstOrNull { it.id == r.seriesId }
                    if (series == null) {
                        LaunchedEffect(Unit) { route = Route.Main(TvTab.HOME) }
                    } else {
                        BackHandler { route = Route.Main(TvTab.HOME) }
                        DetailScreen(
                            state = state,
                            series = series,
                            vm = vm,
                            onPlay = { ep -> route = Route.Player(series.id, ep.id) },
                            onBack = { route = Route.Main(TvTab.HOME) },
                        )
                    }
                }
                is Route.Main -> {
                    BackHandler(enabled = r.tab != TvTab.HOME) { route = Route.Main(TvTab.HOME) }
                    Row(Modifier.fillMaxSize()) {
                        NavRail(
                            tab = r.tab,
                            accountName = state.activeAccount?.name ?: "",
                            onTab = { route = Route.Main(it) },
                        )
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                          AnimatedContent(
                            targetState = r.tab,
                            transitionSpec = {
                                (fadeIn(tween(320)) +
                                    slideInHorizontally(tween(320)) { it / 14 } +
                                    scaleIn(tween(320), initialScale = 0.985f))
                                    .togetherWith(
                                        fadeOut(tween(220)) +
                                            slideOutHorizontally(tween(220)) { -it / 18 } +
                                            scaleOut(tween(220), targetScale = 0.99f)
                                    )
                            },
                            label = "tvTab",
                          ) { tab ->
                            when (tab) {
                                TvTab.HOME -> HomeScreen(
                                    state = state,
                                    vm = vm,
                                    onOpen = { route = Route.Detail(it.id) },
                                    onPlay = { s, ep -> route = Route.Player(s.id, ep.id) },
                                )
                                TvTab.CATALOG -> CatalogScreen(state, vm) { route = Route.Detail(it.id) }
                                TvTab.SEARCH -> SearchScreen(state) { route = Route.Detail(it.id) }
                                TvTab.MY -> MyScreen(
                                    state = state,
                                    onOpen = { route = Route.Detail(it.id) },
                                    onPlay = { s, ep -> route = Route.Player(s.id, ep.id) },
                                )
                                TvTab.PROFILE -> ProfileScreen(state, vm)
                            }
                          }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(96.dp).clip(CircleShape).background(Pink.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow, contentDescription = null,
                    tint = Pink.OnAccent, modifier = Modifier.size(56.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text("GosaKino", style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.height(20.dp))
            CircularProgressIndicator(color = Pink.Accent)
            Spacer(Modifier.height(16.dp))
            Text("Загружаем каталог…", color = Pink.Muted, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** Первый запуск: профиль одной кнопкой, без печати кода пультом. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProfileGate(state: TvUiState, vm: TvViewModel) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 96.dp, vertical = 64.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("GosaKino", color = Pink.Accent, style = MaterialTheme.typography.displayMedium)
        Spacer(Modifier.height(12.dp))
        Text("Кто смотрит?", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(10.dp))
        Text(
            "Прогресс, закладки и оценки у каждого профиля свои.",
            color = Pink.Muted, style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(40.dp))
        if (state.accounts.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                state.accounts.forEachIndexed { index, account ->
                    TvButton(
                        label = account.name,
                        icon = Icons.Filled.Person,
                        primary = index == 0,
                        autofocus = index == 0,
                        onClick = { vm.switchAccount(account) },
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
            Text("Или создать новый профиль:", color = Pink.Muted)
            Spacer(Modifier.height(16.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("Гасан", "Гость", "Семья", "Дети").forEachIndexed { index, name ->
                TvButton(
                    label = "+ $name",
                    primary = state.accounts.isEmpty() && index == 0,
                    autofocus = state.accounts.isEmpty() && index == 0,
                    onClick = { vm.createProfile(name) },
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NavRail(tab: TvTab, accountName: String, onTab: (TvTab) -> Unit) {
    GlassSurface(
        modifier = Modifier
            .padding(start = 18.dp, top = 18.dp, bottom = 18.dp)
            .width(248.dp)
            .fillMaxHeight(),
        shape = RoundedCornerShape(34.dp),
    ) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 32.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Pink.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow, contentDescription = null,
                    tint = Pink.OnAccent, modifier = Modifier.size(28.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text("GosaKino", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
        }
        Spacer(Modifier.height(44.dp))
        TvTab.entries.forEach { item ->
            val selected = item == tab
            TvFocusable(
                onClick = { onTab(item) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                containerColor = if (selected) Pink.Accent.copy(alpha = 0.18f) else Color.Transparent,
                focusedContainerColor = if (selected) Pink.Accent.copy(alpha = 0.28f)
                else Color.White.copy(alpha = 0.10f),
                focusedScale = 1.04f,
                autofocus = item == TvTab.HOME && tab == TvTab.HOME,
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        item.icon, contentDescription = null,
                        tint = if (selected) Pink.Accent else Pink.Muted,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        item.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) Pink.Text else Pink.Muted,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.weight(1f))
        if (accountName.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(Pink.Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        accountName.take(1).uppercase(),
                        color = Pink.Accent, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(accountName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            Spacer(Modifier.height(14.dp))
        }
        Text(
            "Стрелки — фокус\nOK — выбрать\nНазад — вернуться",
            color = Pink.Muted.copy(alpha = 0.75f),
            style = MaterialTheme.typography.bodySmall,
            lineHeight = 20.sp,
        )
    }
    }
}

// --- Главная: герой + ряды ---

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun HomeScreen(
    state: TvUiState,
    vm: TvViewModel,
    onOpen: (Series) -> Unit,
    onPlay: (Series, com.gasan.gosakino.data.Episode) -> Unit,
) {
    var heroId by remember { mutableStateOf<String?>(null) }
    val hero = state.catalog.firstOrNull { it.id == heroId }
        ?: state.heroSeries.firstOrNull()
        ?: state.catalog.firstOrNull()
    if (hero == null) {
        EmptyCatalog(vm)
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 56.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "hero") {
            Hero(
                state = state,
                series = hero,
                vm = vm,
                onPlay = { state.nextEpisode(hero)?.let { onPlay(hero, it) } },
                onOpen = { onOpen(hero) },
            )
        }
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue-title") {
                TvSectionTitle("Продолжить", Modifier.padding(start = 48.dp, top = 28.dp, bottom = 16.dp))
            }
            item(key = "continue") {
                LazyRow(
                    Modifier,
                    contentPadding = PaddingValues(horizontal = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    items(state.continueWatching, key = { it.first.id }) { (series, progress) ->
                        val episode = series.episode(progress.episodeId)
                        WideCard(
                            series = series,
                            progressFraction = progress.fraction,
                            subtitle = (episode?.label ?: "") +
                                " · осталось ${((1f - progress.fraction) * 100).toInt()}%",
                            onClick = {
                                if (episode != null) onPlay(series, episode) else onOpen(series)
                            },
                            onFocused = { heroId = series.id },
                        )
                    }
                }
            }
        }
        val rows = listOf(
            "Новое" to state.newSeries,
            "Популярное" to state.popularSeries,
            "Онгоинги" to state.ongoingSeries,
            "Фильмы" to state.films,
            "Весь каталог" to state.catalog,
        ).filter { it.second.isNotEmpty() }
        rows.forEach { (title, list) ->
            item(key = "title-$title") {
                TvSectionTitle(title, Modifier.padding(start = 48.dp, top = 32.dp, bottom = 16.dp))
            }
            item(key = "row-$title") {
                LazyRow(
                    Modifier,
                    contentPadding = PaddingValues(horizontal = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    items(list, key = { it.id }) { series ->
                        WideCard(
                            series = series,
                            progressFraction = state.watchedFraction(series)
                                .takeIf { it > 0f },
                            onClick = { onOpen(series) },
                            onFocused = { heroId = series.id },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Hero(
    state: TvUiState,
    series: Series,
    vm: TvViewModel,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().height(500.dp)) {
        AnimatedContent(
            targetState = series,
            transitionSpec = {
                (fadeIn(tween(450)) + scaleIn(tween(450), initialScale = 1.04f))
                    .togetherWith(fadeOut(tween(350)) + scaleOut(tween(350), targetScale = 0.99f))
            },
            label = "hero",
        ) { current ->
            PosterArt(current, Modifier.fillMaxSize(), wide = true, cornerDp = 0)
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.92f),
                    0.55f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Transparent,
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1f to Pink.Bg,
                )
            )
        )
        GlassSurface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 48.dp, end = 48.dp, bottom = 36.dp)
                .fillMaxWidth(0.74f),
            shape = RoundedCornerShape(36.dp),
            glow = true,
        ) {
        Column(Modifier.padding(horizontal = 36.dp, vertical = 30.dp)) {
            if (series.isOngoing) {
                Text(
                    "ОНГОИНГ" + (series.releaseWeekday?.let {
                        " · ${com.gasan.gosakino.data.WEEKDAY_FULL[(it - 1).coerceIn(0, 6)]}" +
                            (series.releaseTime?.let { t -> " $t" } ?: "")
                    } ?: ""),
                    color = Pink.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 2.sp,
                )
                Spacer(Modifier.height(10.dp))
            }
            Text(
                series.title,
                style = MaterialTheme.typography.displayLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RatingBadge(series.rating)
                Spacer(Modifier.width(14.dp))
                Text(seriesMeta(series), color = Pink.Muted, style = MaterialTheme.typography.bodyLarge)
                state.ratings[series.id]?.let { mine ->
                    Spacer(Modifier.width(14.dp))
                    Text("Моя оценка: $mine", color = Pink.AccentSoft, fontWeight = FontWeight.Bold)
                }
            }
            if (series.description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    series.description,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(26.dp))
            val next = state.nextEpisode(series)
            val resume = next != null && state.resumeMs(next) > 0
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvButton(
                    label = when {
                        next == null -> "Смотреть"
                        resume -> "Продолжить · ${next.label}"
                        series.isFilm -> "Смотреть фильм"
                        else -> "Смотреть · ${next.label}"
                    },
                    icon = Icons.Filled.PlayArrow,
                    primary = true,
                    autofocus = true,
                    onClick = onPlay,
                )
                TvButton(label = "Подробнее", onClick = onOpen)
                TvButton(
                    label = if (series.id in state.bookmarks) "В закладках" else "В закладки",
                    icon = if (series.id in state.bookmarks) Icons.Filled.Check else Icons.Filled.Add,
                    onClick = { vm.toggleBookmark(series.id) },
                )
            }
        }
        }
    }
}

// --- Каталог ---

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun CatalogScreen(state: TvUiState, vm: TvViewModel, onOpen: (Series) -> Unit) {
    var kind by remember { mutableStateOf<TitleKind?>(null) }
    var genre by remember { mutableStateOf<String?>(null) }
    val filtered = TvLogic.byGenre(
        state.catalog.filter { kind == null || it.kind == kind },
        genre,
    )
    Column(Modifier.fillMaxSize().padding(top = 40.dp)) {
        Text(
            "Каталог",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(horizontal = 48.dp),
        )
        Spacer(Modifier.height(20.dp))
        LazyRow(
            Modifier,
            contentPadding = PaddingValues(horizontal = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                TvChip("Все", kind == null && genre == null, autofocus = true, onClick = {
                    kind = null; genre = null
                })
            }
            item {
                TvChip("Сериалы", kind == TitleKind.SERIES, onClick = {
                    kind = TitleKind.SERIES; genre = null
                })
            }
            item {
                TvChip("Фильмы", kind == TitleKind.FILM, onClick = {
                    kind = TitleKind.FILM; genre = null
                })
            }
            items(TvLogic.genres(state.catalog), key = { it }) { g ->
                TvChip(g, genre == g, onClick = { genre = if (genre == g) null else g })
            }
        }
        Spacer(Modifier.height(24.dp))
        if (state.catalog.isEmpty()) {
            EmptyCatalog(vm, Modifier.weight(1f).fillMaxWidth())
        } else if (filtered.isEmpty()) {
            EmptyText("Ничего не нашлось. Сбрось фильтр кнопкой «Все».")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                modifier = Modifier,
                contentPadding = PaddingValues(start = 48.dp, end = 48.dp, bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalArrangement = Arrangement.spacedBy(30.dp),
            ) {
                items(filtered, key = { it.id }) { series ->
                    PosterCard(series, onClick = { onOpen(series) }, widthDp = 248)
                }
            }
        }
    }
}

// --- Поиск буквенной сеткой ---

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SearchScreen(state: TvUiState, onOpen: (Series) -> Unit) {
    var query by remember { mutableStateOf("") }
    val results = TvLogic.search(state.catalog, query)
    val rows = listOf(
        "АБВГДЕЖЗ", "ИЙКЛМНОП", "РСТУФХЦЧ", "ШЩЪЫЬЭЮЯ", "01234567",
    )
    Row(Modifier.fillMaxSize().padding(start = 48.dp, top = 40.dp, end = 48.dp)) {
        Column(Modifier.width(560.dp)) {
            Text("Поиск", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(18.dp))
            GlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
            ) {
            Box(Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
                Text(
                    query.ifBlank { "Название или жанр…" },
                    style = MaterialTheme.typography.titleLarge,
                    color = if (query.isBlank()) Pink.Muted else Pink.AccentSoft,
                    maxLines = 1,
                )
            }
            }
            Spacer(Modifier.height(22.dp))
            rows.forEachIndexed { rowIndex, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { colIndex, ch ->
                        TvFocusable(
                            onClick = { query += ch.lowercaseChar() },
                            modifier = Modifier.size(60.dp),
                            shape = RoundedCornerShape(14.dp),
                            containerColor = Color.White.copy(alpha = 0.07f),
                            focusedContainerColor = Pink.Accent.copy(alpha = 0.25f),
                            focusedScale = 1.12f,
                            autofocus = rowIndex == 0 && colIndex == 0,
                        ) {
                            Text(
                                ch.toString(),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvChip("Пробел", false, onClick = { query += " " })
                TvChip("⌫ Стереть", false, onClick = { query = query.dropLast(1) })
                TvChip("Очистить", false, onClick = { query = "" })
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "Стрелками по буквам, OK — ввести. Результаты справа обновляются сразу.",
                color = Pink.Muted, style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (query.isBlank()) "Весь каталог" else "Нашлось: ${results.size}",
                style = MaterialTheme.typography.titleLarge,
                color = Pink.Muted,
            )
            Spacer(Modifier.height(20.dp))
            if (results.isEmpty()) {
                EmptyText(
                    if (state.catalog.isEmpty())
                        "Каталог пуст — добавь сериал через бота @VideoSoboyBot"
                    else "Ничего не нашлось по «$query»."
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(bottom = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    items(results, key = { it.id }) { series ->
                        PosterCard(series, onClick = { onOpen(series) }, widthDp = 205)
                    }
                }
            }
        }
    }
}

// --- Моё ---

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun MyScreen(
    state: TvUiState,
    onOpen: (Series) -> Unit,
    onPlay: (Series, com.gasan.gosakino.data.Episode) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 40.dp, bottom = 56.dp),
    ) {
        item {
            Text(
                "Моё",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.padding(horizontal = 48.dp),
            )
        }
        if (state.continueWatching.isEmpty() &&
            state.watchingSeries.isEmpty() && state.bookmarkedSeries.isEmpty()
        ) {
            item {
                EmptyText(
                    if (state.catalog.isEmpty())
                        "Каталог пуст — добавь сериал через бота @VideoSoboyBot"
                    else
                        "Пока пусто. Нажми «Смотреть» на главной — тайтл сам попадёт сюда, " +
                            "а прогресс будет ждать на том же месте."
                )
            }
        }
        if (state.continueWatching.isNotEmpty()) {
            item { TvSectionTitle("Продолжить", Modifier.padding(start = 48.dp, top = 32.dp, bottom = 16.dp)) }
            item {
                LazyRow(
                    Modifier,
                    contentPadding = PaddingValues(horizontal = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    items(state.continueWatching, key = { it.first.id }) { (series, progress) ->
                        val episode = series.episode(progress.episodeId)
                        WideCard(
                            series = series,
                            progressFraction = progress.fraction,
                            subtitle = (episode?.label ?: "") +
                                " · осталось ${((1f - progress.fraction) * 100).toInt()}%",
                            onClick = {
                                if (episode != null) onPlay(series, episode) else onOpen(series)
                            },
                        )
                    }
                }
            }
        }
        listOf(
            "Я смотрю" to state.watchingSeries,
            "Закладки" to state.bookmarkedSeries,
        ).forEach { (title, list) ->
            if (list.isNotEmpty()) {
                item(key = "my-$title") {
                    TvSectionTitle(title, Modifier.padding(start = 48.dp, top = 32.dp, bottom = 16.dp))
                }
                item(key = "my-row-$title") {
                    LazyRow(
                        Modifier,
                        contentPadding = PaddingValues(horizontal = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        items(list, key = { it.id }) { series ->
                            WideCard(
                                series = series,
                                progressFraction = state.watchedFraction(series).takeIf { it > 0f },
                                onClick = { onOpen(series) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// --- Профиль ---

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProfileScreen(state: TvUiState, vm: TvViewModel) {
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 56.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Профиль", style = MaterialTheme.typography.headlineLarge) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(84.dp).clip(CircleShape).background(Pink.Accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (state.activeAccount?.name ?: "?").take(1).uppercase(),
                        color = Pink.OnAccent, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold,
                    )
                }
                Spacer(Modifier.width(22.dp))
                Column {
                    Text(
                        state.activeAccount?.name ?: "Гость",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        (if (state.activeAccount?.isOwner == true) "Владелец" else "Зритель") +
                            (state.activeAccount?.email?.let { " · $it" } ?: ""),
                        color = Pink.AccentSoft, style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatCard("${state.watchedEpisodes}", "серий досмотрено")
                StatCard("${state.watchedHours}", "часов просмотра")
                StatCard("${state.watching.size}", "в «Я смотрю»")
                StatCard("${state.bookmarks.size}", "закладок")
                StatCard("${state.ratings.size}", "оценок")
            }
        }
        item { TvSectionTitle("Скорость плеера по умолчанию", Modifier.padding(top = 18.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                    TvChip(
                        label = "${speed}x",
                        selected = state.playerSpeed == speed,
                        onClick = { vm.setPlayerSpeed(speed) },
                    )
                }
            }
        }
        item { TvSectionTitle("Профили на этом телевизоре", Modifier.padding(top = 18.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                state.accounts.forEach { account ->
                    TvChip(
                        label = account.name +
                            if (account.id == state.activeAccount?.id) " ✓" else "",
                        selected = account.id == state.activeAccount?.id,
                        onClick = { vm.switchAccount(account) },
                    )
                }
                listOf("Гость", "Семья", "Дети")
                    .filter { name -> state.accounts.none { it.name == name } }
                    .forEach { name ->
                        TvChip("+ $name", false, onClick = { vm.createProfile(name) })
                    }
            }
        }
        item { TvSectionTitle("Каталог и данные", Modifier.padding(top = 18.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvButton(
                    label = "Обновить каталог",
                    icon = Icons.Filled.Refresh,
                    onClick = { vm.reloadCatalog() },
                )
                TvButton(label = "Выйти из аккаунта", onClick = { vm.logout() })
                TvButton(
                    label = if (confirmClear) "Точно сбросить прогресс?" else "Сбросить прогресс",
                    onClick = {
                        if (confirmClear) {
                            vm.clearProgress()
                            confirmClear = false
                        } else {
                            confirmClear = true
                        }
                    },
                )
            }
        }
        item {
            Text(
                "GosaKino TV 1.1.1 · каталог: " +
                    if (BuildConfig.CATALOG_URL.isBlank()) "сервер не задан, каталог пуст"
                    else BuildConfig.CATALOG_URL,
                color = Pink.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            Text(
                "Пульт: стрелки — фокус, OK — выбрать, Назад — вернуться. " +
                    "В плеере ←/→ — перемотка, удержание — крупнее, " +
                    "медиа-кнопки пульта работают тоже.",
                color = Pink.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StatCard(value: String, label: String) {
    GlassSurface(
        modifier = Modifier.width(210.dp),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(value, color = Pink.Accent, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
            Text(label, color = Pink.Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Пустой каталог: сервера нет, он упал или на нём ещё ничего нет.
 * Не падаем и не показываем пустой экран: объясняем, где добавить тайтл,
 * и даём кнопку обновления с фокусом для пульта.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EmptyCatalog(vm: TvViewModel, modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier, contentAlignment = Alignment.Center) {
        GlassSurface(shape = RoundedCornerShape(36.dp), glow = true) {
            Column(
                Modifier.padding(horizontal = 56.dp, vertical = 44.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Каталог пуст — добавь сериал через бота @VideoSoboyBot",
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Отправь боту видео, оно появится здесь после синхронизации сервера.",
                    color = Pink.Muted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(32.dp))
                TvButton(
                    label = "Обновить каталог",
                    icon = Icons.Filled.Refresh,
                    primary = true,
                    autofocus = true,
                    onClick = { vm.reloadCatalog() },
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EmptyText(text: String) {
    Text(
        text,
        color = Pink.Muted,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(horizontal = 48.dp, vertical = 24.dp),
    )
}
