package com.bookvoice.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class BookVoiceApplication : Application() {

    companion object {
        const val PLAYBACK_CHANNEL_ID = "bookvoice_playback"
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                "Phát sách nói",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Điều khiển phát sách nói offline"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }
}
