package com.gasan.gosakino.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.WEEKDAY_SHORT

/** Оттенок постера: заданный сервером или стабильный из id. */
fun posterHue(series: Series): Float =
    series.posterHue ?: ((series.id.hashCode() and 0xFFFF) / 65535f * 360f)

/**
 * Постер без картинок из сети: градиент + кольца + крупная буква.
 * Когда сервер отдаст posterUrl — сюда встанет AsyncImage (Coil),
 * раскладка карточек не поменяется.
 */
@Composable
fun Poster(series: Series, modifier: Modifier = Modifier, showTitle: Boolean = true) {
    val hue = posterHue(series)
    val top = Color.hsv(hue, 0.55f, 0.62f)
    val mid = Color.hsv((hue + 40f) % 360f, 0.65f, 0.34f)
    val bottom = Color.hsv((hue + 80f) % 360f, 0.70f, 0.10f)
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(top, mid, bottom)))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width * 0.82f
            val cy = size.height * 0.20f
            listOf(0.55f, 0.38f, 0.22f).forEachIndexed { i, r ->
                drawCircle(
                    color = Color.White.copy(alpha = 0.16f - i * 0.04f),
                    radius = size.minDimension * r,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.5f),
                )
            }
            drawCircle(
                color = Pink.Accent.copy(alpha = 0.35f),
                radius = size.minDimension * 0.10f,
                center = Offset(size.width * 0.18f, size.height * 0.78f),
            )
        }
        // Крупная буква-водяной знак.
        Text(
            series.title.take(1).uppercase(),
            color = Color.White.copy(alpha = 0.20f),
            fontSize = 84.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 6.dp),
        )
        // Затемнение снизу под название.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.72f),
                    )
                )
        )
        if (series.isNew) {
            Text(
                "НОВОЕ",
                color = Pink.OnAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .padding(8.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Pink.Accent)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        if (showTitle) {
            Text(
                series.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp),
            )
        }
    }
}

/** Бейдж рейтинга: розовая звезда + цифра на стеклянной подложке. */
@Composable
fun RatingBadge(rating: Double, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .border(0.7.dp, Pink.Accent.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = Pink.Accent, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            "%.1f".format(rating),
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Карточка тайтла: обложка 2:3, рейтинг поверх, название и мета снизу. */
@Composable
fun SeriesCard(
    series: Series,
    modifier: Modifier = Modifier,
    progressFraction: Float? = null,
    rank: Int? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = liquidSpring(),
        label = "cardPress",
    )
    val tick = rememberHapticTick()
    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interaction, indication = null) {
                tick()
                onClick()
            }
    ) {
        Box {
            Poster(series, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            RatingBadge(
                series.rating,
                Modifier.align(Alignment.BottomEnd).padding(7.dp),
            )
            if (series.isOngoing && series.releaseWeekday != null) {
                Text(
                    WEEKDAY_SHORT[(series.releaseWeekday - 1).coerceIn(0, 6)],
                    color = Pink.AccentSoft,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
            if (rank != null) {
                Text(
                    "$rank",
                    color = Pink.Accent,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 4.dp),
                )
            }
            if (progressFraction != null && progressFraction > 0f) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(4.dp),
                    color = Pink.Accent,
                    trackColor = Color(0x66000000),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            series.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            buildString {
                append("${series.year}")
                append(if (series.isFilm) " · Фильм" else " · ${series.episodeCount} сер.")
                if (series.isOngoing) append(" · онгоинг")
            },
            style = MaterialTheme.typography.bodySmall,
            color = Pink.Muted,
            maxLines = 1,
        )
    }
}

/** Заголовок раздела с розовой чертой-акцентом. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(20.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Pink.Accent)
        )
        Spacer(Modifier.width(9.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

/** Чип-фильтр: выбранный — розовый со свечением, остальные — стекло. */
@Composable
fun PinkChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        targetValue = if (selected) Pink.Accent else Color.White.copy(alpha = 0.07f),
        animationSpec = liquidSpring(),
        label = "chipBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Pink.OnAccent else Color.White,
        animationSpec = liquidSpring(),
        label = "chipFg",
    )
    val tick = rememberHapticTick()
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(
                1.dp,
                if (selected) Pink.AccentSoft else Color.White.copy(alpha = 0.16f),
                RoundedCornerShape(50),
            )
            .clickable {
                tick()
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/** Главная розовая кнопка «Смотреть». */
@Composable
fun PinkButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = liquidSpring(),
        label = "pinkBtn",
    )
    val tick = rememberHapticTick()
    Row(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (enabled) Brush.horizontalGradient(listOf(Pink.AccentSoft, Pink.Accent, Pink.AccentDeep))
                else Brush.horizontalGradient(listOf(Pink.Surface2, Pink.Surface2))
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                tick()
                onClick()
            }
            .padding(horizontal = 20.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = if (enabled) Pink.OnAccent else Pink.Muted,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text,
            color = if (enabled) Pink.OnAccent else Pink.Muted,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 16.sp,
        )
    }
}

/** Круглая стеклянная кнопка-иконка (назад, закладка на герое и т.п.). */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    GlassClickable(onClick = onClick, modifier = modifier.size(44.dp), shape = CircleShape) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
    }
}
