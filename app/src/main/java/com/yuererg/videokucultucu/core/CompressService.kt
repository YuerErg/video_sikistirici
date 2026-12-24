package com.yuererg.videokucultucu.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.transformer.ExportException
import com.yuererg.videokucultucu.MainActivity
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.data.History
import com.yuererg.videokucultucu.data.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Kuyruktaki işleri ekran kapalıyken de sürdürür. Bütün durum ana iş parçacığında tutulur. */
class CompressService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { OutputStore(applicationContext) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private lateinit var wakeLock: PowerManager.WakeLock
    private var looping = false
    private var lastStartId = 0
    private var active: Pair<Long, kotlinx.coroutines.Job>? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoKucultucu:is")
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Küçültme ilerlemesi", NotificationManager.IMPORTANCE_LOW)
        )
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "Biten işlemler", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_ID, -1)
            active?.takeIf { it.first == id }?.second?.cancel()
            if (!looping) stopSelf(startId)
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this, ID_PROGRESS, progressNotification("Hazırlanıyor", null, null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (!looping) {
            looping = true
            scope.launch { drain() }
        }
        return START_NOT_STICKY
    }

    private suspend fun drain() {
        store.clearTemp()
        while (true) {
            val job = Jobs.next() ?: break
            wakeLock.acquire(24 * 60 * 60 * 1000L)
            val work = scope.launch { process(job) }
            active = job.id to work
            work.join()
            active = null
            if (wakeLock.isHeld) wakeLock.release()
        }
        looping = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private suspend fun process(job: Job) {
        val audio = job.plan.preset == Preset.AUDIO
        val base = job.video.name.substringBeforeLast('.').ifBlank { "video" }.take(120)
        val name = "${base}_${job.plan.preset.suffix}.${if (audio) "m4a" else "mp4"}"
        val temp = store.newTempFile("is-${job.id}.${if (audio) "m4a" else "mp4"}")
        val state = try {
            Jobs.set(job.id, JobState.Running(0, 1, null))
            if (!store.hasRoomFor(job.plan.estimatedBytes)) throw IOException("Telefonda yeterli boş yer yok")
            var passStart = SystemClock.elapsedRealtime()
            var lastPass = 1
            var lastShown = -1
            val report = { exact: Float, pass: Int ->
                val percent = exact.toInt()
                val now = SystemClock.elapsedRealtime()
                if (pass != lastPass) {
                    lastPass = pass
                    passStart = now
                }
                val elapsed = now - passStart
                val left = if (exact >= 0.5f && elapsed > 5000) (elapsed * (100 - exact) / exact / 1000).toLong() else null
                Jobs.set(job.id, JobState.Running(percent, pass, left))
                if (percent != lastShown) {
                    lastShown = percent
                    notifications.notify(ID_PROGRESS, progressNotification(job.video.name, percent, job.id))
                }
            }
            if (job.plan.crf != null) X265(applicationContext).run(job.video, job.source, job.plan, temp) { report(it, 1) }
            else Compressor(applicationContext).run(job.video.uri, job.source, job.plan, temp, job.video.takenAtMs, report)
            val size = temp.length()
            if (!audio && size >= job.source.sizeBytes) JobState.NoGain
            else withContext(NonCancellable) {
                val uri = store.publish(temp, name, audio, job.video.takenAtMs)
                remember(job, uri, size)
                JobState.Done(uri, size)
            }
        } catch (e: CancellationException) {
            JobState.Cancelled
        } catch (e: Exception) {
            Log.e(TAG, "İş başarısız: ${job.video.name} ${job.plan}", e)
            JobState.Failed(explain(e))
        } finally {
            temp.delete()
        }
        Jobs.set(job.id, state)
        notifyResult(job, state)
    }

    /** Çıktı ile orijinali eşleştirir. Kayıt yazılamazsa dosya yine geçerlidir, yalnızca silme önerilmez. */
    private suspend fun remember(job: Job, uri: Uri, size: Long) = withContext(Dispatchers.IO) {
        runCatching {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@withContext
            History.add(
                applicationContext,
                Record(
                    uri, name, size, job.video.uri, job.video.name, job.source.sizeBytes, job.source.durationMs, job.plan.preset,
                ),
            )
        }.onFailure { Log.e(TAG, "Kayıt yazılamadı", it) }
        Unit
    }

    private fun explain(e: Exception): String = when (e) {
        is SizeLimitException, is X265Exception -> e.message!!
        is ExportException -> when (e.errorCode) {
            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION,
            ExportException.ERROR_CODE_IO_UNSPECIFIED -> "Video dosyası okunamadı"
            ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED,
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "Telefon bu video biçimini çözemiyor"
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED,
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED -> "Telefonun video kodlayıcısı bu videoda hata verdi"
            else -> "İşlem tamamlanamadı"
        } + " (${e.errorCodeName.removePrefix("ERROR_CODE_")})"
        is IOException -> e.message ?: "Dosya yazılamadı"
        else -> "Beklenmeyen hata: ${e.javaClass.simpleName}"
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHOW_JOBS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun progressNotification(title: String, percent: Int?, id: Long?): Notification =
        NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(percent?.let { "Küçültülüyor · %$it" } ?: "Küçültme başlıyor")
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp())
            .apply {
                if (id != null) addAction(
                    0, "İptal",
                    PendingIntent.getService(
                        this@CompressService, id.toInt(),
                        Intent(this@CompressService, CompressService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            .build()

    private fun notifyResult(job: Job, state: JobState) {
        val text = when (state) {
            is JobState.Done ->
                if (job.plan.preset == Preset.AUDIO) "Ses kaydedildi · ${formatSize(state.sizeBytes)}"
                else "${formatSize(job.source.sizeBytes)} → ${formatSize(state.sizeBytes)}"
            is JobState.NoGain -> "Video zaten yeterince küçük, yeni dosya kaydedilmedi"
            is JobState.Failed -> state.message
            else -> return
        }
        notifications.notify(
            1000 + job.id.toInt(),
            NotificationCompat.Builder(this, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(job.video.name)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openApp())
                .build(),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "iptal"
        const val EXTRA_ID = "id"
        private const val TAG = "CompressService"
        private const val CHANNEL_PROGRESS = "ilerleme"
        private const val CHANNEL_DONE = "biten"
        private const val ID_PROGRESS = 1
    }
}
