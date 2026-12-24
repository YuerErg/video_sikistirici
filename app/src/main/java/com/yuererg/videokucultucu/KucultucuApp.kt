package com.yuererg.videokucultucu

import android.app.Application
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Notifications

class KucultucuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        Jobs.load(this)
    }
}
