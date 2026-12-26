package com.gasan.gosakino.data

/** Тип тайтла: сериал с сезонами или фильм одной «серией». */
enum class TitleKind { SERIES, FILM }

/** Одна серия. [streamUrl] — HLS/MP4 для плеера, [downloadUrl] — прямой файл для офлайна. */
data class EpisodeQuality(val quality: String, val streamUrl: String)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val durationMin: Int,
    val streamUrl: String,
    val downloadUrl: String = streamUrl,
    val subtitleUrl: String? = null,
    /** День выхода (epoch day) — для ленты «Новые серии». 0 = неизвестно. */
    val addedAtEpochDay: Long = 0L,
    val quality: String? = null,
    val qualities: List<EpisodeQuality> = emptyList(),
) {
    val label: String get() = "S${season} E$number"
    val readyQualities: List<EpisodeQuality> get() =
        qualities.ifEmpty { quality?.let { listOf(EpisodeQuality(it, streamUrl)) } ?: emptyList() }
}

data class Season(val number: Int, val episodes: List<Episode>)

data class Series(
    val id: String,
    val title: String,
    val year: Int,
    val genres: List<String>,
    val rating: Double,
    val description: String,
    val seasons: List<Season>,
    val isNew: Boolean = false,
    val kind: TitleKind = TitleKind.SERIES,
    /** Онгоинг: серии ещё выходят по расписанию. */
    val isOngoing: Boolean = false,
    /** День выхода новой серии: 1 = понедельник … 7 = воскресенье, null = нет расписания. */
    val releaseWeekday: Int? = null,
    /** Время выхода, например "19:00". */
    val releaseTime: String? = null,
    /** Оттенок постера 0..360; null = выводим из id. */
    val posterHue: Float? = null,
    /** Популярность для раздела «Популярное» (больше — выше). */
    val popularity: Int = 0,
    /** Обложка и широкий фон с сервера (админ-макет); null = градиент. */
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
) {
    val allEpisodes: List<Episode> get() = seasons.flatMap { it.episodes }
    val episodeCount: Int get() = allEpisodes.size
    val isFilm: Boolean get() = kind == TitleKind.FILM
    fun episode(id: String): Episode? = allEpisodes.firstOrNull { it.id == id }

    /** Последняя вышедшая серия (для онгоингов и ленты новых серий). */
    val latestEpisode: Episode? get() = allEpisodes.maxByOrNull { it.addedAtEpochDay }
}

/** Локальная правка названия/описания владельцем на этом устройстве. */
data class SeriesOverride(val title: String, val description: String)

/** Роль аккаунта GosaKino. Админ-меню — только [OWNER] (владелец). */
enum class AccountRole { OWNER, VIEWER }

/**
 * Локальный аккаунт. Прогресс и библиотека хранятся отдельно на каждый [id].
 * Первый аккаунт на устройстве — владелец, остальные по приглашению — зрители.
 * Это только показ/скрытие меню: сервер на каждой записи заново проверяет
 * роль по своему токену и зрителю отвечает 403.
 */
data class Account(
    val id: String,
    val name: String,
    val inviteCode: String,
    val role: AccountRole = AccountRole.VIEWER,
    val email: String? = null,
    val passwordSalt: String? = null,
    val passwordHash: String? = null,
    val emailVerified: Boolean = false,
) {
    val isOwner: Boolean get() = role == AccountRole.OWNER
    val isAdmin: Boolean get() = isOwner
    val isRegistered: Boolean get() = email != null && passwordHash != null
}

/** Позиция просмотра одной серии внутри аккаунта. */
data class Progress(
    val seriesId: String,
    val episodeId: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
) {
    val fraction: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val watched: Boolean get() = fraction >= 0.92f
}

data class DownloadedEpisode(
    val episodeId: String,
    val seriesTitle: String,
    val episodeLabel: String,
    val filePath: String,
    val sizeBytes: Long,
)

object Limits {
    /** Жёсткий потолок офлайна: 5 ГБ на всё приложение. */
    const val OFFLINE_LIMIT_BYTES: Long = 5L * 1024 * 1024 * 1024
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f ГБ".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.0f МБ".format(bytes / 1024.0 / 1024)
    bytes >= 1024L -> "%.0f КБ".format(bytes / 1024.0)
    else -> "$bytes Б"
}

fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Короткие дни недели: 1 = Пн … 7 = Вс. */
val WEEKDAY_SHORT = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
val WEEKDAY_FULL = listOf(
    "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"
)
