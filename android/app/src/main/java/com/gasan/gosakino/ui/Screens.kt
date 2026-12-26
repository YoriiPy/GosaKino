package com.gasan.gosakino.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Limits
import com.gasan.gosakino.data.Progress
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.TitleKind
import com.gasan.gosakino.data.WEEKDAY_FULL
import com.gasan.gosakino.data.WEEKDAY_SHORT
import com.gasan.gosakino.data.formatBytes
import com.gasan.gosakino.data.formatTime

/** Отступ снизу под плавающую стеклянную панель вкладок. */
val TabBarSpace = 118.dp

private fun progressFraction(state: UiState, series: Series): Float? =
    state.progress.values
        .filter { it.seriesId == series.id && !it.watched }
        .maxByOrNull { it.updatedAtMs }?.fraction

@Composable
private fun SeriesRow(
    state: UiState,
    series: List<Series>,
    ranked: Boolean = false,
    onOpen: (Series) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(series.withIndex().toList(), key = { it.value.id }) { (index, s) ->
            SeriesCard(
                series = s,
                modifier = Modifier.width(132.dp),
                progressFraction = progressFraction(state, s),
                rank = if (ranked) index + 1 else null,
            ) { onOpen(s) }
        }
    }
}

private fun addedLabel(addedAtEpochDay: Long): String {
    val days = GosaKinoViewModel.todayEpochDay() - addedAtEpochDay
    return when {
        days <= 0L -> "сегодня"
        days == 1L -> "вчера"
        days < 7L -> "$days дн. назад"
        days < 14L -> "неделю назад"
        else -> "${days / 7} нед. назад"
    }
}

// ---------- Вход по коду приглашения ----------

@Composable
fun LoginScreen(onLogin: (name: String, code: String) -> String?) {
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(Pink.Bg)) {
        // Розовое свечение сверху — как ambient под стеклом.
        Box(
            Modifier
                .fillMaxWidth()
                .height(340.dp)
                .liquidBlur(40.dp)
                .background(
                    Brush.radialGradient(
                        listOf(Pink.Accent.copy(alpha = 0.45f), Color.Transparent)
                    )
                )
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                "GosaKino",
                style = MaterialTheme.typography.headlineLarge,
                color = Pink.Accent,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Кинотеатр для своих. Вход по коду приглашения — " +
                    "у каждого свой аккаунт, свой прогресс и свои закладки.",
                color = Pink.Muted,
            )
            Spacer(Modifier.height(28.dp))
            GlassSurface(shape = RoundedCornerShape(26.dp)) {
                Column(Modifier.padding(20.dp)) {
                    GlassTextField(
                        value = name, onValueChange = { name = it },
                        placeholder = "Имя",
                    )
                    Spacer(Modifier.height(12.dp))
                    GlassTextField(
                        value = code, onValueChange = { code = it.uppercase() },
                        placeholder = "GOSAKINO-XXXXXX",
                    )
                    error?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, color = Pink.Error)
                    }
                    Spacer(Modifier.height(18.dp))
                    PinkButton(
                        text = "Войти",
                        modifier = Modifier.fillMaxWidth(),
                    ) { error = onLogin(name, code) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Для проверки без сервера: код GOSAKINO-DEMO",
                style = MaterialTheme.typography.bodySmall,
                color = Pink.Muted,
            )
        }
    }
}

/** Текстовое поле в стеклянной пилюле. */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    GlassSurface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(50)) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(10.dp))
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(placeholder, color = Pink.Muted, fontSize = 15.sp)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = SolidColor(Pink.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (trailingIcon != null) {
                Spacer(Modifier.width(8.dp))
                trailingIcon()
            }
        }
    }
}

// ---------- Главная: герой + Новое / Новые серии / Популярное / Онгоинги ----------

