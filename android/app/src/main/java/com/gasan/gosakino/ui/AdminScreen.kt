package com.gasan.gosakino.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gasan.gosakino.data.Series
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ---------- Черновик макета сериала (админ) ----------

private class EpisodeDraft(
    number: Int,
    title: String = "",
    durationMin: Int = 0,
    sourceUrl: String = "",
    fileId: String = "",
    quality: String = "",
    voice: String = "",
) {
    var number by mutableStateOf(number.toString())
    var title by mutableStateOf(title)
    var durationMin by mutableStateOf(if (durationMin > 0) durationMin.toString() else "")
    var sourceUrl by mutableStateOf(sourceUrl)
    var fileId by mutableStateOf(fileId)
    var quality by mutableStateOf(quality)
    var voice by mutableStateOf(voice)
}

private class SeasonDraft(number: Int, title: String = "") {
    var number by mutableStateOf(number.toString())
    var title by mutableStateOf(title)
    val episodes = mutableStateListOf<EpisodeDraft>()
}

/**
 * Админ-меню GosaKino. Видно и открывается только владельцу аккаунта
 * ([UiState.isAdmin]); зрителю сюда хода нет, а сервер на записи всё равно
 * проверяет роль по токену и отвечает 403.
 *
 * Макет сериала: название, описание, превью обложки и фона, год/рейтинг/
 * жанры, сезоны и эпизоды (у эпизода ссылка или Telegram file_id).
 * Сохранение — одной операцией на сервер: POST/PUT /api/v1/admin/shows.
 */
