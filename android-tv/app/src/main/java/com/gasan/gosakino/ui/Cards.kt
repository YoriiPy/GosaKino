package com.gasan.gosakino.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.gasan.gosakino.data.WEEKDAY_SHORT

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RatingBadge(rating: Double, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Pink.Accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = Pink.Accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("%.1f".format(rating), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

fun seriesMeta(series: Series): String = buildString {
    append("${series.year}")
    if (series.genres.isNotEmpty()) append(" · ${series.genres.joinToString(", ")}")
    append(if (series.isFilm) " · Фильм" else " · ${series.episodeCount} сер.")
    if (series.isOngoing) append(" · онгоинг")
}

/**
 * Широкая карточка 16:9 для рядов главной: фон, рейтинг, прогресс,
 * название под карточкой. Фокус — рамка, свечение, масштаб и герой сверху.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun WideCard(
    series: Series,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progressFraction: Float? = null,
    subtitle: String? = null,
    autofocus: Boolean = false,
    onFocused: (() -> Unit)? = null,
) {
    Column(modifier.width(320.dp).appearAnimation()) {
        TvFocusable(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            shape = RoundedCornerShape(16.dp),
            containerColor = Pink.Surface.copy(alpha = 0.65f),
            focusedScale = 1.05f,
            glass = GlassStyle.SUBTLE,
            glassOverContent = true,
            autofocus = autofocus,
            onFocused = onFocused,
        ) {
            PosterArt(series, Modifier.fillMaxSize(), wide = true)
            RatingBadge(series.rating, Modifier.align(Alignment.BottomEnd).padding(10.dp))
            if (series.isOngoing && series.releaseWeekday != null) {
                Text(
                    WEEKDAY_SHORT[(series.releaseWeekday - 1).coerceIn(0, 6)] +
                        (series.releaseTime?.let { " $it" } ?: ""),
                    color = Pink.AccentSoft,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.60f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (progressFraction != null && progressFraction > 0f) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = progressFraction.coerceIn(0f, 1f),
                        animationSpec = tween(600),
                        label = "cardProgress",
                    )
                    Box(
                        Modifier
                            .fillMaxWidth(animatedProgress)
                            .height(5.dp)
                            .background(Pink.Accent)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            series.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle ?: seriesMeta(series),
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Постерная карточка 2:3 для сеток каталога и поиска. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PosterCard(
    series: Series,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    autofocus: Boolean = false,
    onFocused: (() -> Unit)? = null,
    widthDp: Int = 200,
) {
    Column(modifier.width(widthDp.dp).appearAnimation()) {
        TvFocusable(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            shape = RoundedCornerShape(16.dp),
            containerColor = Pink.Surface.copy(alpha = 0.65f),
            focusedScale = 1.06f,
            glass = GlassStyle.SUBTLE,
            glassOverContent = true,
            autofocus = autofocus,
            onFocused = onFocused,
        ) {
            PosterArt(series, Modifier.fillMaxSize(), wide = false)
            RatingBadge(series.rating, Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            series.title,
            style = MaterialTheme.typography.titleMedium,
            fontSize = 17.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${series.year} · ${if (series.isFilm) "Фильм" else "${series.episodeCount} сер."}",
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Карточка серии на странице тайтла: номер, длительность, прогресс, галочка. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun EpisodeCard(
    series: Series,
    episode: Episode,
    progressFraction: Float?,
    watched: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    autofocus: Boolean = false,
) {
    Column(modifier.width(300.dp).appearAnimation()) {
        TvFocusable(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            shape = RoundedCornerShape(16.dp),
            containerColor = Pink.Surface.copy(alpha = 0.65f),
            focusedScale = 1.05f,
            glass = GlassStyle.SUBTLE,
            glassOverContent = true,
            autofocus = autofocus,
        ) {
            PosterArt(series, Modifier.fillMaxSize(), wide = true)
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(58.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (watched) Icons.Filled.Check else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Pink.Accent,
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(
                episode.label,
                color = Pink.OnAccent,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Pink.Accent)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (progressFraction != null && progressFraction > 0f && !watched) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    val animatedProgress by animateFloatAsState(
                        targetValue = progressFraction.coerceIn(0f, 1f),
                        animationSpec = tween(600),
                        label = "cardProgress",
                    )
                    Box(
                        Modifier
                            .fillMaxWidth(animatedProgress)
                            .height(5.dp)
                            .background(Pink.Accent)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "${episode.number}. ${episode.title}",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            buildString {
                if (episode.durationMin > 0) append("${episode.durationMin} мин")
                if (watched) append(if (isEmpty()) "Просмотрено" else " · Просмотрено")
                else if (progressFraction != null && progressFraction > 0f) {
                    append(" · осталось ${(100 - progressFraction * 100).toInt()}%")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (watched) Pink.AccentSoft else Pink.Muted,
            maxLines = 1,
            softWrap = false,
        )
    }
}
