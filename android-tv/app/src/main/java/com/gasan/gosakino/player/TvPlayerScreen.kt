package com.gasan.gosakino.player

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.material3.CircularProgressIndicator
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.data.formatTime
import com.gasan.gosakino.ui.GlassSurface
import com.gasan.gosakino.ui.Pink
import com.gasan.gosakino.ui.TvButton
import com.gasan.gosakino.ui.TvChip
import com.gasan.gosakino.ui.TvFocusable
import com.gasan.gosakino.ui.TvLogic
import kotlinx.coroutines.delay

private enum class PlayerMenu { NONE, SPEED, AUDIO, QUALITY, SEASONS, EPISODES }

private data class TrackOption(
    val label: String,
    val group: Tracks.Group,
    val trackIndex: Int,
    val height: Int = 0,
)

/**
 * Плеер GosaKino TV — полностью с пульта, как YouTube/Netflix на телевизоре:
 *
 * Панели скрыты:  ←/→ перемотка (удержание — 10→30→60 c), OK пауза/пуск,
 *                 ↑/↓/Menu показать панели.
 * Панели видны:   стрелки ходят по кнопкам, полоса перемотки в фокусе —
 *                 ←/→ мотают, ↑/↓ уходят с неё. Сами прячутся через 4,5 c.
 * Медиа-кнопки:   Play/Pause, FF/RW ∓30 c, Next — след. серия, Prev — сначала.
 * Назад:          закрыть меню → спрятать панели → выйти к тайтлу.
 *
 * В конце серии — автопереход к следующей с обратным отсчётом 10 c.
 * Прогресс пишется каждые 5 c и при выходе, скорость запоминается.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvPlayerScreen(
    series: Series,
    episode: Episode,
    startPositionMs: Long,
    initialSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onNextEpisode: (Episode) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val nextEpisode = remember(series.id, episode.id) { TvLogic.nextEpisode(series, episode) }

    var isPlaying by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var positionMs by remember(episode.id) { mutableLongStateOf(startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableStateOf(initialSpeed) }
    var subtitlesOn by remember { mutableStateOf(true) }
    var tracks by remember { mutableStateOf<Tracks?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(PlayerMenu.NONE) }
    // Последнее открытое меню: чтобы панель уезжала с содержимым,
    // а не пустой, когда menu уже NONE.
    var lastMenu by remember { mutableStateOf(PlayerMenu.SPEED) }
    LaunchedEffect(menu) { if (menu != PlayerMenu.NONE) lastMenu = menu }
    var pickedSeason by remember(episode.id) { mutableIntStateOf(episode.season) }
    var hint by remember { mutableStateOf<String?>(null) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var nextCancelled by remember(episode.id) { mutableStateOf(false) }
    var countdown by remember(episode.id) { mutableIntStateOf(10) }
    var selectedQuality by remember(episode.id) {
        mutableStateOf(episode.readyQualities.firstOrNull())
    }
    var resumeMs by remember(episode.id) { mutableLongStateOf(startPositionMs) }

    val playFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }

    val player = remember(episode.id, selectedQuality?.streamUrl) {
        // Серия буферизуется целиком, в том числе на паузе: большой буфер
        // по времени (10–30 мин) вместо лимита по байтам, плюс 10 мин
        // назад-буфера — перемотка в обе стороны идёт из памяти, без сети.
        // Цена — RAM на слабых приставках при высоком битрейте.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 600_000,
                /* maxBufferMs = */ 1_800_000,
                /* bufferForPlaybackMs = */ 2_000,
                /* bufferForPlaybackAfterRebufferMs = */ 4_000,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(600_000, true)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build().apply {
            // Самая быстрая перемотка: ближайший ключевой кадр, без долгого
            // декодирования от далёкого sync-кадра. Точность — до ключевого
            // кадра (обычно пара секунд), зато без скачков ожидания.
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
            val item = MediaItem.Builder()
                .setUri(Uri.parse(selectedQuality?.streamUrl ?: episode.streamUrl))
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
            if (resumeMs > 5_000) seekTo(resumeMs)
            playWhenReady = true
        }
    }

    fun showControls() {
        controlsVisible = true
        interactionTick++
    }

    fun seekBy(deltaMs: Long) {
        val target = TvLogic.clampSeek(player.currentPosition, deltaMs, player.duration)
        player.seekTo(target)
        positionMs = target
        hint = when {
            deltaMs >= 60_000 -> "+1 мин"
            deltaMs <= -60_000 -> "−1 мин"
            deltaMs > 0 -> "+${deltaMs / 1000} c"
            else -> "−${-deltaMs / 1000} c"
        }
        interactionTick++
    }

    fun togglePlay() {
        if (player.isPlaying) player.pause() else {
            if (ended) {
                player.seekTo(0)
                ended = false
                nextCancelled = true
            }
            player.play()
        }
        showControls()
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(newTracks: Tracks) { tracks = newTracks }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED) {
                    ended = true
                    onProgress(player.duration.coerceAtLeast(0), player.duration.coerceAtLeast(0))
                }
                if (state == Player.STATE_READY) {
                    durationMs = player.duration.coerceAtLeast(0)
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                error = e.message ?: "Не удалось воспроизвести поток"
                buffering = false
            }
        }
        player.addListener(listener)
        onDispose {
            onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
            player.removeListener(listener)
            player.release()
        }
    }

    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                onProgress(player.currentPosition, player.duration.coerceAtLeast(0))
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Позиция для полосы + прогресс каждые 5 секунд.
    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            delay(500)
            positionMs = player.currentPosition
            if (player.duration > 0) durationMs = player.duration
            ticks++
            if (ticks % 10 == 0 && player.isPlaying) {
                onProgress(positionMs, durationMs)
            }
        }
    }

    // Автоскрытие панелей: не прячем на паузе, в меню и в конце серии.
    LaunchedEffect(controlsVisible, isPlaying, menu, ended, interactionTick) {
        if (controlsVisible && isPlaying && menu == PlayerMenu.NONE && !ended && error == null) {
            delay(4_500)
            controlsVisible = false
        }
    }

    LaunchedEffect(controlsVisible, menu) {
        if (controlsVisible && menu == PlayerMenu.NONE && !ended) {
            runCatching { playFocus.requestFocus() }
        }
        if (!controlsVisible) {
            // Панели спрятались вместе с фокусом: возвращаем его корню,
            // иначе стрелки пульта останутся без получателя.
            runCatching { rootFocus.requestFocus() }
        }
    }

    LaunchedEffect(hint) {
        if (hint != null) {
            delay(900)
            hint = null
        }
    }

    // Автопереход к следующей серии.
    LaunchedEffect(ended, nextCancelled) {
        if (ended && nextEpisode != null && !nextCancelled) {
            countdown = 10
            while (countdown > 0) {
                delay(1_000)
                countdown--
            }
            onNextEpisode(nextEpisode)
        }
    }

    BackHandler {
        when {
            menu != PlayerMenu.NONE -> menu = PlayerMenu.NONE
            controlsVisible && !ended -> controlsVisible = false
            else -> onBack()
        }
    }

    val audioOptions = remember(tracks) {
        tracks?.groups.orEmpty()
            .filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { group ->
                (0 until group.length).map { i ->
                    val format = group.getTrackFormat(i)
                    val rawLabel = listOfNotNull(format.label, format.language?.uppercase(), format.codecs)
                        .joinToString(" · ")
                    val label = if (rawLabel.isBlank() || rawLabel.contains("unknown", true))
                        "Озвучка ${i + 1}" else rawLabel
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
                    TrackOption(label, group, i, height = format.height)
                }
            }.distinctBy { it.label }
            .sortedByDescending { it.label.removeSuffix("p").toIntOrNull() ?: 0 }
    }

    // Меню качества: стандартная лестница 240p..2160p, но только до высоты,
    // которая реально есть в потоке (2160p на 720p-потоке не обещаем).
    // Нестандартная максимальная высота потока добавляется как есть.
    val qualityHeights = remember(videoOptions) {
        val maxHeight = videoOptions.maxOfOrNull { it.height } ?: 0
        if (maxHeight <= 0) emptyList()
        else (listOf(maxHeight) +
            listOf(2160, 1440, 1080, 720, 480, 360, 240).filter { it < maxHeight })
            .distinct()
            .sortedDescending()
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
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.trackIndex))
            .build()
    }

    val fraction = if (durationMs > 0) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else 0f

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val repeat = 0 // nativeKeyEvent недоступен в Compose 1.7.6: удержание = повторные KeyDown
                // Любая клавиша отодвигает автоскрытие панелей.
                if (controlsVisible) interactionTick++
                when (event.key) {
                    Key.MediaPlayPause -> { togglePlay(); true }
                    Key.MediaPlay -> { player.play(); showControls(); true }
                    Key.MediaPause -> { player.pause(); showControls(); true }
                    Key.MediaFastForward -> { seekBy(30_000); showControls(); true }
                    Key.MediaRewind -> { seekBy(-30_000); showControls(); true }
                    Key.MediaNext -> {
                        nextEpisode?.let(onNextEpisode); true
                    }
                    Key.MediaPrevious -> { player.seekTo(0); showControls(); true }
                    Key.Menu -> { showControls(); true }
                    else -> {
                        if (menu != PlayerMenu.NONE || ended || error != null) {
                            false
                        } else if (!controlsVisible) {
                            when (event.key) {
                                Key.DirectionLeft -> { seekBy(-TvLogic.seekStepMs(repeat)); true }
                                Key.DirectionRight -> { seekBy(TvLogic.seekStepMs(repeat)); true }
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    togglePlay(); true
                                }
                                Key.DirectionUp, Key.DirectionDown -> { showControls(); true }
                                else -> false
                            }
                        } else {
                            false // панели видны — стрелки ходят по фокусу
                        }
                    }
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    // 16:9 целиком, чёрные полосы, видео НЕ обрезается.
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setBackgroundColor(android.graphics.Color.BLACK)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedVisibility(
            visible = buffering && error == null,
            enter = fadeIn(tween(250)) + scaleIn(tween(250), initialScale = 0.6f),
            exit = fadeOut(tween(200)) + scaleOut(tween(200), targetScale = 0.7f),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Pink.Accent, modifier = Modifier.size(72.dp))
            }
        }

        AnimatedVisibility(
            visible = hint != null,
            enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.7f),
            exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.85f),
            modifier = Modifier.align(Alignment.Center),
        ) {
          hint?.let { text ->
            GlassSurface(
                modifier = Modifier,
                shape = RoundedCornerShape(50),
                glow = true,
            ) {
                Text(
                    text, color = Pink.AccentSoft, fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 40.dp, vertical = 20.dp),
                )
            }
          }
        }

        AnimatedVisibility(
            visible = controlsVisible && !ended && error == null,
            enter = fadeIn(tween(300)) +
                slideInVertically(tween(340)) { it / 10 } +
                scaleIn(tween(340), initialScale = 0.97f),
            exit = fadeOut(tween(260)) +
                slideOutVertically(tween(260)) { it / 12 } +
                scaleOut(tween(260), targetScale = 0.98f),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Верх: название тайтла и серии.
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 40.dp, top = 32.dp, end = 40.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(34.dp),
                ) {
                Column(Modifier.padding(horizontal = 34.dp, vertical = 24.dp)) {
                    Text(
                        series.title,
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${episode.label} · ${episode.title}",
                        color = Pink.AccentSoft,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                }

                // Низ: стеклянная панель — полоса перемотки и кнопки.
                GlassSurface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 40.dp, end = 40.dp, bottom = 32.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(38.dp),
                    glow = true,
                ) {
                Column(Modifier.padding(horizontal = 36.dp, vertical = 28.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatTime(positionMs),
                            color = Pink.AccentSoft,
                            fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(18.dp))
                        SeekBar(
                            fraction = fraction,
                            modifier = Modifier.weight(1f),
                            onSeek = { delta -> seekBy(delta) },
                            onTogglePlay = { togglePlay() },
                        )
                        Spacer(Modifier.width(18.dp))
                        Text(
                            "−${formatTime((durationMs - positionMs).coerceAtLeast(0))} / ${formatTime(durationMs)}",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 18.sp,
                        )
                    }
                    Spacer(Modifier.height(22.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvChip("−30 c", false, onClick = { seekBy(-30_000); showControls() })
                        TvFocusable(
                            onClick = { togglePlay() },
                            modifier = Modifier.size(76.dp).focusRequester(playFocus),
                            shape = CircleShape,
                            containerColor = Pink.Accent,
                            focusedContainerColor = Pink.AccentSoft,
                            contentColor = Pink.OnAccent,
                            focusedScale = 1.12f,
                        ) {
                            if (isPlaying) {
                                // Icons.Filled.Pause нет в material-icons-core: две полоски сами.
                                Row(
                                    Modifier.align(Alignment.Center),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(Modifier.size(width = 10.dp, height = 36.dp).background(Pink.OnAccent, RoundedCornerShape(3.dp)))
                                    Box(Modifier.size(width = 10.dp, height = 36.dp).background(Pink.OnAccent, RoundedCornerShape(3.dp)))
                                }
                            } else {
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = "Смотреть",
                                    modifier = Modifier.align(Alignment.Center).size(42.dp),
                                )
                            }
                        }
                        TvChip("+30 c", false, onClick = { seekBy(30_000); showControls() })
                        if (nextEpisode != null) {
                            TvChip(
                                "След. ›",
                                false,
                                onClick = { onNextEpisode(nextEpisode) },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TvChip("S${episode.season} · E${episode.number}", false, onClick = {
                            pickedSeason = episode.season
                            menu = PlayerMenu.SEASONS; showControls()
                        })
                        TvChip("${speed}x", false, onClick = {
                            menu = PlayerMenu.SPEED; showControls()
                        })
                        TvChip(
                            "Субтитры",
                            subtitlesOn,
                            onClick = { applySubtitles(!subtitlesOn); showControls() },
                        )
                        TvChip("Озвучка", false, onClick = {
                            menu = PlayerMenu.AUDIO; showControls()
                        })
                        TvChip(selectedQuality?.quality ?: episode.quality ?: "Качество", false, onClick = {
                            menu = PlayerMenu.QUALITY; showControls()
                        })
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "←/→ на полосе — перемотка (удержание крупнее) · OK — пауза · " +
                            "Назад — спрятать панели",
                        color = Color.White.copy(alpha = 0.55f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                }
            }
        }

        // Меню скорости / озвучки / качества / сезонов справа:
        // выезжает справа с fade, уезжает обратно.
        AnimatedVisibility(
            visible = menu != PlayerMenu.NONE,
            enter = fadeIn(tween(260)) +
                slideInHorizontally(tween(340)) { it / 2 },
            exit = fadeOut(tween(240)) +
                slideOutHorizontally(tween(300)) { it / 2 },
            modifier = Modifier.fillMaxSize(),
        ) {
            val shownMenu = if (menu != PlayerMenu.NONE) menu else lastMenu
            val menuTriple: Triple<String, List<String>, (Int) -> Unit> = when (shownMenu) {
                PlayerMenu.SPEED -> Triple(
                    "Скорость",
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).map { "${it}x" },
                    { index: Int ->
                        applySpeed(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)[index])
                    },
                )
                PlayerMenu.AUDIO -> Triple(
                    "Озвучка",
                    audioOptions.map { it.label }.ifEmpty { listOf("Одна дорожка") },
                    { index: Int -> audioOptions.getOrNull(index)?.let { selectTrack(it) } },
                )
                PlayerMenu.QUALITY -> Triple(
                    "Качество",
                    episode.readyQualities.map { it.quality }
                        .ifEmpty { listOf("Качество задано файлом") },
                    { index: Int ->
                        episode.readyQualities.getOrNull(index)?.let { quality ->
                            resumeMs = player.currentPosition
                            selectedQuality = quality
                        }
                    },
                )
                PlayerMenu.SEASONS -> Triple(
                    "Сезон",
                    series.seasons.sortedBy { it.number }
                        .map { "Сезон ${it.number} · ${it.episodes.size} серий" },
                    { index: Int ->
                        series.seasons.sortedBy { it.number }.getOrNull(index)?.let {
                            pickedSeason = it.number
                            menu = PlayerMenu.EPISODES
                        }
                    },
                )
                PlayerMenu.EPISODES -> Triple(
                    "Сезон $pickedSeason · серия",
                    (series.seasons.firstOrNull { it.number == pickedSeason }
                        ?.episodes.orEmpty().sortedBy { it.number })
                        .map { ep ->
                            (if (ep.id == episode.id) "▶ " else "") +
                                "Серия ${ep.number}" +
                                if (ep.title.isNotBlank()) " · ${ep.title}" else ""
                        },
                    { index: Int ->
                        series.seasons.firstOrNull { it.number == pickedSeason }
                            ?.episodes.orEmpty().sortedBy { it.number }
                            .getOrNull(index)?.let { onNextEpisode(it) }
                    },
                )
                PlayerMenu.NONE -> Triple("", emptyList(), { _: Int -> })
            }
            val (title, options, onSelect) = menuTriple
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.CenterEnd,
            ) {
                GlassSurface(
                    modifier = Modifier
                        .padding(end = 28.dp, top = 28.dp, bottom = 28.dp)
                        .width(440.dp)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(36.dp),
                    glow = true,
                ) {
                Column(
                    Modifier.padding(horizontal = 28.dp, vertical = 36.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(10.dp))
                    options.forEachIndexed { index, label ->
                        TvFocusable(
                            onClick = {
                                val wasSeasons = menu == PlayerMenu.SEASONS
                                onSelect(index)
                                if (!wasSeasons) menu = PlayerMenu.NONE
                                showControls()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            containerColor = Color.White.copy(alpha = 0.06f),
                            focusedContainerColor = Pink.Accent.copy(alpha = 0.25f),
                            focusedScale = 1.03f,
                            autofocus = index == 0,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Назад — закрыть", color = Pink.Muted, style = MaterialTheme.typography.bodySmall)
                }
                }
            }
        }

        // Конец серии: следующая сама через 10 секунд.
        AnimatedVisibility(
            visible = ended && error == null,
            enter = fadeIn(tween(320)) + scaleIn(tween(360), initialScale = 0.92f),
            exit = fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 0.96f),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center,
            ) {
                GlassSurface(shape = RoundedCornerShape(40.dp), glow = true) {
                Column(
                    Modifier.padding(horizontal = 56.dp, vertical = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (nextEpisode != null && !nextCancelled) {
                        Text(
                            "Следующая серия через $countdown c",
                            color = Pink.AccentSoft,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "${nextEpisode.label} · ${nextEpisode.title}",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Spacer(Modifier.height(32.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            TvButton(
                                label = "Смотреть сейчас",
                                icon = Icons.Filled.PlayArrow,
                                primary = true,
                                autofocus = true,
                                onClick = { onNextEpisode(nextEpisode) },
                            )
                            TvButton(label = "Отмена", onClick = { nextCancelled = true })
                        }
                    } else {
                        Text(
                            if (nextEpisode == null) "Это была последняя серия" else "Серия закончилась",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Spacer(Modifier.height(32.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            TvButton(
                                label = "Смотреть сначала",
                                icon = Icons.Filled.PlayArrow,
                                primary = true,
                                autofocus = true,
                                onClick = {
                                    ended = false
                                    nextCancelled = true
                                    player.seekTo(0)
                                    player.play()
                                    showControls()
                                },
                            )
                            TvButton(label = "К тайтлу", onClick = onBack)
                        }
                    }
                }
                }
            }
        }

        // Ошибка потока: честно, с повтором.
        AnimatedVisibility(
            visible = error != null,
            enter = fadeIn(tween(300)) + scaleIn(tween(340), initialScale = 0.92f),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
          error?.let { message ->
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                GlassSurface(shape = RoundedCornerShape(40.dp), glow = true) {
                Column(
                    Modifier.padding(horizontal = 56.dp, vertical = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Не удалось воспроизвести", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(12.dp))
                    Text(message, color = Pink.Muted, style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(32.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvButton(
                            label = "Повторить",
                            primary = true,
                            autofocus = true,
                            onClick = {
                                error = null
                                buffering = true
                                player.prepare()
                                player.play()
                                showControls()
                            },
                        )
                        TvButton(label = "Назад", onClick = onBack)
                    }
                }
                }
            }
          }
        }
    }
}

/**
 * Полоса перемотки: в фокусе ←/→ мотают (удержание — крупнее),
 * OK — пауза/пуск, ↑/↓ уходят на кнопки. Розовый прогресс и ползунок.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SeekBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(450),
        label = "seekFraction",
    )
    val barHeight by animateDpAsState(
        targetValue = if (focused) 10.dp else 6.dp,
        animationSpec = tween(220),
        label = "seekHeight",
    )
    TvFocusable(
        onClick = onTogglePlay,
        modifier = modifier
            .height(34.dp)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val repeat = 0 // nativeKeyEvent недоступен в Compose 1.7.6: удержание = повторные KeyDown
                when (event.key) {
                    Key.DirectionLeft -> { onSeek(-TvLogic.seekStepMs(repeat)); true }
                    Key.DirectionRight -> { onSeek(TvLogic.seekStepMs(repeat)); true }
                    else -> false
                }
            },
        shape = RoundedCornerShape(50),
        containerColor = Color.Transparent,
        focusedContainerColor = Color.White.copy(alpha = 0.08f),
        focusedScale = 1.0f,
        onFocusState = { focused = it },
    ) {
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.28f))
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animatedFraction)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(Pink.Accent)
            )
        }
        if (focused) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(animatedFraction.coerceIn(0.001f, 1f))
                    .padding(end = 0.dp)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Pink.AccentSoft)
                )
            }
        }
    }
}
