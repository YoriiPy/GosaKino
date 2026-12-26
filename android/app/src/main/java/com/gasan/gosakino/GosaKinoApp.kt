package com.gasan.gosakino

import android.app.Application
import com.gasan.gosakino.work.Notifications

class GosaKinoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannels(this)
    }
}
