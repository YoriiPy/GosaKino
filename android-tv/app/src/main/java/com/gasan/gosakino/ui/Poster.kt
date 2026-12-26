package com.gasan.gosakino.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.gasan.gosakino.data.Series
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Лёгкий загрузчик обложек без Coil/Glide: LruCache на 1/8 кучи,
 * даунсемпл под размер карточки, сеть только когда сервер отдал URL.
 * На слабой приставке это заметно легче полноценной image-библиотеки.
 */
private object PosterCache {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8 / 1024).toInt().coerceAtLeast(4 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(url: String): Bitmap? = cache.get(url)
    fun put(url: String, bitmap: Bitmap) = cache.put(url, bitmap)
}

private suspend fun loadBitmap(url: String, reqWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
    PosterCache.get(url)?.let { return@withContext it }
    runCatching {
        // Первый проход — только размеры, чтобы не декодировать 4K в карточку 300px.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(url).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= reqWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = open(url).use { BitmapFactory.decodeStream(it, null, opts) }
        bitmap?.also { PosterCache.put(url, it) }
    }.getOrNull()
}

private fun open(url: String) =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8_000
        readTimeout = 10_000
    }.inputStream

@Composable
private fun rememberPoster(url: String?, reqWidth: Int): Bitmap? {
    var bitmap by remember(url) { mutableStateOf(url?.let { PosterCache.get(it) }) }
    LaunchedEffect(url) {
        if (url != null && bitmap == null) bitmap = loadBitmap(url, reqWidth)
    }
    return bitmap
}

fun posterHue(series: Series): Float =
    series.posterHue ?: ((series.id.hashCode() and 0xFFFF) / 65535f * 360f)

/**
 * Арт тайтла: настоящая обложка/фон с сервера, если есть;
 * иначе фирменный градиент с кольцами и буквой (как на телефоне).
 * [wide] — 16:9 фон героя и карточек главной, иначе постер 2:3 каталога.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PosterArt(
    series: Series,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    showTitle: Boolean = false,
    cornerDp: Int = 16,
) {
    val hue = posterHue(series)
    val top = Color.hsv(hue, 0.55f, 0.62f)
    val mid = Color.hsv((hue + 40f) % 360f, 0.65f, 0.34f)
    val bottom = Color.hsv((hue + 80f) % 360f, 0.70f, 0.10f)
    val url = if (wide) series.backdropUrl ?: series.posterUrl
    else series.posterUrl ?: series.backdropUrl
    val bitmap = rememberPoster(url, if (wide) 960 else 480)

    Box(
        modifier
            .clip(RoundedCornerShape(cornerDp.dp))
            .background(Brush.linearGradient(listOf(top, mid, bottom)))
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width * 0.82f
                val cy = size.height * 0.20f
                listOf(0.55f, 0.38f, 0.22f).forEachIndexed { i, r ->
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f - i * 0.04f),
                        radius = size.minDimension * r,
                        center = Offset(cx, cy),
                        style = Stroke(width = 3f),
                    )
                }
                drawCircle(
                    color = Pink.Accent.copy(alpha = 0.35f),
                    radius = size.minDimension * 0.10f,
                    center = Offset(size.width * 0.18f, size.height * 0.78f),
                )
            }
            Text(
                series.title.take(1).uppercase(),
                color = Color.White.copy(alpha = 0.20f),
                fontSize = if (wide) 120.sp else 96.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 10.dp),
            )
        }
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
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier
                    .padding(10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Pink.Accent)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        if (showTitle) {
            Text(
                series.title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            )
        }
    }
}
