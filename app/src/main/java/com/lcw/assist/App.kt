package com.lcw.assist

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        Link.setup(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_LINK,
                    getString(R.string.link_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = getString(R.string.link_channel_desc)
                    enableVibration(true)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_STATUS,
                    getString(R.string.status_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.status_channel_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    companion object {
        const val CH_LINK = "assist_link"
        const val CH_STATUS = "assist_status"
        lateinit var app: App
            private set
    }
}
