package com.gasan.gosakino.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.WEEKDAY_FULL
import com.gasan.gosakino.data.formatTime

/**
 * Страница тайтла в паттернах AniMovie, код свой:
 * герой-обложка, розовая «Смотреть», ряд действий
 * «Я смотрю / В закладки / Оценить / Уведомлять»,
 * сезоны чипами, эпизоды горизонтальной лентой.
 */
@Composable
fun DetailScreen(
    series: Series,
    state: UiState,
    onBack: () -> Unit,
    onPlay: (Series, Episode) -> Unit,
    onToggleWatching: () -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleNotify: () -> Unit,
    onRate: (Int) -> Unit,
    onDownload: (Series, Episode) -> Unit,
    isDownloaded: (String) -> Boolean,
) {
    var seasonIndex by remember(series.id) { mutableIntStateOf(0) }
    var ratingOpen by remember(series.id) { mutableStateOf(false) }
    val season = series.seasons.getOrNull(seasonIndex) ?: series.seasons.firstOrNull()
    val isWatching = series.id in state.watching
    val isBookmarked = series.id in state.bookmarks
    val isNotify = series.id in state.notifySet
    val ownRating = state.ratings[series.id]
    val next = state.nextEpisode(series)
    val hasProgress = state.progress.values.any { it.seriesId == series.id }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item {
            // --- Герой ---
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3.4f)
            ) {
                Poster(series, Modifier.fillMaxSize(), showTitle = false)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.30f to Color.Transparent,
                            0.75f to Color.Black.copy(alpha = 0.55f),
                            1f to Pink.Bg,
                        )
                    )
                )
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    GlassIconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Назад",
                            tint = Color.White,
                        )
                    }
                    GlassIconButton(onClick = onToggleBookmark) {
                        Icon(
                            if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            contentDescription = "В закладки",
                            tint = if (isBookmarked) Pink.Accent else Color.White,
                        )
                    }
                }
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RatingBadge(series.rating)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            buildString {
                                append("${series.year}")
                                append(if (series.isFilm) " · Фильм" else " · Сериал")
                                if (series.isOngoing) {
                                    append(" · Онгоинг")
                                    series.releaseWeekday?.let {
                                        append(" · ${WEEKDAY_FULL[it - 1].lowercase()}")
                                    }
                                    series.releaseTime?.let { append(" $it") }
                                }
                            },
                            color = Color.White.copy(alpha = 0.88f),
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
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        series.genres.forEach { genre ->
                            Text(
                                genre,
                                color = Pink.AccentSoft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(series.description, color = Pink.Muted)
                Spacer(Modifier.height(18.dp))

                // --- Розовая «Смотреть» ---
                PinkButton(
                    text = when {
                        next == null -> "Нет серий"
                        series.isFilm -> if (hasProgress) "Продолжить фильм" else "Смотреть фильм"
                        hasProgress -> "Продолжить · ${next.label}"
                        else -> "Смотреть · ${next.label}"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = next != null,
                ) { next?.let { onPlay(series, it) } }

                Spacer(Modifier.height(14.dp))

                // --- Ряд действий ---
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ActionButton(
                        icon = if (isWatching) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        label = "Я смотрю",
                        active = isWatching,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleWatching,
                    )
                    ActionButton(
                        icon = if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        label = "В закладки",
                        active = isBookmarked,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleBookmark,
                    )
                    ActionButton(
                        icon = if (ownRating != null) Icons.Filled.Star else Icons.Filled.StarBorder,
                        label = if (ownRating != null) "Оценка $ownRating" else "Оценить",
                        active = ownRating != null || ratingOpen,
                        modifier = Modifier.weight(1f),
                        onClick = { ratingOpen = !ratingOpen },
                    )
                    ActionButton(
                        icon = if (isNotify) Icons.Filled.Notifications else Icons.Filled.NotificationsNone,
                        label = "Уведомлять",
                        active = isNotify,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleNotify,
                    )
                }

                // --- Оценка 1..10 ---
                AnimatedVisibility(
                    visible = ratingOpen,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column {
                        Spacer(Modifier.height(14.dp))
                        GlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            glow = true,
                        ) {
                            Column(
                                Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    if (ownRating != null) "Твоя оценка: $ownRating из 10"
                                    else "Оцени от 1 до 10",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    (1..10).forEach { value ->
                                        val filled = ownRating != null && value <= ownRating
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { onRate(value) }
                                                .padding(horizontal = 4.dp, vertical = 4.dp),
                                        ) {
                                            Icon(
                                                if (filled) Icons.Filled.Star else Icons.Filled.StarBorder,
                                                contentDescription = "Оценка $value",
                                                tint = if (filled) Pink.Accent
                                                else Color.White.copy(alpha = 0.45f),
                                                modifier = Modifier.size(26.dp),
                                            )
                                            Text(
                                                "$value",
                                                fontSize = 10.sp,
                                                color = if (filled) Pink.AccentSoft else Pink.Muted,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Повторный тап по своей цифре снимает оценку",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Pink.Muted,
                                )
                            }
                        }
                    }
                }

                // --- Сезоны чипами ---
                if (!series.isFilm && series.seasons.size > 1) {
                    Spacer(Modifier.height(22.dp))
                    Text("Сезоны", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        series.seasons.forEachIndexed { index, s ->
                            PinkChip("Сезон ${s.number}", index == seasonIndex) {
                                seasonIndex = index
                            }
                        }
                    }
                } else if (!series.isFilm) {
                    Spacer(Modifier.height(22.dp))
                    Text("Эпизоды", style = MaterialTheme.typography.titleLarge)
                }
            }
        }

        // --- Эпизоды горизонтально ---
        if (season != null) {
            item {
                Spacer(Modifier.height(14.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(season.episodes, key = { it.id }) { episode ->
                        EpisodeCard(
                            series = series,
                            episode = episode,
                            state = state,
                            downloaded = isDownloaded(episode.id),
                            downloading = episode.id in state.downloadingIds,
                            onPlay = { onPlay(series, episode) },
                            onDownload = { onDownload(series, episode) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    GlassClickable(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        glow = active,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) Pink.Accent else Color.White,
                modifier = Modifier.size(23.dp),
            )
            Spacer(Modifier.height(5.dp))
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) Pink.AccentSoft else Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EpisodeCard(
    series: Series,
    episode: Episode,
    state: UiState,
    downloaded: Boolean,
    downloading: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
) {
    val p = state.progress[episode.id]
    Column(Modifier.width(228.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clickable(onClick = onPlay)
        ) {
            Poster(series, Modifier.fillMaxSize(), showTitle = false)
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0.4f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.65f),
                    )
                )
            )
            Text(
                if (series.isFilm) "Фильм" else "${episode.number}",
                color = Color.White.copy(alpha = 0.92f),
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (series.isFilm) 20.sp else 34.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 8.dp),
            )
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Pink.Accent.copy(alpha = 0.92f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow, contentDescription = "Смотреть",
                    tint = Pink.OnAccent, modifier = Modifier.size(28.dp),
                )
            }
            if (p?.watched == true) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "Просмотрено",
                    tint = Pink.Accent,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(21.dp),
                )
            }
            if (p != null && p.fraction > 0f && !p.watched) {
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
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (series.isFilm) series.title else "${episode.number}. ${episode.title}",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append("${episode.durationMin} мин")
                        if (downloaded) append(" · скачано")
                        if (downloading) append(" · качается…")
                        if (p != null && !p.watched && p.positionMs > 5_000) {
                            append(" · с ${formatTime(p.positionMs)}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Pink.Muted,
                    maxLines = 1,
                )
            }
            GlassIconButton(onClick = onDownload) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = "Скачать офлайн",
                    tint = when {
                        downloaded -> Pink.Accent
                        downloading -> Pink.AccentSoft
                        else -> Color.White
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
