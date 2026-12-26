package com.gasan.gosakino.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series
import com.gasan.gosakino.player.PlayerScreen

private enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Главная", Icons.Filled.Home),
    SEARCH("Поиск", Icons.Filled.Search),
    SCHEDULE("Расписание", Icons.Filled.CalendarMonth),
    WATCHING("Я смотрю", Icons.Filled.Visibility),
    PROFILE("Профиль", Icons.Filled.Person),
}

private data class Playing(val series: Series, val episode: Episode)

@Composable
fun AppRoot(viewModel: GosaKinoViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()
    var tab by remember { mutableStateOf(Tab.HOME) }
    var openedSeriesId by remember { mutableStateOf<String?>(null) }
    var adminOpen by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<Playing?>(null) }
    val snackbar = remember { SnackbarHostState() }

    // Разрешение на уведомления (Android 13+), один раз при входе.
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* отказ не ломает приложение */ }
    LaunchedEffect(state.activeAccount?.id) {
        if (state.activeAccount != null && Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // Обновлять список скачанного при заходе в «Я смотрю».
    LaunchedEffect(tab) {
        if (tab == Tab.WATCHING) viewModel.refreshDownloads()
    }

    BackHandler(enabled = openedSeriesId != null && playing == null) {
        openedSeriesId = null
    }
    BackHandler(enabled = adminOpen && playing == null) {
        adminOpen = false
    }
    // Сменился аккаунт на зрителя — админ-экран закрывается сам.
    LaunchedEffect(state.isAdmin) {
        if (!state.isAdmin) adminOpen = false
    }

    when {
        state.loading -> Box(
            Modifier.fillMaxSize().background(Pink.Bg),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = Pink.Accent)
        }

        state.activeAccount == null -> LoginScreen(
            onLogin = { name, code -> viewModel.loginWithInvite(name, code) }
        )

        playing != null -> {
            val current = playing!!
            val saved = state.progress[current.episode.id]
            PlayerScreen(
                series = current.series,
                episode = current.episode,
                localFilePath = viewModel.localFilePath(current.episode.id),
                startPositionMs = if (saved?.watched == true) 0 else saved?.positionMs ?: 0,
                initialSpeed = state.playerSpeed,
                onSpeedChange = viewModel::setPlayerSpeed,
                onProgress = { pos, dur ->
                    viewModel.saveProgress(current.series.id, current.episode.id, pos, dur)
                },
                onBack = { playing = null },
            )
        }

        else -> Box(Modifier.fillMaxSize()) {
            AmbientBackground()
            val opened = state.catalog.firstOrNull { it.id == openedSeriesId }
            when {
                adminOpen && state.isAdmin -> AdminScreen(
                    state = state,
                    onBack = { adminOpen = false },
                    onServerUrlChange = viewModel::setAdminServerUrl,
                    onSave = viewModel::saveShowLayout,
                )
                opened != null -> DetailScreen(
                    series = opened,
                    state = state,
                    onBack = { openedSeriesId = null },
                    onPlay = { s, e -> playing = Playing(s, e) },
                    onToggleWatching = { viewModel.toggleWatching(opened.id) },
                    onToggleBookmark = { viewModel.toggleBookmark(opened.id) },
                    onToggleNotify = { viewModel.toggleNotify(opened.id) },
                    onRate = { value -> viewModel.rate(opened.id, value) },
                    onDownload = viewModel::download,
                    isDownloaded = { viewModel.localFilePath(it) != null },
                )
                tab == Tab.HOME -> HomeScreen(
                    state = state,
                    onOpen = { openedSeriesId = it.id },
                    onPlay = { s, e -> playing = Playing(s, e) },
                    onToggleBookmark = viewModel::toggleBookmark,
                )
                tab == Tab.SEARCH -> SearchScreen(state) { openedSeriesId = it.id }
                tab == Tab.SCHEDULE -> ScheduleScreen(state) { openedSeriesId = it.id }
                tab == Tab.WATCHING -> WatchingScreen(
                    state = state,
                    onOpen = { openedSeriesId = it.id },
                    onPlay = { s, e -> playing = Playing(s, e) },
                    onPlayDownloaded = { episodeId ->
                        val series = state.catalog.firstOrNull { s ->
                            s.episode(episodeId) != null
                        }
                        val episode = series?.episode(episodeId)
                        if (series != null && episode != null) {
                            playing = Playing(series, episode)
                        }
                    },
                    onDeleteDownload = viewModel::deleteDownload,
                    onCancelDownload = viewModel::cancelDownload,
                    onRefreshDownloads = viewModel::refreshDownloads,
                )
                tab == Tab.PROFILE -> ProfileScreen(
                    state = state,
                    onSwitchAccount = { id ->
                        state.accounts.firstOrNull { it.id == id }
                            ?.let(viewModel::switchAccount)
                    },
                    onLogout = viewModel::logout,
                    onWifiOnly = viewModel::setWifiOnly,
                    onNotifications = viewModel::setNotificationsEnabled,
                    onTestNotification = viewModel::testNewEpisodeNotification,
                    // Админ-меню только владельцу: зрителю пункта нет.
                    onOpenAdmin = if (state.isAdmin) ({ adminOpen = true }) else null,
                )
            }

            // Стеклянный снекбар над панелью вкладок.
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 104.dp, start = 16.dp, end = 16.dp),
            ) { data ->
                Snackbar(
                    containerColor = Pink.Surface2.copy(alpha = 0.72f),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(18.dp),
                ) { Text(data.visuals.message) }
            }

            // Liquid Glass pill-панель вкладок поверх контента:
            // контент прокручивается под ней и просвечивает сквозь стекло.
            if (openedSeriesId == null && !adminOpen) {
                GlassTabBar(
                    tab = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

/**
 * Плавающая полупрозрачная pill-панель:
 * Главная / Поиск / Расписание / Я смотрю / Профиль.
 * Выбранная вкладка — розовое свечение, индикатор едет пружиной,
 * иконка подпрыгивает spring-ом, тап отдаётся haptic-тиком.
 */
@Composable
private fun GlassTabBar(tab: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val tick = rememberHapticTick()
    Box(
        modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        GlassSurface(
            modifier = Modifier.fillMaxWidth().height(72.dp),
            shape = RoundedCornerShape(50),
            glow = true,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(6.dp)) {
                val itemWidth = maxWidth / Tab.entries.size
                val indicatorX by animateDpAsState(
                    targetValue = itemWidth * tab.ordinal,
                    animationSpec = liquidSpring(),
                    label = "tabIndicator",
                )
                // Светящаяся розовая пилюля под выбранной вкладкой.
                Box(
                    Modifier
                        .offset(x = indicatorX)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .shadow(
                            elevation = 18.dp,
                            shape = RoundedCornerShape(50),
                            ambientColor = Pink.Accent,
                            spotColor = Pink.Accent,
                        )
                        .clip(RoundedCornerShape(50))
                        .background(Pink.Accent.copy(alpha = 0.30f))
                )
                androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                    Tab.entries.forEach { t ->
                        val selected = tab == t
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.18f else 1f,
                            animationSpec = liquidSpring(),
                            label = "tabIcon",
                        )
                        val tint by animateColorAsState(
                            targetValue = if (selected) Pink.Accent else Color.White.copy(alpha = 0.72f),
                            animationSpec = liquidSpring(),
                            label = "tabTint",
                        )
                        Column(
                            Modifier
                                .width(itemWidth)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    if (t != tab) tick()
                                    onSelect(t)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                        ) {
                            Icon(
                                t.icon,
                                contentDescription = t.label,
                                tint = tint,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
                            )
                            Text(
                                t.label,
                                color = tint,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