@Composable
fun AdminScreen(
    state: UiState,
    onBack: () -> Unit,
    onServerUrlChange: (String) -> Unit,
    onSave: (
        serverUrl: String,
        ownerToken: String,
        existingShowId: Long?,
        layoutJson: String,
        onResult: (String) -> Unit,
    ) -> Unit,
) {
    if (!state.isAdmin) {
        Column(
            Modifier.fillMaxSize().background(Pink.Bg).padding(20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Админ-меню GosaKino", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(10.dp))
            Text(
                "Отказ: этот экран только для владельца аккаунта. " +
                    "Твой аккаунт — зритель.",
                color = Pink.Muted,
            )
            Spacer(Modifier.height(18.dp))
            OutlinedButton(onClick = onBack) { Text("Назад") }
        }
        return
    }

    var existingShowId by remember { mutableStateOf<Long?>(null) }
    var title by remember { mutableStateOf("") }
    var originalTitle by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var posterUrl by remember { mutableStateOf("") }
    var backdropUrl by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var rating by remember { mutableStateOf("") }
    var genres by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("series") }
    var status by remember { mutableStateOf("ongoing") }
    val seasons = remember {
        mutableStateListOf(SeasonDraft(1).apply { episodes.add(EpisodeDraft(1)) })
    }
    var serverUrl by remember(state.adminServerUrl) { mutableStateOf(state.adminServerUrl) }
    var ownerToken by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    fun loadSeries(series: Series) {
        existingShowId = series.id.toLongOrNull()
        title = series.title
        originalTitle = ""
        description = series.description
        posterUrl = series.posterUrl ?: ""
        backdropUrl = series.backdropUrl ?: ""
        year = if (series.year > 0) series.year.toString() else ""
        rating = if (series.rating > 0) series.rating.toString() else ""
        genres = series.genres.joinToString(", ")
        kind = if (series.isFilm) "film" else "series"
        status = if (series.isOngoing) "ongoing" else "completed"
        seasons.clear()
        series.seasons.forEach { season ->
            val draft = SeasonDraft(season.number)
            season.episodes.forEach { ep ->
                // Стрим-прокси сервера не кладём обратно как источник:
                // file_id/ссылку владелец добавляет сам или через бота.
                val source = ep.streamUrl.takeUnless { it.contains("/api/v1/stream/") } ?: ""
                draft.episodes.add(
                    EpisodeDraft(ep.number, ep.title, ep.durationMin, sourceUrl = source)
                )
            }
            seasons.add(draft)
        }
        if (seasons.isEmpty()) {
            seasons.add(SeasonDraft(1).apply { episodes.add(EpisodeDraft(1)) })
        }
        result = if (existingShowId != null) {
            "Редактируем «${series.title}» (id $existingShowId на сервере)"
        } else {
            "«${series.title}» подгружен как черновик: сохранится новым сериалом"
        }
    }

    fun newSeries() {
        existingShowId = null
        title = ""; originalTitle = ""; description = ""
        posterUrl = ""; backdropUrl = ""; year = ""; rating = ""; genres = ""
        kind = "series"; status = "ongoing"
        seasons.clear()
        seasons.add(SeasonDraft(1).apply { episodes.add(EpisodeDraft(1)) })
        result = null
    }

    fun layoutJson(): String {
        val root = JSONObject()
        root.put("title", title.trim())
        root.put("original_title", originalTitle.trim())
        root.put("description", description.trim())
        root.put("poster_url", posterUrl.trim())
        root.put("backdrop_url", backdropUrl.trim())
        root.put("year", year.toIntOrNull() ?: 0)
        root.put("rating", rating.replace(',', '.').toDoubleOrNull() ?: 0.0)
        root.put(
            "genres",
            JSONArray(genres.split(',').map { it.trim() }.filter { it.isNotEmpty() }),
        )
        root.put("kind", kind)
        root.put("status", status)
        val seasonsArr = JSONArray()
        seasons.forEach { season ->
            val s = JSONObject()
            s.put("season_number", season.number.toIntOrNull() ?: 1)
            s.put("title", season.title.trim())
            val epsArr = JSONArray()
            season.episodes.forEach { ep ->
                val e = JSONObject()
                e.put("episode_number", ep.number.toIntOrNull() ?: 1)
                e.put("title", ep.title.trim())
                e.put("duration_min", ep.durationMin.toIntOrNull() ?: 0)
                if (ep.sourceUrl.isNotBlank()) e.put("source_url", ep.sourceUrl.trim())
                if (ep.fileId.isNotBlank()) e.put("telegram_file_id", ep.fileId.trim())
                if (ep.quality.isNotBlank()) e.put("quality", ep.quality.trim())
                if (ep.voice.isNotBlank()) e.put("voice", ep.voice.trim())
                epsArr.put(e)
            }
            s.put("episodes", epsArr)
            seasonsArr.put(s)
        }
        root.put("seasons", seasonsArr)
        return root.toString()
    }

    Column(
        Modifier.fillMaxSize().background(Pink.Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Назад",
                    tint = Color.White,
                )
            }
            Column {
                Text("Админ GosaKino", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Владелец: ${state.activeAccount?.name ?: ""} · макет сериала",
                    color = Pink.Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(14.dp))

        // Выбор существующего сериала в черновик или новый.
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AdminChip("＋ Новый сериал", selected = existingShowId == null && title.isEmpty()) {
                newSeries()
            }
            state.catalog.forEach { series ->
                AdminChip(series.title, selected = existingShowId?.toString() == series.id) {
                    loadSeries(series)
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        // ---- Превью макета: обложка, фон, описание, сезоны ----
        AdminPreview(
            title = title.ifBlank { "Название сериала" },
            description = description,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            year = year,
            rating = rating,
            genres = genres,
            seasons = seasons,
        )
        Spacer(Modifier.height(20.dp))

        Text("Сериал", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        AdminField("Название", title, { title = it })
        AdminField("Оригинальное название", originalTitle, { originalTitle = it })
        AdminField(
            "Описание сериала", description, { description = it },
            multiline = true, placeholder = "О чём сериал, для страницы и превью",
        )
        AdminField(
            "Обложка (poster_url)", posterUrl, { posterUrl = it },
            placeholder = "https://…/poster.jpg — превью сверху обновится",
        )
        AdminField(
            "Фон (backdrop_url)", backdropUrl, { backdropUrl = it },
            placeholder = "https://…/backdrop.jpg",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                AdminField("Год", year, { year = it }, numeric = true)
            }
            Box(Modifier.weight(1f)) {
                AdminField("Рейтинг", rating, { rating = it }, numeric = true)
            }
        }
        AdminField("Жанры через запятую", genres, { genres = it }, placeholder = "Драма, Триллер")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdminChip("Сериал", selected = kind == "series") { kind = "series" }
            AdminChip("Фильм", selected = kind == "film") { kind = "film" }
            AdminChip("Онгоинг", selected = status == "ongoing") { status = "ongoing" }
            AdminChip("Завершён", selected = status == "completed") { status = "completed" }
        }
        Spacer(Modifier.height(22.dp))

        // ---- Сезоны и эпизоды ----
        Text("Сезоны и эпизоды", style = MaterialTheme.typography.titleLarge)
        Text(
            "У эпизода ссылка на файл или Telegram file_id. " +
                "Серии удобнее закидывать через бота — подсказка ниже.",
            color = Pink.Muted,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(10.dp))
        seasons.forEach { season ->
            GlassSurface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                shape = RoundedCornerShape(22.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(92.dp)) {
                            AdminField("Сезон №", season.number, { season.number = it }, numeric = true)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.weight(1f)) {
                            AdminField("Название сезона", season.title, { season.title = it })
                        }
                        IconButton(onClick = { seasons.remove(season) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить сезон", tint = Pink.Error)
                        }
                    }
                    season.episodes.forEach { ep ->
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(82.dp)) {
                                AdminField("Сер. №", ep.number, { ep.number = it }, numeric = true)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.weight(1f)) {
                                AdminField("Название серии", ep.title, { ep.title = it })
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.width(82.dp)) {
                                AdminField("Мин", ep.durationMin, { ep.durationMin = it }, numeric = true)
                            }
                            IconButton(onClick = { season.episodes.remove(ep) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Удалить серию", tint = Pink.Error)
                            }
                        }
                        AdminField(
                            "Ссылка на серию (source_url)", ep.sourceUrl, { ep.sourceUrl = it },
                            placeholder = "https://…/s01e01.mp4",
                        )
                        AdminField(
                            "Telegram file_id", ep.fileId, { ep.fileId = it },
                            placeholder = "если серия уже в Telegram",
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) {
                                AdminField("Качество", ep.quality, { ep.quality = it }, placeholder = "1080p")
                            }
                            Box(Modifier.weight(1f)) {
                                AdminField("Озвучка", ep.voice, { ep.voice = it }, placeholder = "дубляж")
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = {
                        val next = (season.episodes.maxOfOrNull {
                            it.number.toIntOrNull() ?: 0
                        } ?: 0) + 1
                        season.episodes.add(EpisodeDraft(next))
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text("Эпизод")
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                val next = (seasons.maxOfOrNull { it.number.toIntOrNull() ?: 0 } ?: 0) + 1
                seasons.add(SeasonDraft(next).apply { episodes.add(EpisodeDraft(1)) })
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Text("Добавить сезон")
        }
        Spacer(Modifier.height(22.dp))

        // ---- Сервер и сохранение ----
        Text("Сервер GosaKino", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        AdminField(
            "Адрес сервера", serverUrl,
            { serverUrl = it; onServerUrlChange(it) },
            placeholder = "https://твой-сервер",
        )
        AdminField(
            "Токен владельца сервера", ownerToken, { ownerToken = it },
            placeholder = "Bearer-токен после логина владельцем, не хранится",
            password = true,
        )
        Button(
            onClick = {
                if (title.isBlank()) {
                    result = "Название сериала пустое"
                    return@Button
                }
                saving = true
                result = null
                onSave(serverUrl, ownerToken, existingShowId, layoutJson()) { text ->
                    saving = false
                    result = text
                }
            },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Pink.Accent,
                contentColor = Pink.OnAccent,
            ),
        ) {
            Text(
                if (saving) "Сохраняю…" else "Сохранить макет на сервер",
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = {
                clipboard.setText(AnnotatedString(layoutJson()))
                result = "JSON макета скопирован"
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Скопировать JSON макета") }
        result?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = Pink.AccentSoft, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(22.dp))

        // ---- Telegram-бот ----
        GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("Серии через Telegram-бота", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "• Файл: пришли боту видео с подписью «Название S01E01» — " +
                        "в каталог ляжет file_id, видео останется в Telegram.\n" +
                        "• Ссылка: «Название S01E01 https://…» одним сообщением " +
                        "или /add Название S01E01 https://…\n" +
                        "• Принимает только твой admin Telegram ID " +
                        "(SERII_TELEGRAM_ADMIN_ID на сервере). Остальным — отказ, " +
                        "в каталог ничего не попадает.\n" +
                        "• В боте: /admin — эта же подсказка.",
                    color = Pink.Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun AdminPreview(
    title: String,
    description: String,
    posterUrl: String,
    backdropUrl: String,
    year: String,
    rating: String,
    genres: String,
    seasons: List<SeasonDraft>,
) {
    val backdrop = rememberRemoteBitmap(backdropUrl.ifBlank { posterUrl })
    val poster = rememberRemoteBitmap(posterUrl)
    val episodeCount = seasons.sumOf { it.episodes.size }
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), glow = true) {
        Column {
            Box(Modifier.fillMaxWidth().height(150.dp)) {
                if (backdrop != null) {
                    Image(
                        bitmap = backdrop.asImageBitmap(),
                        contentDescription = "Превью фона",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                listOf(Pink.AccentDeep, Pink.Surface2, Color.Black)
                            )
                        )
                    )
                }
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0.35f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.85f),
                        )
                    )
                )
                Text(
                    "ПРЕВЬЮ МАКЕТА",
                    color = Pink.AccentSoft,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Row(Modifier.padding(16.dp)) {
                Box(
                    Modifier.width(96.dp).aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(listOf(Pink.Accent, Pink.AccentDeep, Color.Black))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (poster != null) {
                        Image(
                            bitmap = poster.asImageBitmap(),
                            contentDescription = "Превью обложки",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text(
                            title.take(1).uppercase(),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 44.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                    val meta = listOfNotNull(
                        year.takeIf { it.isNotBlank() },
                        rating.takeIf { it.isNotBlank() }?.let { "★ $it" },
                        "${seasons.size} сез. · $episodeCount сер.",
                    ).joinToString(" · ")
                    Text(meta, color = Pink.AccentSoft, style = MaterialTheme.typography.bodySmall)
                    if (genres.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            genres.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                                .forEach { genre -> AdminChip(genre, selected = false) {} }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        description.ifBlank { "Описание сериала появится здесь." },
                        color = Pink.Muted,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 5,
                    )
                }
            }
            if (seasons.isNotEmpty()) {
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                    seasons.forEach { season ->
                        Text(
                            "Сезон ${season.number}" +
                                if (season.title.isNotBlank()) " · ${season.title}" else "",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        season.episodes.take(4).forEach { ep ->
                            Text(
                                "S${season.number} E${ep.number} " +
                                    ep.title.ifBlank { "Серия ${ep.number}" } +
                                    when {
                                        ep.fileId.isNotBlank() -> " · file_id"
                                        ep.sourceUrl.isNotBlank() -> " · ссылка"
                                        else -> " · без источника"
                                    },
                                color = Pink.Muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (season.episodes.size > 4) {
                            Text(
                                "…ещё ${season.episodes.size - 4}",
                                color = Pink.Muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Картинка обложки/фона по URL для превью; ошибка сети = градиент. */
@Composable
private fun rememberRemoteBitmap(url: String): Bitmap? {
    val trimmed = url.trim()
    val state = produceState<Bitmap?>(initialValue = null, trimmed) {
        value = if (trimmed.startsWith("http")) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(trimmed).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8_000
                        readTimeout = 8_000
                    }
                    try {
                        conn.inputStream.use { BitmapFactory.decodeStream(it) }
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull()
            }
        } else {
            null
        }
    }
    return state.value
}

@Composable
private fun AdminChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Pink.Accent else Pink.Surface2)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text,
            color = if (selected) Pink.OnAccent else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun AdminField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    multiline: Boolean = false,
    numeric: Boolean = false,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder.isNotEmpty()) {
            { Text(placeholder, color = Pink.Muted) }
        } else {
            null
        },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Pink.Accent,
            unfocusedBorderColor = Pink.Outline,
            focusedLabelColor = Pink.AccentSoft,
            unfocusedLabelColor = Pink.Muted,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            cursorColor = Pink.Accent,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
    )
}
