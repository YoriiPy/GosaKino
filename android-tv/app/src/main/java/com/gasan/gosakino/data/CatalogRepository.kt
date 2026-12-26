package com.gasan.gosakino.data

import com.gasan.gosakino.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Каталог GosaKino.
 *
 * Если при сборке задан -PgosakinoCatalogUrl=https://... — тянем JSON оттуда
 * (свой сервер: SQLite-каталог, streamUrl ведёт на файл/прокси Telegram).
 * Если пусто, сеть упала или сервер вернул пустой список — пустой каталог:
 * UI показывает пустое состояние, никаких встроенных тайтлов нет.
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

    /** Нет сервера / ошибка сети / пустой ответ — пустой список, без подмен. */
    suspend fun load(): List<Series> {
        val url = BuildConfig.CATALOG_URL.ifBlank { "https://serverniderlands.duckdns.org:8443/gosakino/catalog.json" }
        return runCatching { fetch(url) }.getOrDefault(emptyList())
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
                                    quality = e.optString("quality").ifBlank { null },
                                    qualities = buildList {
                                        val qa = e.optJSONArray("qualities") ?: JSONArray()
                                        for (q in 0 until qa.length()) {
                                            val qo = qa.getJSONObject(q)
                                            add(EpisodeQuality(
                                                qo.optString("quality"),
                                                qo.optString("streamUrl"),
                                            ))
                                        }
                                    }.filter { it.quality.isNotBlank() && it.streamUrl.isNotBlank() },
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
