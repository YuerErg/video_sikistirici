package com.yuererg.videokucultucu.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.yuererg.videokucultucu.MainActivity
import com.yuererg.videokucultucu.R

object Notifications {
    const val ID_PROGRESS = 1
    private const val ID_CONTINUE = 2
    private const val PROGRESS = "ilerleme"
    private const val DONE = "biten"
    private const val QUEUE_DONE = "sira-biten"
    private const val CONTINUE = "sira-devam"

    private const val IMMUTABLE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    fun createChannels(context: Context) {
        fun add(id: String, name: String, importance: Int) =
            manager(context).createNotificationChannel(NotificationChannel(id, name, importance))
        add(PROGRESS, "Küçültme ilerlemesi", NotificationManager.IMPORTANCE_LOW)
        add(DONE, "Biten paylaşım ve ses işleri", NotificationManager.IMPORTANCE_DEFAULT)
        add(QUEUE_DONE, "Sırada biten videolar (sessiz)", NotificationManager.IMPORTANCE_LOW)
        add(CONTINUE, "Yarıda kalan sıra", NotificationManager.IMPORTANCE_DEFAULT)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHOW_JOBS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        IMMUTABLE,
    )

    private fun command(context: Context, action: String, id: Long = 0): PendingIntent = PendingIntent.getForegroundService(
        context, action.hashCode() + id.toInt(),
        Intent(context, CompressService::class.java).setAction(action).putExtra(CompressService.EXTRA_ID, id),
        IMMUTABLE,
    )

    fun progress(context: Context, job: Job?, hold: Hold?, waiting: Int): Notification {
        val running = job?.state as? JobState.Running
        val percent = running?.percent
        val text = when {
            hold == Hold.BATTERY -> "Pil %${CompressService.BATTERY_FLOOR}'nin altında, şarja takılması bekleniyor"
            hold == Hold.STOPPED && job != null -> "Duraklatıldı" + (percent?.let { " · %$it" } ?: "")
            running?.stage != null -> "${running.stage} · %$percent"
            percent != null -> "Küçültülüyor · %$percent" + (if (job.inQueue && waiting > 0) " · sırada $waiting video" else "")
            else -> "Küçültme başlıyor"
        }
        return NotificationCompat.Builder(context, PROGRESS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(job?.video?.name ?: "Video Küçültücü")
            .setContentText(text)
            .setProgress(100, percent ?: 0, percent == null && hold == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            .apply {
                when {
                    job == null -> Unit
                    !job.inQueue -> addAction(0, "İptal", command(context, CompressService.ACTION_CANCEL, job.id))
                    hold == Hold.STOPPED -> addAction(0, "Devam et", command(context, CompressService.ACTION_START))
                    else -> addAction(0, "Duraklat", command(context, CompressService.ACTION_PAUSE))
                }
            }
            .build()
    }

    fun result(context: Context, job: Job, state: JobState) {
        val text = when (state) {
            is JobState.Done -> when {
                job.preset == Preset.AUDIO -> "Ses kaydedildi · ${formatSize(state.sizeBytes)}"
                state.uris.size > 1 -> "Paylaşmaya hazır · ${state.uris.size} parça, ${formatSize(state.sizeBytes)}"
                job.preset == Preset.SHARE -> "Paylaşmaya hazır · ${formatSize(state.sizeBytes)}"
                else -> "${formatSize(job.source.sizeBytes)} → ${formatSize(state.sizeBytes)}"
            }
            is JobState.NoGain -> "Video zaten yeterince küçük, yeni dosya kaydedilmedi"
            is JobState.Failed -> state.message
            else -> return
        }
        manager(context).notify(
            1000 + job.id.toInt(),
            NotificationCompat.Builder(context, if (job.inQueue) QUEUE_DONE else DONE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(job.video.name)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build(),
        )
    }

    /** Sıra yarıda kaldıysa sürdürmek için izin ister. Kendiliğinden başlamaz. */
    fun askToContinue(context: Context) {
        val count = Jobs.list.value.count { it.inQueue && !it.state.finished }
        if (count == 0 || Jobs.started.value) return
        manager(context).notify(
            ID_CONTINUE,
            NotificationCompat.Builder(context, CONTINUE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Sırada $count video bekliyor")
                .setContentText("Sıkıştırmaya devam etmek için Başlat'a dokun")
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .addAction(0, "Başlat", command(context, CompressService.ACTION_START))
                .build(),
        )
    }

    fun dismissContinue(context: Context) = manager(context).cancel(ID_CONTINUE)
}

/** Telefon yeniden başlayınca ya da uygulama güncellenince bekleyen sıra için izin bildirimi gösterir. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Notifications.askToContinue(context)
        }
    }
}
