package com.gasan.gosakino.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gasan.gosakino.data.Limits
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Офлайн-скачивание серии прямым файлом (MP4).
 * HLS-потоки сюда не качаем: для офлайна сервер должен отдавать downloadUrl файлом.
 * Ограничения: по умолчанию только Wi-Fi (UNMETERED), суммарно не больше 5 ГБ.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val episodeId = inputData.getString(KEY_EPISODE_ID) ?: return Result.failure()
        val url = inputData.getString(KEY_URL) ?: return Result.failure()
        val title = inputData.getString(KEY_TITLE) ?: episodeId

        val dir = downloadsDir(applicationContext).apply { mkdirs() }
        val target = File(dir, "$episodeId.mp4")
        val tmp = File(dir, "$episodeId.part")

        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            val total = conn.contentLengthLong
            val used = usedBytes(applicationContext)
            if (total > 0 && used + total > Limits.OFFLINE_LIMIT_BYTES) {
                Notifications.notifyDownload(
                    applicationContext, episodeId, title,
                    "Не влезает в лимит 5 ГБ — удали что-нибудь из скачанного", null
                )
                return Result.failure()
            }
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        if (isStopped) {
                            tmp.delete()
                            return Result.failure()
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        // Страховка лимита, даже если сервер не сказал размер.
                        if (used + done + read > Limits.OFFLINE_LIMIT_BYTES) {
                            tmp.delete()
                            Notifications.notifyDownload(
                                applicationContext, episodeId, title,
                                "Лимит 5 ГБ достигнут, скачивание остановлено", null
                            )
                            return Result.failure()
                        }
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != lastPercent && percent % 5 == 0) {
                                lastPercent = percent
                                Notifications.notifyDownload(
                                    applicationContext, episodeId, title,
                                    "Скачивается… $percent%", percent
                                )
                            }
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "rename failed" }
            Notifications.notifyDownload(
                applicationContext, episodeId, title, "Готово — можно смотреть офлайн", null
            )
            Result.success()
        } catch (e: Exception) {
            tmp.delete()
            // Сеть моргнула — WorkManager повторит сам (backoff по умолчанию).
            Result.retry()
        }
    }

    companion object {
        private const val KEY_EPISODE_ID = "episodeId"
        private const val KEY_URL = "url"
        private const val KEY_TITLE = "title"

        fun downloadsDir(context: Context): File = File(context.filesDir, "downloads")

        fun fileFor(context: Context, episodeId: String): File =
            File(downloadsDir(context), "$episodeId.mp4")

        fun usedBytes(context: Context): Long =
            downloadsDir(context).listFiles()
                ?.filter { it.extension == "mp4" }
                ?.sumOf { it.length() } ?: 0L

        fun enqueue(
            context: Context,
            episodeId: String,
            url: String,
            title: String,
            wifiOnly: Boolean,
        ) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(
                            if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                        )
                        .build()
                )
                .setInputData(
                    Data.Builder()
                        .putString(KEY_EPISODE_ID, episodeId)
                        .putString(KEY_URL, url)
                        .putString(KEY_TITLE, title)
                        .build()
                )
                .addTag("download:$episodeId")
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }

        fun cancel(context: Context, episodeId: String) {
            WorkManager.getInstance(context).cancelAllWorkByTag("download:$episodeId")
        }
    }
}
