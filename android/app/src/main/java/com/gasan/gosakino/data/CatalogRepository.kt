package com.gasan.gosakino.data

import com.gasan.gosakino.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Каталог GosaKino.
 *
 * Если при сборке задан -PgosakinoCatalogUrl=https://... — тянем JSON оттуда
 * (свой сервер: SQLite-каталог, streamUrl ведёт на файл/прокси Telegram).
 * Если пусто или сеть упала — встроенный демо-каталог, приложение не пустое.
 *
 * Контракт JSON:
 * { "series": [ { "id","title","year","genres":[],"rating","description","isNew",
 *   "kind":"series|film", "isOngoing":true, "releaseWeekday":1..7,
 *   "releaseTime":"19:00", "posterHue":320, "popularity":123,
 *   "seasons":[ { "number":1, "episodes":[ { "id","number","title","durationMin",
 *      "streamUrl","downloadUrl","subtitleUrl","addedAtEpochDay" } ] } ] } ] }
 * Все новые поля необязательные: старый JSON сервера продолжит работать.
 */
class CatalogRepository {

    suspend fun load(): List<Series> {
        val url = BuildConfig.CATALOG_URL
        if (url.isNotBlank()) {
            runCatching { fetch(url) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return DemoCatalog.series
    }

    private suspend fun fetch(url: String): List<Series> = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            parse(JSONObject(text).optJSONArray("series") ?: JSONArray())
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(arr: JSONArray): List<Series> = buildList {
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            val seasons = buildList {
                val sa = s.optJSONArray("seasons") ?: JSONArray()
                for (j in 0 until sa.length()) {
                    val season = sa.getJSONObject(j)
                    val seasonNo = season.optInt("number", j + 1)
                    val episodes = buildList {
                        val ea = season.optJSONArray("episodes") ?: JSONArray()
                        for (k in 0 until ea.length()) {
                            val e = ea.getJSONObject(k)
                            add(
                                Episode(
                                    id = e.getString("id"),
                                    season = seasonNo,
                                    number = e.optInt("number", k + 1),
                                    title = e.optString("title", "Серия ${k + 1}"),
                                    durationMin = e.optInt("durationMin", 0),
                                    streamUrl = e.getString("streamUrl"),
                                    downloadUrl = e.optString("downloadUrl", e.getString("streamUrl")),
                                    subtitleUrl = e.optString("subtitleUrl").ifBlank { null },
                                    addedAtEpochDay = e.optLong("addedAtEpochDay", 0L),
                                )
                            )
                        }
                    }
                    add(Season(seasonNo, episodes))
                }
            }
            val kindRaw = s.optString("kind", s.optString("type", "series")).lowercase()
            add(
                Series(
                    id = s.getString("id"),
                    title = s.getString("title"),
                    year = s.optInt("year", 0),
                    genres = buildList {
                        val g = s.optJSONArray("genres") ?: JSONArray()
                        for (j in 0 until g.length()) add(g.getString(j))
                    },
                    rating = s.optDouble("rating", 0.0),
                    description = s.optString("description"),
                    seasons = seasons,
                    isNew = s.optBoolean("isNew", false),
                    kind = if (kindRaw == "film" || kindRaw == "movie") TitleKind.FILM
                    else TitleKind.SERIES,
                    isOngoing = s.optBoolean("isOngoing", false),
                    releaseWeekday = s.optInt("releaseWeekday", 0).takeIf { it in 1..7 },
                    releaseTime = s.optString("releaseTime").ifBlank { null },
                    posterHue = if (s.has("posterHue")) s.optDouble("posterHue").toFloat() else null,
                    popularity = s.optInt("popularity", 0),
                    posterUrl = s.optString("posterUrl", s.optString("poster_url"))
                        .ifBlank { null },
                    backdropUrl = s.optString("backdropUrl", s.optString("backdrop_url"))
                        .ifBlank { null },
                )
            )
        }
    }
}

/**
 * Демо-каталог GosaKino на открытых тестовых потоках (HLS + MP4), чтобы плеер,
 * скачивание и прогресс проверялись без своего сервера. Названия вымышленные.
 * Даты выхода серий — относительно сегодня, чтобы лента «Новые серии»
 * и расписание всегда выглядели живыми.
 */
object DemoCatalog {
    private const val HLS_MUX = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
    private const val HLS_APPLE =
        "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8"
    private const val MP4_BUNNY =
        "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4"
    private const val MP4_SINTEL =
        "https://storage.googleapis.com/exoplayer-test-media-0/sintel.mp4"

    private val today: Long get() = LocalDate.now().toEpochDay()

    /** Серии сезона: последняя вышла [lastDaysAgo] дней назад, предыдущие — неделей раньше. */
    private fun eps(
        prefix: String,
        season: Int,
        count: Int,
        stream: String,
        file: String,
        lastDaysAgo: Long = 30,
    ) = (1..count).map { n ->
        Episode(
            id = "$prefix-s${season}e$n",
            season = season,
            number = n,
            title = "Серия $n",
            durationMin = 42 + n,
            streamUrl = stream,
            downloadUrl = file,
            addedAtEpochDay = today - lastDaysAgo - (count - n) * 7L,
        )
    }