@Composable
fun HomeScreen(
    state: UiState,
    onOpen: (Series) -> Unit,
    onPlay: (Series, Episode) -> Unit,
    onToggleBookmark: (String) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = TabBarSpace),
    ) {
        item { HeroPager(state, onOpen, onPlay, onToggleBookmark) }

        if (state.continueWatching.isNotEmpty()) {
            item { SectionTitle("Продолжить") }
            item { ContinueRow(state, onPlay) }
        }
        if (state.newSeries.isNotEmpty()) {
            item { SectionTitle("Новое") }
            item { SeriesRow(state, state.newSeries, onOpen = onOpen) }
        }
        if (state.newEpisodes.isNotEmpty()) {
            item { SectionTitle("Новые серии") }
            item { NewEpisodesRow(state, onOpen, onPlay) }
        }
        item { SectionTitle("Популярное") }
        item { SeriesRow(state, state.popularSeries.take(10), ranked = true, onOpen = onOpen) }
        if (state.ongoingSeries.isNotEmpty()) {
            item { SectionTitle("Онгоинги") }
            item { SeriesRow(state, state.ongoingSeries, onOpen = onOpen) }
        }
    }
}

@Composable
private fun HeroPager(
    state: UiState,
    onOpen: (Series) -> Unit,
    onPlay: (Series, Episode) -> Unit,
    onToggleBookmark: (String) -> Unit,
) {
    val heroes = state.heroSeries
    if (heroes.isEmpty()) return
    val pagerState = rememberPagerState(pageCount = { heroes.size })

    Box {
        HorizontalPager(state = pagerState) { page ->
            val series = heroes[page]
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 4.6f)
                    .clickable { onOpen(series) }
            ) {
                Poster(series, Modifier.fillMaxSize(), showTitle = false)
                // Градиент в чёрный — герой «растворяется» в фон.
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.35f to Color.Transparent,
                            0.78f to Color.Black.copy(alpha = 0.55f),
                            1f to Pink.Bg,
                        )
                    )
                )
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 16.dp, vertical = 18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RatingBadge(series.rating)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            buildString {
                                append("${series.year}")
                                append(if (series.isFilm) " · Фильм" else " · Сериал")
                                if (series.isOngoing) append(" · Онгоинг")
                                append(" · ")
                                append(series.genres.joinToString(", "))
                            },
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        series.title,
                        style = MaterialTheme.typography.headlineLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val next = state.nextEpisode(series)
                        PinkButton(
                            text = if (progressFraction(state, series) != null) "Продолжить" else "Смотреть",
                            modifier = Modifier.weight(1f),
                            enabled = next != null,
                        ) { next?.let { onPlay(series, it) } }
                        GlassIconButton(onClick = { onToggleBookmark(series.id) }) {
                            Icon(
                                if (series.id in state.bookmarks) Icons.Filled.Bookmark
                                else Icons.Filled.BookmarkBorder,
                                contentDescription = "В закладки",
                                tint = if (series.id in state.bookmarks) Pink.Accent else Color.White,
                            )
                        }
                    }
                }
            }
        }
        // Логотип и приветствие поверх героя.
        Row(
            Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = 16.dp, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "GosaKino",
                color = Pink.Accent,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 21.sp,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Привет, ${state.activeAccount?.name ?: ""}",
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Точки страниц: активная — розовая пилюля.
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            heroes.indices.forEach { i ->
                val active = i == pagerState.currentPage
                Box(
                    Modifier
                        .height(5.dp)
                        .width(if (active) 18.dp else 5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (active) Pink.Accent else Color.White.copy(alpha = 0.35f))
                )
            }
        }
    }
}

