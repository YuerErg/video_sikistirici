package com.yuererg.videokucultucu

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Notifications
import com.yuererg.videokucultucu.ui.App
import com.yuererg.videokucultucu.ui.AppTheme

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Jobs.interrupted) {
            Jobs.interrupted = false
            Notifications.askToContinue(this)
        }
        if (savedInstanceState == null) handle(intent)
        setContent { AppTheme { App(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_SHOW_JOBS, false)) model.openJobs()
    }

    companion object {
        const val EXTRA_SHOW_JOBS = "isler"
    }
}
