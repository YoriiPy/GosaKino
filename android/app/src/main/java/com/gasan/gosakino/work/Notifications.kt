package com.gasan.gosakino.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.gasan.gosakino.MainActivity
import com.gasan.gosakino.R

object Notifications {
    const val CHANNEL_NEW = "new_episodes"
    const val CHANNEL_DOWNLOADS = "downloads"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEW, "Новые серии", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Вышла новая серия тайтла, на который ты подписан в GosaKino" }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DOWNLOADS, "Скачивание", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Прогресс и завершение офлайн-скачивания" }
        )
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun notifyNewEpisode(context: Context, seriesTitle: String, episodeLabel: String) {
        show(
            context, CHANNEL_NEW, id = (seriesTitle + episodeLabel).hashCode(),
            title = "Новая серия: $seriesTitle",
            text = "$episodeLabel уже в каталоге",
            ongoing = false, progress = null,
        )
    }

    fun notifyDownload(
        context: Context,
        episodeId: String,
        title: String,
        text: String,
        progressPercent: Int?,
    ) {
        show(
            context, CHANNEL_DOWNLOADS, id = episodeId.hashCode(),
            title = title, text = text,
            ongoing = progressPercent != null, progress = progressPercent,
        )
    }

    private fun show(
        context: Context,
        channel: String,
        id: Int,
        title: String,
        text: String,
        ongoing: Boolean,
        progress: Int?,
    ) {
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(!ongoing)
            .setOngoing(ongoing)
        if (progress != null) builder.setProgress(100, progress.coerceIn(0, 100), false)
        // Без разрешения POST_NOTIFICATIONS (Android 13+) notify просто не покажется.
        runCatching { NotificationManagerCompat.from(context).notify(id, builder.build()) }
    }
}
