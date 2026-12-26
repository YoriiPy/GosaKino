package com.gasan.gosakino.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.WEEKDAY_FULL

/**
 * Страница тайтла на телевизоре: широкий герой-фон, действия пультом,
 * сезоны чипами, серии горизонтальной лентой с прогрессом и галочками,
 * своя оценка 1–10 звёздами (стрелки + OK).
 */
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    state: TvUiState,
    series: Series,
    vm: TvViewModel,
    onPlay: (Episode) -> Unit,
    onBack: () -> Unit,
) {
    var seasonNumber by remember(series.id) {
        mutableIntStateOf(state.nextEpisode(series)?.season ?: series.seasons.firstOrNull()?.number ?: 1)
    }
    val season = series.seasons.firstOrNull { it.number == seasonNumber }
        ?: series.seasons.firstOrNull()
    val next = state.nextEpisode(series)
    val myRating = state.ratings[series.id] ?: 0
    val isOwner = state.activeAccount?.isOwner == true
    var editorOpen by remember(series.id) { mutableStateOf(false) }
    var editorOpenedOnce by remember(series.id) { mutableStateOf(false) }
    var editorSaved by remember(series.id) { mutableStateOf(false) }
    val editorFocus = remember { FocusRequester() }
    // Закрыли редактор — фокус пульта возвращается на кнопку «Редактор»,
    // а не пропадает вместе с панелью.
    LaunchedEffect(editorOpen) {
        if (!editorOpen && editorOpenedOnce) {
            runCatching { editorFocus.requestFocus() }
        }
    }
    BackHandler(enabled = editorOpen) { editorOpen = false }

    Box(Modifier.fillMaxSize().appearAnimation()) {
    LazyColumn(
        Modifier.fillMaxSize().background(Pink.Bg),
        contentPadding = PaddingValues(bottom = 56.dp),
    ) {
        item(key = "hero") {
            Box(Modifier.fillMaxWidth().height(560.dp)) {
                PosterArt(series, Modifier.fillMaxSize(), wide = true, cornerDp = 0)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 0.92f),
                            0.6f to Color.Black.copy(alpha = 0.45f),
                            1f to Color.Transparent,
                        )
                    )
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(0.5f to Color.Transparent, 1f to Pink.Bg)
                    )
                )
                TvIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    description = "Назад",
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.TopStart).padding(36.dp),
                    size = 60,
                )
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 64.dp, end = 64.dp, bottom = 40.dp)
                        .fillMaxWidth(0.80f),
                    shape = RoundedCornerShape(36.dp),
                    glow = true,
                ) {
                Column(Modifier.padding(horizontal = 36.dp, vertical = 30.dp)) {
                    if (series.isOngoing && series.releaseWeekday != null) {
                        Text(
                            "ОНГОИНГ · ${WEEKDAY_FULL[(series.releaseWeekday - 1).coerceIn(0, 6)]}" +
                                (series.releaseTime?.let { " · $it" } ?: ""),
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
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RatingBadge(series.rating)
                        Spacer(Modifier.width(16.dp))
                        Text(
                            seriesMeta(series),
                            color = Pink.Muted,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (myRating > 0) {
                            Spacer(Modifier.width(16.dp))
                            Text(
                                "Моя оценка: $myRating/10",
                                color = Pink.AccentSoft,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (series.description.isNotBlank()) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            series.description,
                            color = Color.White.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(28.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvButton(
                            label = when {
                                next == null -> "Смотреть"
                                state.resumeMs(next) > 0 -> "Продолжить · ${next.label}"
                                series.isFilm -> "Смотреть фильм"
                                else -> "Смотреть · ${next.label}"
                            },
                            icon = Icons.Filled.PlayArrow,
                            primary = true,
                            autofocus = true,
                            onClick = { next?.let(onPlay) },
                        )
                        TvButton(
                            label = if (series.id in state.watching) "Я смотрю ✓" else "Я смотрю",
                            icon = Icons.Filled.Favorite,
                            onClick = { vm.toggleWatching(series.id) },
                        )
                        TvButton(
                            label = if (series.id in state.bookmarks) "В закладках ✓" else "В закладки",
                            icon = if (series.id in state.bookmarks) Icons.Filled.Check else Icons.Filled.Add,
                            onClick = { vm.toggleBookmark(series.id) },
                        )
                        if (series.isOngoing) {
                            TvButton(
                                label = if (series.id in state.notifySet) "Уведомлять ✓" else "Уведомлять",
                                icon = Icons.Filled.Notifications,
                                onClick = { vm.toggleNotify(series.id) },
                            )
                        }
                    }
                    if (isOwner) {
                        Spacer(Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvButton(
                                label = "Редактор",
                                icon = Icons.Filled.Edit,
                                modifier = Modifier.focusRequester(editorFocus),
                                onClick = {
                                    editorOpenedOnce = true
                                    editorOpen = true
                                },
                            )
                            if (editorSaved) {
                                Text(
                                    "Сохранено локально на этом ТВ; на сервер — через Admin API",
                                    color = Pink.Muted,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                }
            }
        }

        item(key = "rating-title") {
            TvSectionTitle("Моя оценка", Modifier.padding(start = 64.dp, top = 8.dp, bottom = 14.dp))
        }
        item(key = "rating") {
            Row(
                Modifier.padding(horizontal = 64.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (1..10).forEach { value ->
                    TvFocusable(
                        onClick = { vm.rate(series.id, value) },
                        modifier = Modifier.size(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        containerColor = if (value <= myRating) Pink.Accent.copy(alpha = 0.22f)
                        else Color.White.copy(alpha = 0.06f),
                        focusedContainerColor = Pink.Accent.copy(alpha = 0.35f),
                        focusedScale = 1.15f,
                    ) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = "Оценка $value",
                            tint = if (value <= myRating) Pink.Accent else Pink.Muted,
                            modifier = Modifier.align(Alignment.Center).size(30.dp),
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    if (myRating > 0) "$myRating из 10 · OK по той же звезде — снять"
                    else "Стрелками к звезде, OK — поставить",
                    color = Pink.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        if (!series.isFilm && series.seasons.size > 1) {
            item(key = "seasons-title") {
                TvSectionTitle("Сезоны", Modifier.padding(start = 64.dp, top = 36.dp, bottom = 14.dp))
            }
            item(key = "seasons") {
                LazyRow(
                    Modifier,
                    contentPadding = PaddingValues(horizontal = 64.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(series.seasons, key = { it.number }) { s ->
                        TvChip(
                            label = "Сезон ${s.number} · ${s.episodes.size} сер.",
                            selected = s.number == season?.number,
                            onClick = { seasonNumber = s.number },
                        )
                    }
                }
            }
        }

        item(key = "episodes-title") {
            TvSectionTitle(
                if (series.isFilm) "Фильм" else "Серии · сезон ${season?.number ?: 1}",
                Modifier.padding(start = 64.dp, top = 36.dp, bottom = 16.dp),
            )
        }
        item(key = "episodes") {
            LazyRow(
                Modifier,
                contentPadding = PaddingValues(horizontal = 64.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                items(season?.episodes.orEmpty(), key = { it.id }) { episode ->
                    val progress = state.progress[episode.id]
                    EpisodeCard(
                        series = series,
                        episode = episode,
                        progressFraction = progress?.fraction,
                        watched = progress?.watched == true,
                        onClick = { onPlay(episode) },
                    )
                }
            }
        }
    }
    if (editorOpen && isOwner) {
        SeriesEditorPanel(
            initialTitle = series.title,
            initialDescription = series.description,
            onCancel = { editorOpen = false },
            onSave = { title, description ->
                vm.updateSeriesLocally(series.id, title, description)
                editorSaved = true
                editorOpen = false
            },
        )
    }
    }
}

/**
 * Панель редактора владельца: название и описание, пульт — стрелки + OK,
 * Назад — отмена. Сохранение локальное (см. TvViewModel.updateSeriesLocally):
 * на сервер правка уйдёт через Admin API, когда он появится.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SeriesEditorPanel(
    initialTitle: String,
    initialDescription: String,
    onCancel: () -> Unit,
    onSave: (title: String, description: String) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var description by remember { mutableStateOf(initialDescription) }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { titleFocus.requestFocus() } }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)),
        contentAlignment = Alignment.Center,
    ) {
        GlassSurface(
            modifier = Modifier.width(960.dp),
            shape = RoundedCornerShape(36.dp),
            glow = true,
        ) {
            Column(Modifier.padding(horizontal = 44.dp, vertical = 36.dp)) {
                Text("Редактор", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Правка сохранится локально на этом телевизоре и сразу покажется " +
                        "в каталоге. На сервер она отправится через Admin API.",
                    color = Pink.Muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(24.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Название") },
                    singleLine = true,
                    colors = authColors(),
                    modifier = Modifier.width(872.dp).focusRequester(titleFocus),
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    minLines = 3,
                    maxLines = 5,
                    colors = authColors(),
                    modifier = Modifier.width(872.dp),
                )
                if (title.isBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Название не может быть пустым",
                        color = Pink.Error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TvButton(
                        label = "Сохранить",
                        primary = true,
                        onClick = {
                            if (title.isNotBlank()) onSave(title, description)
                        },
                    )
                    TvButton(label = "Отмена", onClick = onCancel)
                }
            }
        }
    }
}