    private fun film(id: String, stream: String, file: String, daysAgo: Long) =
        listOf(
            Season(
                1,
                listOf(
                    Episode(
                        id = "$id-film", season = 1, number = 1, title = "Фильм",
                        durationMin = 104, streamUrl = stream, downloadUrl = file,
                        addedAtEpochDay = today - daysAgo,
                    )
                )
            )
        )

    val series: List<Series> = listOf(
        Series(
            id = "demo-neon", title = "Неоновый город", year = 2026,
            genres = listOf("Драма", "Триллер"), rating = 8.7,
            description = "Демо-онгоинг: проверка героя, сезонов, серий, плеера и прогресса.",
            seasons = listOf(
                Season(1, eps("neon", 1, 6, HLS_MUX, MP4_BUNNY, lastDaysAgo = 40)),
                Season(2, eps("neon", 2, 4, HLS_MUX, MP4_BUNNY, lastDaysAgo = 1)),
            ),
            isNew = true, isOngoing = true, releaseWeekday = 1, releaseTime = "19:00",
            posterHue = 315f, popularity = 980,
        ),
        Series(
            id = "demo-space", title = "Тихая орбита", year = 2026,
            genres = listOf("Фантастика"), rating = 9.0,
            description = "Демо-онгоинг: качество и субтитры выбираются в плеере по трекам потока.",
            seasons = listOf(Season(1, eps("space", 1, 6, HLS_APPLE, MP4_SINTEL, lastDaysAgo = 0))),
            isNew = true, isOngoing = true, releaseWeekday = 3, releaseTime = "20:30",
            posterHue = 255f, popularity = 1240,
        ),
        Series(
            id = "demo-north", title = "Северный ветер", year = 2025,
            genres = listOf("Приключения"), rating = 8.1,
            description = "Демо-сериал: второй поток HLS, другая озвучка в треках.",
            seasons = listOf(Season(1, eps("north", 1, 8, HLS_APPLE, MP4_SINTEL, lastDaysAgo = 2))),
            isNew = true, isOngoing = true, releaseWeekday = 5, releaseTime = "18:00",
            posterHue = 200f, popularity = 760,
        ),
        Series(
            id = "demo-night", title = "Ночная смена", year = 2024,
            genres = listOf("Детектив", "Драма"), rating = 7.9,
            description = "Демо-сериал для каталога, поиска и закладок. Три сезона.",
            seasons = listOf(
                Season(1, eps("night", 1, 5, HLS_MUX, MP4_SINTEL, lastDaysAgo = 120)),
                Season(2, eps("night", 2, 5, HLS_APPLE, MP4_BUNNY, lastDaysAgo = 80)),
                Season(3, eps("night", 3, 3, HLS_MUX, MP4_BUNNY, lastDaysAgo = 3)),
            ),
            isOngoing = true, releaseWeekday = 6, releaseTime = "21:00",
            posterHue = 275f, popularity = 890,
        ),
        Series(
            id = "demo-river", title = "Река времени", year = 2022,
            genres = listOf("Фэнтези", "Драма"), rating = 8.4,
            description = "Демо-сериал для офлайн-скачивания и лимита 5 ГБ.",
            seasons = listOf(Season(1, eps("river", 1, 7, HLS_APPLE, MP4_BUNNY, lastDaysAgo = 200))),
            posterHue = 170f, popularity = 640,
        ),
        Series(
            id = "demo-kitchen", title = "Кухня на районе", year = 2023,
            genres = listOf("Комедия"), rating = 7.4,
            description = "Демо-сериал для сетки поиска.",
            seasons = listOf(Season(1, eps("kitchen", 1, 10, HLS_MUX, MP4_BUNNY, lastDaysAgo = 90))),
            posterHue = 28f, popularity = 520,
        ),
        Series(
            id = "demo-sakura", title = "Сад сакуры", year = 2026,
            genres = listOf("Романтика", "Драма"), rating = 8.9,
            description = "Демо-онгоинг в розовых тонах GosaKino.",
            seasons = listOf(Season(1, eps("sakura", 1, 5, HLS_MUX, MP4_SINTEL, lastDaysAgo = 0))),
            isNew = true, isOngoing = true, releaseWeekday = 7, releaseTime = "17:30",
            posterHue = 330f, popularity = 1105,
        ),
        Series(
            id = "demo-film-last", title = "Последний сеанс", year = 2026,
            genres = listOf("Триллер"), rating = 8.2,
            description = "Демо-фильм: одна карточка, одна кнопка «Смотреть».",
            seasons = film("last", HLS_MUX, MP4_BUNNY, daysAgo = 1),
            isNew = true, kind = TitleKind.FILM, posterHue = 0f, popularity = 930,
        ),
        Series(
            id = "demo-film-sea", title = "Море внутри", year = 2025,
            genres = listOf("Драма"), rating = 8.6,
            description = "Демо-фильм для фильтра «Фильмы» в поиске.",
            seasons = film("sea", HLS_APPLE, MP4_SINTEL, daysAgo = 12),
            kind = TitleKind.FILM, posterHue = 215f, popularity = 705,
        ),
        Series(
            id = "demo-film-rocket", title = "Ракета на двоих", year = 2024,
            genres = listOf("Комедия", "Фантастика"), rating = 7.6,
            description = "Демо-фильм: сетка обложек с рейтингом.",
            seasons = film("rocket", HLS_MUX, MP4_BUNNY, daysAgo = 45),
            kind = TitleKind.FILM, posterHue = 45f, popularity = 410,
        ),
    )
}