@Composable
private fun ContinueRow(state: UiState, onPlay: (Series, Episode) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(state.continueWatching, key = { it.second.episodeId }) { (series, p) ->
            val episode = series.episode(p.episodeId)
            Column(Modifier.width(220.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clickable { episode?.let { onPlay(series, it) } }
                ) {
                    Poster(series, Modifier.fillMaxSize())
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Pink.Accent.copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow, contentDescription = "Продолжить",
                            tint = Pink.OnAccent, modifier = Modifier.size(30.dp),
                        )
                    }
                    LinearProgressIndicator(
                        progress = { p.fraction },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(4.dp),
                        color = Pink.Accent,
                        trackColor = Color(0x66000000),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    series.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${episode?.label ?: ""} · осталось " +
                        formatTime((p.durationMs - p.positionMs).coerceAtLeast(0)),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pink.Muted,
                )
            }
        }
    }
}

@Composable
private fun NewEpisodesRow(
    state: UiState,
    onOpen: (Series) -> Unit,
    onPlay: (Series, Episode) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(state.newEpisodes, key = { it.second.id }) { (series, episode) ->
            val p: Progress? = state.progress[episode.id]
            Column(Modifier.width(196.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clickable { onPlay(series, episode) }
                ) {
                    Poster(series, Modifier.fillMaxSize(), showTitle = false)
                    Text(
                        episode.label,
                        color = Pink.OnAccent,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .padding(8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Pink.Accent)
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                    if (p?.watched == true) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "Просмотрено",
                            tint = Pink.Accent,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(20.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    series.title, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpen(series) },
                )
                Text(
                    "${episode.title} · ${addedLabel(episode.addedAtEpochDay)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Pink.Muted,
                    maxLines = 1,
                )
            }
        }
    }
}

// ---------- Поиск: чипы Все/Сериалы/Фильмы + жанры, сетка обложек ----------

@Composable
fun SearchScreen(state: UiState, onOpen: (Series) -> Unit) {
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<TitleKind?>(null) }
    var genre by remember { mutableStateOf<String?>(null) }
    val genres = remember(state.catalog) {
        state.catalog.flatMap { it.genres }.distinct().sorted()
    }
    val q = query.trim().lowercase()
    val results = state.catalog.filter { s ->
        (kind == null || s.kind == kind) &&
            (genre == null || genre in s.genres) &&
            (q.isBlank() || s.title.lowercase().contains(q) ||
                s.genres.any { it.lowercase().contains(q) } ||
                s.year.toString().contains(q))
    }.sortedByDescending { it.rating }

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Поиск", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(14.dp))
        GlassTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Название, жанр или год",
            leadingIcon = {
                Icon(Icons.Filled.Search, contentDescription = null, tint = Pink.Accent)
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    Icon(
                        Icons.Filled.Close, contentDescription = "Очистить",
                        tint = Pink.Muted,
                        modifier = Modifier.clickable { query = "" },
                    )
                }
            } else null,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PinkChip("Все", kind == null) { kind = null }
            PinkChip("Сериалы", kind == TitleKind.SERIES) { kind = TitleKind.SERIES }
            PinkChip("Фильмы", kind == TitleKind.FILM) { kind = TitleKind.FILM }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            genres.forEach { g ->
                PinkChip(g, genre == g) { genre = if (genre == g) null else g }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (results.isEmpty()) {
            Text(
                "Ничего не нашлось. Попробуй другое название или сбрось фильтры.",
                color = Pink.Muted,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                contentPadding = PaddingValues(bottom = TabBarSpace),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(results, key = { it.id }) { s ->
                    SeriesCard(s, progressFraction = progressFraction(state, s)) { onOpen(s) }
                }
            }
        }
    }
}

// ---------- Расписание: дни недели ----------

