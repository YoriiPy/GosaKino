package com.gasan.gosakino.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore by preferencesDataStore(name = "gosakino")

/**
 * Локальное хранилище GosaKino на DataStore.
 * Всё пользовательское ключено аккаунтом (acc:<id>:…), поэтому аккаунты
 * не видят прогресс, закладки и оценки друг друга:
 *  - progress   — позиция по сериям
 *  - watching   — «Я смотрю»
 *  - bookmarks  — «В закладки»
 *  - ratings    — своя оценка 1..10
 *  - notify     — «Уведомлять о новых сериях»
 */
class Store(private val context: Context) {

    private object Keys {
        val accounts = stringPreferencesKey("accounts_json")
        val activeAccount = stringPreferencesKey("active_account_id")
        val wifiOnly = booleanPreferencesKey("download_wifi_only")
        val notifications = booleanPreferencesKey("notifications_enabled")
        val speed = stringPreferencesKey("player_speed")
        val adminServerUrl = stringPreferencesKey("admin_server_url")
        val loggedIn = booleanPreferencesKey("logged_in")
        val emailCodeHash = stringPreferencesKey("email_code_hash")
        val emailCodeExpiry = stringPreferencesKey("email_code_expiry")
        val seriesOverrides = stringPreferencesKey("series_overrides_json")
        fun progress(accId: String) = stringPreferencesKey("acc:$accId:progress_json")
        fun watching(accId: String) = stringSetPreferencesKey("acc:$accId:watching")
        fun bookmarks(accId: String) = stringSetPreferencesKey("acc:$accId:bookmarks")
        fun ratings(accId: String) = stringPreferencesKey("acc:$accId:ratings_json")
        fun notify(accId: String) = stringSetPreferencesKey("acc:$accId:notify")
    }

