package com.gasan.gosakino.data

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Админ-API сервера GosaKino: сохранение макета сериала одной операцией.
 *
 * POST   {base}/api/v1/admin/shows        — создать сериал с сезонами/сериями
 * PUT    {base}/api/v1/admin/shows/{id}   — обновить существующий
 *
 * Нужен Bearer-токен аккаунта владельца сервера. Сервер сам проверяет роль:
 * зрителю отвечает 403 owner_only, поэтому скрытое в приложении меню —
 * только удобство, а не защита. Токен здесь не хранится и не логируется.
 */
object AdminApi {

    /** Привести адрес сервера к базе без хвостов /api/v1 и слэшей. */
    fun normalizeBase(raw: String): String {
        var base = raw.trim().trimEnd('/')
        if (base.endsWith("/api/v1")) base = base.removeSuffix("/api/v1").trimEnd('/')
        return base
    }

    suspend fun saveShowLayout(
        serverUrl: String,
        ownerToken: String,
        existingShowId: Long?,
        layoutJson: String,
    ): String = withContext(Dispatchers.IO) {
        val base = normalizeBase(serverUrl)
        when {
            base.isBlank() -> return@withContext "Укажи адрес сервера GosaKino"
            !base.startsWith("http://") && !base.startsWith("https://") ->
                return@withContext "Адрес сервера должен начинаться с https://"
            ownerToken.isBlank() ->
                return@withContext "Введи токен владельца сервера (логин на сервере)"
        }
        val path = if (existingShowId != null) {
            "/api/v1/admin/shows/$existingShowId"
        } else {
            "/api/v1/admin/shows"
        }
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = if (existingShowId != null) "PUT" else "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer ${ownerToken.trim()}")
        }
        try {
            conn.outputStream.use { it.write(layoutJson.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) {
                val title = runCatching { JSONObject(text).optString("title") }
                    .getOrDefault("")
                "Готово: макет «$title» сохранён на сервере GosaKino"
            } else {
                val error = runCatching { JSONObject(text).optString("error") }
                    .getOrDefault("")
                when (code) {
                    401 -> "Сервер: токен не принят (401). Войди владельцем заново"
                    403 -> "Сервер: отказ, это не аккаунт владельца (403)"
                    else -> "Сервер ответил $code ${if (error.isNotBlank()) "($error)" else ""}".trim()
                }
            }
        } catch (e: Exception) {
            "Не достучался до сервера: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            conn.disconnect()
        }
    }
}