@Composable
fun ScheduleScreen(state: UiState, onOpen: (Series) -> Unit) {
    val today = remember { GosaKinoViewModel.todayWeekday() }
    var weekday by remember { mutableIntStateOf(today) }
    val daySeries = state.scheduleFor(weekday)

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Расписание", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Новые серии онгоингов по дням недели",
            color = Pink.Muted,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            (1..7).forEach { day ->
                val selected = day == weekday
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (selected) Pink.Accent else Color.White.copy(alpha = 0.07f)
                        )
                        .clickable { weekday = day }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        WEEKDAY_SHORT[day - 1],
                        color = if (selected) Pink.OnAccent else Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                    if (day == today) {
                        Spacer(Modifier.height(3.dp))
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(if (selected) Pink.OnAccent else Pink.Accent)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            WEEKDAY_FULL[weekday - 1] + if (weekday == today) " · сегодня" else "",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(Modifier.height(12.dp))
        AnimatedVisibility(
            visible = daySeries.isEmpty(),
            enter = fadeIn(), exit = fadeOut(),
        ) {
            Text("В этот день новых серий нет.", color = Pink.Muted)
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = TabBarSpace),
        ) {
            items(daySeries, key = { it.id }) { series ->
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(series) },
                    shape = RoundedCornerShape(22.dp),
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Poster(
                            series,
                            Modifier.width(54.dp).aspectRatio(2f / 3f),
                            showTitle = false,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                series.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "Следующая: S${series.seasons.lastOrNull()?.number ?: 1} " +
                                    "E${series.episodeCount + 1} · вышло ${series.episodeCount}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pink.Muted,
                            )
                            Spacer(Modifier.height(5.dp))
                            RatingBadge(series.rating)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Icon(
                                Icons.Filled.Schedule,
                                contentDescription = null,
                                tint = Pink.Accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                series.releaseTime ?: "",
                                color = Pink.AccentSoft,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------- Я смотрю: смотрю / закладки / скачанное ----------

@Composable
fun WatchingScreen(
    state: UiState,
    onOpen: (Series) -> Unit,
    onPlay: (Series, Episode) -> Unit,
    onPlayDownloaded: (String) -> Unit,
    onDeleteDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRefreshDownloads: () -> Unit,
) {
    var segment by remember { mutableIntStateOf(0) } // 0 смотрю, 1 закладки, 2 скачанное
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Я смотрю", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PinkChip("Смотрю", segment == 0) { segment = 0 }
            PinkChip("Закладки", segment == 1) { segment = 1 }
            PinkChip("Скачанное", segment == 2) { segment = 2 }
        }
        Spacer(Modifier.height(16.dp))
        when (segment) {
            0 -> LibraryList(
                state = state,
                series = state.watchingSeries,
                emptyText = "Пока пусто. Открой тайтл и нажми «Я смотрю» — " +
                    "или просто начни смотреть, он добавится сам.",
                onOpen = onOpen, onPlay = onPlay,
            )
            1 -> LibraryList(
                state = state,
                series = state.bookmarkedSeries,
                emptyText = "Закладок пока нет. Жми «В закладки» на странице тайтла.",
                onOpen = onOpen, onPlay = onPlay,
            )
            else -> DownloadsSection(
                state = state,
                onPlayDownloaded = onPlayDownloaded,
                onDelete = onDeleteDownload,
                onCancel = onCancelDownload,
                onRefresh = onRefreshDownloads,
            )
        }
    }
}

@Composable
private fun LibraryList(
    state: UiState,
    series: List<Series>,
    emptyText: String,
    onOpen: (Series) -> Unit,
    onPlay: (Series, Episode) -> Unit,
) {
    if (series.isEmpty()) {
        Text(emptyText, color = Pink.Muted)
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = TabBarSpace),
    ) {
        items(series, key = { it.id }) { s ->
            val next = state.nextEpisode(s)
            val watched = s.allEpisodes.count { state.progress[it.id]?.watched == true }
            GlassSurface(
                modifier = Modifier.fillMaxWidth().clickable { onOpen(s) },
                shape = RoundedCornerShape(22.dp),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Poster(s, Modifier.width(60.dp).aspectRatio(2f / 3f), showTitle = false)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.title, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            when {
                                s.isFilm -> "Фильм · ${s.year}"
                                watched >= s.episodeCount -> "Просмотрено всё · ${s.episodeCount} сер."
                                else -> "Далее: ${next?.label ?: ""} · $watched из ${s.episodeCount}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Pink.Muted,
                        )
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { state.watchedFraction(s) },
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = Pink.Accent,
                            trackColor = Color.White.copy(alpha = 0.12f),
                        )
                        state.ratings[s.id]?.let { own ->
                            Spacer(Modifier.height(7.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Star, contentDescription = null,
                                    tint = Pink.Accent, modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Твоя оценка: $own/10",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Pink.AccentSoft,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Pink.Accent)
                            .clickable { next?.let { onPlay(s, it) } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow, contentDescription = "Смотреть",
                            tint = Pink.OnAccent, modifier = Modifier.size(28.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DownloadsSection(
    state: UiState,
    onPlayDownloaded: (String) -> Unit,
    onDelete: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = TabBarSpace)) {
        Text(
            "Занято ${formatBytes(state.offlineUsedBytes)} из ${formatBytes(Limits.OFFLINE_LIMIT_BYTES)}",
            color = Pink.Muted,
        )
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = {
                (state.offlineUsedBytes.toFloat() / Limits.OFFLINE_LIMIT_BYTES).coerceIn(0f, 1f)
            },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = Pink.Accent,
            trackColor = Color.White.copy(alpha = 0.12f),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onRefresh) { Text("Обновить список") }
        Spacer(Modifier.height(14.dp))

        if (state.downloadingIds.isNotEmpty()) {
            Text("Качается сейчас", style = MaterialTheme.typography.titleMedium)
            state.downloadingIds.forEach { episodeId ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Download, contentDescription = null,
                        tint = Pink.Accent, modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(episodeId, Modifier.weight(1f), color = Pink.Muted)
                    OutlinedButton(onClick = { onCancel(episodeId) }) { Text("Отменить") }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (state.downloads.isEmpty()) {
            Text(
                "Пока пусто. Открой сериал и нажми стрелку скачивания у серии — " +
                    "по умолчанию качается только по Wi-Fi.",
                color = Pink.Muted,
            )
        } else {
            state.downloads.forEach { d ->
                GlassSurface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(
                        Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${d.seriesTitle} · ${d.episodeLabel}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                formatBytes(d.sizeBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = Pink.Muted,
                            )
                        }
                        IconButton(onClick = { onPlayDownloaded(d.episodeId) }) {
                            Icon(
                                Icons.Filled.PlayArrow, contentDescription = "Смотреть",
                                tint = Pink.Accent,
                            )
                        }
                        IconButton(onClick = { onDelete(d.episodeId) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить", tint = Pink.Muted)
                        }
                    }
                }
            }
        }
    }
}

// ---------- Профиль: статистика, уровень, аккаунты, настройки ----------

@Composable
fun ProfileScreen(
    state: UiState,
    onSwitchAccount: (String) -> Unit,
    onLogout: () -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onNotifications: (Boolean) -> Unit,
    onTestNotification: () -> Unit,
    /** Не null только у владельца: вход в админ-меню GosaKino. */
    onOpenAdmin: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Профиль", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(18.dp))

        // Шапка: аватар, имя, уровень.
        GlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            glow = true,
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(Pink.AccentSoft, Pink.Accent, Pink.AccentDeep)
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (state.activeAccount?.name ?: "?").take(1).uppercase(),
                            color = Pink.OnAccent,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 28.sp,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.activeAccount?.name ?: "",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.EmojiEvents, contentDescription = null,
                                tint = Pink.Accent, modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                "Уровень ${state.level}",
                                color = Pink.AccentSoft,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(
                    progress = { state.levelFraction },
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = Pink.Accent,
                    trackColor = Color.White.copy(alpha = 0.14f),
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    "До уровня ${state.level + 1}: ещё ${state.episodesToNextLevel} сер.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Pink.Muted,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        // Статистика 2x2.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("${state.watchedEpisodes}", "серий просмотрено", Modifier.weight(1f))
            StatCard(
                if (state.watchedMinutes >= 60) "${state.watchedMinutes / 60} ч"
                else "${state.watchedMinutes} мин",
                "время просмотра", Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("${state.watching.size}", "сейчас смотрю", Modifier.weight(1f))
            StatCard("${state.bookmarks.size}", "в закладках", Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("${state.ratings.size}", "оценок поставлено", Modifier.weight(1f))
            StatCard(
                if (state.ratings.isEmpty()) "—"
                else "%.1f".format(state.ratings.values.average()),
                "средняя оценка", Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(28.dp))
        Text("Аккаунты", style = MaterialTheme.typography.titleLarge)
        Text(
            "Прогресс, закладки и оценки у каждого аккаунта свои.",
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
        )
        Spacer(Modifier.height(10.dp))
        state.accounts.forEach { account ->
            val active = account.id == state.activeAccount?.id
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onSwitchAccount(account.id) },
                shape = RoundedCornerShape(20.dp),
                glow = active,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(account.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Код: ${account.inviteCode} · " +
                                if (account.isOwner) "владелец" else "зритель",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pink.Muted,
                        )
                    }
                    if (active) {
                        Icon(
                            Icons.Filled.CheckCircle, contentDescription = "Активный",
                            tint = Pink.Accent,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            Text("Выйти / добавить аккаунт по коду")
        }

        if (onOpenAdmin != null) {
            Spacer(Modifier.height(28.dp))
            Text("Админ GosaKino", style = MaterialTheme.typography.titleLarge)
            Text(
                "Только владелец: макет сериала, обложка, описание, сезоны и эпизоды. " +
                    "Серии также закидываются через Telegram-бота с твоего admin ID.",
                style = MaterialTheme.typography.bodySmall,
                color = Pink.Muted,
            )
            Spacer(Modifier.height(10.dp))
            GlassSurface(
                modifier = Modifier.fillMaxWidth().clickable { onOpenAdmin() },
                shape = RoundedCornerShape(20.dp),
                glow = true,
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Меню админа",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "Сериалы, сезоны, эпизоды, превью обложки",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pink.Muted,
                        )
                    }
                    Text(
                        "›",
                        color = Pink.Accent,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        Text("Скачивание", style = MaterialTheme.typography.titleLarge)
        SettingRow(
            title = "Только по Wi-Fi",
            subtitle = "Без Wi-Fi скачивание ждёт в очереди и не ест мобильный трафик",
            checked = state.wifiOnly,
            onChange = onWifiOnly,
        )
        Text(
            "Лимит офлайна: ${formatBytes(Limits.OFFLINE_LIMIT_BYTES)} на всё приложение. " +
                "Сейчас занято ${formatBytes(state.offlineUsedBytes)}.",
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
        )

        Spacer(Modifier.height(28.dp))
        Text("Уведомления", style = MaterialTheme.typography.titleLarge)
        SettingRow(
            title = "Новые серии и скачивание",
            subtitle = "Уведомление, когда вышла серия и когда файл докачался",
            checked = state.notificationsEnabled,
            onChange = onNotifications,
        )
        OutlinedButton(onClick = onTestNotification, modifier = Modifier.fillMaxWidth()) {
            Text("Проверить уведомление")
        }

        Spacer(Modifier.height(28.dp))
        Text(
            "GosaKino 1.0.0 · скорость плеера сейчас ${state.playerSpeed}x (меняется в плеере)",
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
        )
        Spacer(Modifier.height(TabBarSpace))
    }
}

@Composable
private fun StatCard(value: String, label: String, modifier: Modifier = Modifier) {
    GlassSurface(modifier = modifier, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(
                value,
                color = Pink.Accent,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 24.sp,
            )
            Spacer(Modifier.height(3.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = Pink.Muted)
        }
    }
}

@Composable
private fun SettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Pink.Muted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Pink.OnAccent,
                checkedTrackColor = Pink.Accent,
                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
            ),
        )
    }
}