    val accounts: Flow<List<Account>> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.accounts] ?: return@map emptyList()
        runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    // Миграция старых аккаунтов без роли: первый — владелец.
                    val role = when (o.optString("role")) {
                        "owner" -> AccountRole.OWNER
                        "viewer" -> AccountRole.VIEWER
                        else -> if (i == 0) AccountRole.OWNER else AccountRole.VIEWER
                    }
                    add(
                        Account(
                            o.getString("id"), o.getString("name"),
                            o.optString("invite"), role,
                            email = o.optString("email").ifBlank { null },
                            passwordSalt = o.optString("salt").ifBlank { null },
                            passwordHash = o.optString("hash").ifBlank { null },
                            emailVerified = o.optBoolean("verified"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    val activeAccountId: Flow<String?> = context.dataStore.data.map { it[Keys.activeAccount] }
    val wifiOnly: Flow<Boolean> = context.dataStore.data.map { it[Keys.wifiOnly] ?: true }
    val notificationsEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.notifications] ?: true }
    val playerSpeed: Flow<Float> =
        context.dataStore.data.map { it[Keys.speed]?.toFloatOrNull() ?: 1f }

    /** База сервера GosaKino для админ-меню (без токена: токен не храним). */
    val adminServerUrl: Flow<String> =
        context.dataStore.data.map { it[Keys.adminServerUrl] ?: "" }
    val loggedIn: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.loggedIn] ?: false }

    /**
     * Локальные правки владельца (название/описание) поверх каталога сервера.
     * На сервер они сами не уезжают: отправка — через Admin API, когда он
     * появится; до тех пор правка живёт только на этом телевизоре.
     */
    val seriesOverrides: Flow<Map<String, SeriesOverride>> =
        context.dataStore.data.map { prefs ->
            val raw = prefs[Keys.seriesOverrides] ?: return@map emptyMap()
            runCatching {
                val obj = JSONObject(raw)
                buildMap {
                    obj.keys().forEach { seriesId ->
                        val o = obj.getJSONObject(seriesId)
                        put(
                            seriesId,
                            SeriesOverride(
                                title = o.optString("title"),
                                description = o.optString("description"),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyMap())
        }

    fun progress(accId: String): Flow<Map<String, Progress>> =
        context.dataStore.data.map { prefs ->
            val raw = prefs[Keys.progress(accId)] ?: return@map emptyMap()
            runCatching {
                val obj = JSONObject(raw)
                buildMap {
                    obj.keys().forEach { episodeId ->
                        val o = obj.getJSONObject(episodeId)
                        put(
                            episodeId,
                            Progress(
                                seriesId = o.getString("seriesId"),
                                episodeId = episodeId,
                                positionMs = o.optLong("positionMs"),
                                durationMs = o.optLong("durationMs"),
                                updatedAtMs = o.optLong("updatedAtMs"),
                            )
                        )
                    }
                }
            }.getOrDefault(emptyMap())
        }

    fun watching(accId: String): Flow<Set<String>> =
        context.dataStore.data.map { it[Keys.watching(accId)] ?: emptySet() }

    fun bookmarks(accId: String): Flow<Set<String>> =
        context.dataStore.data.map { it[Keys.bookmarks(accId)] ?: emptySet() }

    fun notifySet(accId: String): Flow<Set<String>> =
        context.dataStore.data.map { it[Keys.notify(accId)] ?: emptySet() }

    fun ratings(accId: String): Flow<Map<String, Int>> =
        context.dataStore.data.map { prefs ->
            val raw = prefs[Keys.ratings(accId)] ?: return@map emptyMap()
            runCatching {
                val obj = JSONObject(raw)
                buildMap {
                    obj.keys().forEach { seriesId ->
                        put(seriesId, obj.optInt(seriesId).coerceIn(1, 10))
                    }
                }
            }.getOrDefault(emptyMap())
        }

    suspend fun saveAccounts(accounts: List<Account>, activeId: String?) {
        val arr = JSONArray()
        accounts.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name)
                    .put("invite", it.inviteCode)
                    .put("role", if (it.isOwner) "owner" else "viewer")
                    .put("email", it.email ?: "")
                    .put("salt", it.passwordSalt ?: "")
                    .put("hash", it.passwordHash ?: "")
                    .put("verified", it.emailVerified)
            )
        }
        context.dataStore.edit { prefs ->
            prefs[Keys.accounts] = arr.toString()
            if (activeId == null) prefs.remove(Keys.activeAccount)
            else prefs[Keys.activeAccount] = activeId
        }
    }

    suspend fun setActiveAccount(id: String?) {
        context.dataStore.edit { prefs ->
            if (id == null) prefs.remove(Keys.activeAccount) else prefs[Keys.activeAccount] = id
        }
    }

    suspend fun saveProgress(accId: String, all: Map<String, Progress>) {
        val obj = JSONObject()
        all.values.forEach { p ->
            obj.put(
                p.episodeId,
                JSONObject()
                    .put("seriesId", p.seriesId)
                    .put("positionMs", p.positionMs)
                    .put("durationMs", p.durationMs)
                    .put("updatedAtMs", p.updatedAtMs)
            )
        }
        context.dataStore.edit { it[Keys.progress(accId)] = obj.toString() }
    }

    suspend fun saveWatching(accId: String, ids: Set<String>) {
        context.dataStore.edit { it[Keys.watching(accId)] = ids }
    }

    suspend fun saveBookmarks(accId: String, ids: Set<String>) {
        context.dataStore.edit { it[Keys.bookmarks(accId)] = ids }
    }

    suspend fun saveNotifySet(accId: String, ids: Set<String>) {
        context.dataStore.edit { it[Keys.notify(accId)] = ids }
    }

    suspend fun saveRatings(accId: String, ratings: Map<String, Int>) {
        val obj = JSONObject()
        ratings.forEach { (seriesId, value) -> obj.put(seriesId, value.coerceIn(1, 10)) }
        context.dataStore.edit { it[Keys.ratings(accId)] = obj.toString() }
    }

    suspend fun setWifiOnly(value: Boolean) =
        context.dataStore.edit { it[Keys.wifiOnly] = value }

    suspend fun setNotificationsEnabled(value: Boolean) =
        context.dataStore.edit { it[Keys.notifications] = value }

    suspend fun setPlayerSpeed(value: Float) =
        context.dataStore.edit { it[Keys.speed] = value.toString() }

    suspend fun setAdminServerUrl(value: String) =
        context.dataStore.edit { it[Keys.adminServerUrl] = value.trim() }

    suspend fun setLoggedIn(value: Boolean) =
        context.dataStore.edit { it[Keys.loggedIn] = value }

    suspend fun saveSeriesOverride(seriesId: String, title: String, description: String) {
        context.dataStore.edit { prefs ->
            val obj = runCatching {
                JSONObject(prefs[Keys.seriesOverrides] ?: "{}")
            }.getOrDefault(JSONObject())
            obj.put(
                seriesId,
                JSONObject().put("title", title).put("description", description),
            )
            prefs[Keys.seriesOverrides] = obj.toString()
        }
    }

    suspend fun saveEmailCode(hash: String, expiryMs: Long) =
        context.dataStore.edit {
            it[Keys.emailCodeHash] = hash
            it[Keys.emailCodeExpiry] = expiryMs.toString()
        }
}

/**
 * Проверка кода приглашения GosaKino.
 * Формат: GOSAKINO-XXXXXX (буквы/цифры). Здесь только проверка формата:
 * реальная проверка кода — на своём сервере/у бота, запросом к API.
 */
object Invite {
    private val pattern = Regex("^GOSAKINO-[A-Z0-9]{4,12}$")
    fun normalize(raw: String): String = raw.trim().uppercase()
    fun isValid(raw: String): Boolean = pattern.matches(normalize(raw))
}
