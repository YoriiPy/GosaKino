package com.gasan.gosakino.ui

import com.gasan.gosakino.data.Episode
import com.gasan.gosakino.data.Series

/** Чистая логика TV-версии без Android: проверяется юнит-тестами. */
object TvLogic {

    /** Поиск с пульта: подстрока в названии/жанрах, регистр и ё не важны. */
    fun search(catalog: List<Series>, query: String): List<Series> {
        val q = normalize(query)
        if (q.isBlank()) return catalog
        return catalog.filter { s ->
            normalize(s.title).contains(q) || s.genres.any { normalize(it).contains(q) }
        }
    }

    fun normalize(raw: String): String =
        raw.trim().lowercase().replace('ё', 'е')

    /** Все жанры каталога по алфавиту — чипы каталога. */
    fun genres(catalog: List<Series>): List<String> =
        catalog.flatMap { it.genres }.distinct().sorted()

    fun byGenre(catalog: List<Series>, genre: String?): List<Series> =
        if (genre.isNullOrBlank()) catalog
        else catalog.filter { genre in it.genres }

    /** Герой главной: новинки и онгоинги с лучшим рейтингом, максимум [limit]. */
    fun hero(catalog: List<Series>, limit: Int = 5): List<Series> =
        catalog.sortedWith(
            compareByDescending<Series> { it.isNew }
                .thenByDescending { it.isOngoing }
                .thenByDescending { it.rating }
                .thenByDescending { it.popularity }
        ).take(limit)

    /** Перемотка пультом: не уезжаем за начало и за конец (минус секунда до финала). */
    fun clampSeek(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
        val target = positionMs + deltaMs
        val max = if (durationMs > 1_000) durationMs - 1_000 else Long.MAX_VALUE
        return target.coerceIn(0L, max)
    }

    /** Следующая серия после [episode] внутри тайтла, null — была последняя. */
    fun nextEpisode(series: Series, episode: Episode): Episode? {
        val all = series.allEpisodes
        val index = all.indexOfFirst { it.id == episode.id }
        return if (index in 0 until all.lastIndex) all[index + 1] else null
    }

    /** Шаг перемотки при удержании стрелки: чем дольше держишь, тем крупнее прыжок. */
    fun seekStepMs(repeatCount: Int): Long = when {
        repeatCount < 5 -> 10_000L
        repeatCount < 15 -> 30_000L
        else -> 60_000L
    }
}
