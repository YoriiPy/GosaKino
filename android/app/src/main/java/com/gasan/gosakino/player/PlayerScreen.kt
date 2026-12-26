package com.gasan.gosakino.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.net.Uri
import android.util.Rational
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.formatTime
import com.gasan.gosakino.ui.GlassClickable
import com.gasan.gosakino.ui.GlassIconButton
import com.gasan.gosakino.ui.GlassSurface
import com.gasan.gosakino.ui.Pink
import java.io.File
import kotlinx.coroutines.delay

private data class TrackOption(
    val label: String,
    val group: Tracks.Group,
    val trackIndex: Int,
)

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Плеер Media3:
 * скорость 0.5–2x, жесты (двойной тап ±10 c, свайп слева — яркость, справа — громкость),
 * PiP, субтитры вкл/выкл, выбор озвучки и качества по трекам потока.
 * Позиция пишется в прогресс аккаунта каждые 5 секунд и при выходе.
 */
@Composable
fun PlayerScreen(
    series: Series,
    episode: Episode,
    localFilePath: String?,
    startPositionMs: Long,
    initialSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var speed by remember { mutableFloatStateOf(initialSpeed) }
    var subtitlesOn by remember { mutableStateOf(true) }
    var tracks by remember { mutableStateOf<Tracks?>(null) }
    var positionMs by remember { mutableLongStateOf(startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var gestureHint by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(true) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    val player = remember(episode.id, localFilePath) {
        ExoPlayer.Builder(context).build().apply {
            val uri = if (localFilePath != null) Uri.fromFile(File(localFilePath))
            else Uri.parse(episode.streamUrl)
            val item = MediaItem.Builder()
                .setUri(uri)
                .setMediaId(episode.id)
                .apply {
                    episode.subtitleUrl?.let { sub ->
                        setSubtitleConfigurations(
                            listOf(
                                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub))
                                    .setMimeType(MimeTypes.TEXT_VTT)
                                    .setLanguage("ru")
                                    .setLabel("Русские")
                                    .build()
                            )
                        )
                    }
                }
                .build()
            setMediaItem(item)
            setPlaybackSpeed(initialSpeed)
            prepare()
            if (startPositionMs > 5_000) seekTo(startPositionMs)
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(newTracks: Tracks) {
                tracks = newTracks
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        player.addListener(listener)
        onDispose {
            onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
            player.removeListener(listener)
            player.release()
        }
    }

    // Пауза при сворачивании, кроме режима PiP.
    DisposableEffect(lifecycleOwner, player, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                activity?.isInPictureInPictureMode != true
            ) {
                onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Периодический прогресс + обновление времени для подписи.
    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            delay(1_000)
            positionMs = player.currentPosition
            durationMs = player.duration.coerceAtLeast(0)
            ticks++
            if (ticks % 5 == 0 && player.isPlaying) {
                onProgress(positionMs, durationMs)
            }
        }
    }

    LaunchedEffect(gestureHint) {
        if (gestureHint != null) {
            delay(900)
            gestureHint = null
        }
    }

    fun enterPip() {
        val act = activity ?: return
        runCatching {
            act.enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
            )
        }
    }

    fun applySpeed(value: Float) {
        speed = value
        player.setPlaybackSpeed(value)
        onSpeedChange(value)
    }

    fun applySubtitles(on: Boolean) {
        subtitlesOn = on
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
            .build()
    }

    fun selectTrack(option: TrackOption) {
        val override = TrackSelectionOverride(option.group.mediaTrackGroup, option.trackIndex)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(override)
            .build()
    }

    val audioOptions = remember(tracks) {
        tracks?.groups.orEmpty()
            .filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { group ->
                (0 until group.length).map { i ->
                    val format = group.getTrackFormat(i)
                    val label = listOfNotNull(
                        format.label,
                        format.language?.uppercase(),
                        format.codecs,
                    ).joinToString(" · ").ifBlank { "Озвучка ${i + 1}" }
                    TrackOption(label, group, i)
                }
            }
    }
    val videoOptions = remember(tracks) {
        tracks?.groups.orEmpty()
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group ->
                (0 until group.length).map { i ->
                    val format = group.getTrackFormat(i)
                    val label = when {
                        format.height > 0 -> "${format.height}p"
                        format.width > 0 -> "${format.width}×${format.height}"
                        else -> "Качество ${i + 1}"
                    }
                    TrackOption(label, group, i)
                }
            }.distinctBy { it.label }.sortedByDescending { it.label.removeSuffix("p").toIntOrNull() ?: 0 }
    }

    val fraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(player) {
                    detectTapGestures(
                        onTap = { controlsVisible = !controlsVisible },
                        onDoubleTap = { offset ->
                            if (offset.x < size.width / 2) {
                                player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                                gestureHint = "−10 c"
                            } else {
                                player.seekTo(player.currentPosition + 10_000)
                                gestureHint = "+10 c"
                            }
                        }
                    )
                }
                .pointerInput(player, activity) {
                    var totalDy = 0f
                    detectDragGestures(
                        onDragStart = { totalDy = 0f },
                        onDrag = { change, dragAmount ->
                            // Только вертикальные свайпы по краям.
                            if (kotlin.math.abs(dragAmount.y) < kotlin.math.abs(dragAmount.x)) {
                                return@detectDragGestures
                            }
                            totalDy += dragAmount.y
                            val leftSide = change.position.x < size.width / 2
                            val steps = (totalDy / 60f).toInt()
                            if (steps != 0) {
                                totalDy = 0f
                                if (leftSide) {
                                    val act = activity ?: return@detectDragGestures
                                    val attrs = act.window.attributes
                                    val current = if (attrs.screenBrightness < 0) 0.5f
                                    else attrs.screenBrightness
                                    val next = (current - steps * 0.08f).coerceIn(0.05f, 1f)
                                    attrs.screenBrightness = next
                                    act.window.attributes = attrs
                                    gestureHint = "Яркость ${(next * 100).toInt()}%"
                                } else {
                                    val audio = context.getSystemService(AudioManager::class.java)
                                    if (audio != null) {
                                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                        val next = (cur - steps).coerceIn(0, max)
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                        gestureHint = "Громкость ${(next * 100 / max.coerceAtLeast(1))}%"
                                    }
                                }
                            }
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        // Контроллер свой, розовый стеклянный — не стандартный Media3.
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        gestureHint?.let { hint ->
            GlassSurface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(50),
                glow = true,
            ) {
                Text(
                    hint,
                    color = Pink.AccentSoft,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Верхняя стеклянная пилюля: назад, название, PiP.
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Назад",
                                tint = Color.White,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                series.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${episode.label} · ${episode.title}" +
                                    if (localFilePath != null) " · офлайн" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = Pink.AccentSoft,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        GlassIconButton(onClick = { enterPip() }) {
                            Icon(
                                Icons.Filled.PictureInPictureAlt,
                                contentDescription = "Картинка в картинке",
                                tint = Pink.Accent,
                            )
                        }
                    }
                }

                // Центр: -10 / play-pause розовая / +10.
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassIconButton(onClick = {
                        player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                        gestureHint = "−10 c"
                    }) {
                        Icon(
                            Icons.Filled.Replay10, contentDescription = "Назад 10 секунд",
                            tint = Color.White,
                        )
                    }
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Pink.Accent)
                            .clickable {
                                if (player.isPlaying) player.pause() else player.play()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Пауза" else "Смотреть",
                            tint = Pink.OnAccent,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                    GlassIconButton(onClick = {
                        player.seekTo(player.currentPosition + 10_000)
                        gestureHint = "+10 c"
                    }) {
                        Icon(
                            Icons.Filled.Forward10, contentDescription = "Вперёд 10 секунд",
                            tint = Color.White,
                        )
                    }
                }

                // Нижняя стеклянная панель: розовый ползунок, время, меню.
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    shape = RoundedCornerShape(28.dp),
                    glow = true,
                ) {
                    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                formatTime(
                                    if (dragFraction != null) {
                                        (dragFraction!! * durationMs).toLong()
                                    } else positionMs
                                ),
                                color = Pink.AccentSoft,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Slider(
                                value = dragFraction ?: fraction,
                                onValueChange = { dragFraction = it },
                                onValueChangeFinished = {
                                    dragFraction?.let { f ->
                                        if (durationMs > 0) {
                                            player.seekTo((f * durationMs).toLong())
                                        }
                                    }
                                    dragFraction = null
                                },
                                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Pink.Accent,
                                    activeTrackColor = Pink.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                ),
                            )
                            Text(
                                formatTime(durationMs),
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 12.sp,
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MenuButton(
                                label = "Скорость ${speed}x",
                                options = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                                    .map { it.toString() + "x" },
                                onSelect = { index ->
                                    applySpeed(
                                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)[index]
                                    )
                                },
                            )
                            GlassClickable(
                                onClick = { applySubtitles(!subtitlesOn) },
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    if (subtitlesOn) "Субтитры: вкл" else "Субтитры: выкл",
                                    color = if (subtitlesOn) Pink.Accent else Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                            MenuButton(
                                label = "Озвучка",
                                options = audioOptions.map { it.label }
                                    .ifEmpty { listOf("Одна дорожка") },
                                onSelect = { index ->
                                    audioOptions.getOrNull(index)?.let { selectTrack(it) }
                                },
                            )
                            MenuButton(
                                label = "Качество",
                                options = listOf("Авто") + videoOptions.map { it.label },
                                onSelect = { index ->
                                    if (index == 0) {
                                        player.trackSelectionParameters =
                                            player.trackSelectionParameters.buildUpon()
                                                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                                .build()
                                    } else {
                                        videoOptions.getOrNull(index - 1)?.let { selectTrack(it) }
                                    }
                                },
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Двойной тап ∓10 c · свайп слева — яркость · справа — громкость · тап — скрыть панели",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.55f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuButton(label: String, options: List<String>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        GlassClickable(onClick = { expanded = true }, shape = RoundedCornerShape(50)) {
            Text(
                label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        expanded = false
                        onSelect(index)
                    },
                )
            }
        }
    }
}
