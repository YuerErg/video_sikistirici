package com.yuererg.videokucultucu.core

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.transformer.ExportException
import com.yuererg.videokucultucu.data.History
import com.yuererg.videokucultucu.data.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private typealias Work = kotlinx.coroutines.Job

/**
 * İşleri ekran kapalıyken de yürütür. İki şerit vardır:
 * - hemen yapılanlar (paylaşım, ses): geldikleri gibi, birer birer;
 * - x265 sırası: video eklenince ya da Başlat denince çalışır; şarjsız pil %20'ye inince ya da araya paylaşım işi girince dondurulur, sonra
 *   kaldığı kareden sürer.
 * Bütün durum ana iş parçacığında tutulur; [pump] her değişiklikte çağrılır.
 */
class CompressService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { OutputStore(applicationContext) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private lateinit var wakeLock: PowerManager.WakeLock
    private var nowWork: Pair<Long, Work>? = null
    private var queueWork: Pair<Long, Work>? = null
    private val queueFrozen = MutableStateFlow(false)
    private var batteryLow = false
    private var destroyed = false
    private var lastStartId = 0

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val low = isLow(intent)
            if (low != batteryLow) {
                batteryLow = low
                pump()
            }
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Jobs.resetRunning()
        store.clearTemp()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoKucultucu:is").apply { setReferenceCounted(false) }
        val sticky = ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        batteryLow = sticky?.let(::isLow) ?: false
    }

    private fun isLow(intent: Intent): Boolean {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return level >= 0 && !plugged && level * 100 / scale <= BATTERY_FLOOR
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent == null) {
            // Android uygulamayı kapatıp servisi geri açtı: kendiliğinden sürdürme, izin iste.
            Notifications.askToContinue(this)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this, Notifications.ID_PROGRESS, currentNotification(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        when (intent.action) {
            ACTION_CANCEL -> {
                val id = intent.getLongExtra(EXTRA_ID, -1)
                listOfNotNull(nowWork, queueWork).find { it.first == id }?.second?.cancel()
            }
            ACTION_START -> {
                Ffmpeg.warmUp()
                Jobs.setStarted(true)
            }
            ACTION_PAUSE -> Jobs.setStarted(false)
        }
        if (Jobs.started.value) Notifications.dismissContinue(this)
        pump()
        return START_STICKY
    }

    /** Duruma bakıp sıradaki işi başlatır, sırayı dondurur ya da çözer, yapılacak iş kalmadıysa kapanır. */
    private fun pump() {
        if (destroyed) return
        if (nowWork == null) Jobs.nextNow()?.let { job ->
            nowWork = job.id to scope.launch {
                try { process(job) } finally {
                    nowWork = null
                    pump()
                }
            }
        }
        if (queueWork == null && Jobs.nextQueued() == null) Jobs.setStarted(false)
        val hold = when {
            !Jobs.started.value -> Hold.STOPPED
            nowWork != null -> Hold.SHARE
            batteryLow -> Hold.BATTERY
            else -> null
        }
        Jobs.setHold(hold)
        queueFrozen.value = hold != null
        if (queueWork == null && hold == null) Jobs.nextQueued()?.let { job ->
            queueWork = job.id to scope.launch {
                try { process(job) } finally {
                    queueWork = null
                    pump()
                }
            }
        }
        holdCpu(nowWork != null || (queueWork != null && hold == null))
        if (nowWork == null && queueWork == null && !Jobs.started.value) {
            finish()
        } else {
            manager.notify(Notifications.ID_PROGRESS, currentNotification())
        }
    }

    /** Pil beklenirken ya da duraklatılmışken telefon uyuyabilsin diye kilit bırakılır. */
    @SuppressLint("WakelockTimeout")
    private fun holdCpu(needed: Boolean) {
        if (needed && !wakeLock.isHeld) wakeLock.acquire() else if (!needed && wakeLock.isHeld) wakeLock.release()
    }

    /** Tam bu sırada yeni bir iş geldiyse numara tutmaz ve servis kapanmaz. */
    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    private suspend fun process(job: Job) {
        val temps = ArrayList<File>()
        val newFile = { name: String -> store.newTempFile("is-${job.id}-$name").also { temps += it } }
        val state = try {
            Jobs.set(job.id, JobState.Running(0, 1, null))
            when (job.preset) {
                Preset.SHARE -> share(job, newFile)
                else -> single(job, newFile)
            }
        } catch (e: CancellationException) {
            JobState.Cancelled
        } catch (e: Exception) {
            Log.e(TAG, "İş başarısız: ${job.video.name} ${job.plan}", e)
            JobState.Failed(explain(e))
        } finally {
            temps.forEach { it.delete() }
        }
        // Servis kapatılırken iptal edilen iş sırada kalsın.
        if (destroyed) return
        Jobs.set(job.id, state)
        Notifications.result(this, job, state)
    }

    private suspend fun single(job: Job, newFile: (String) -> File): JobState {
        val plan = job.plan!!
        val audio = job.preset == Preset.AUDIO
        if (!store.hasRoomFor(plan.estimatedBytes)) throw IOException(NO_ROOM)
        val temp = newFile(if (audio) "cikti.m4a" else "cikti.mp4")
        if (plan.crf != null) {
            X265(applicationContext).run(job.video, job.source, plan, temp, queueFrozen) { percent, activeMs ->
                withContext(Dispatchers.Main) { show(job, percent, 1, null, activeMs) }
            }
        } else {
            val started = SystemClock.elapsedRealtime()
            Compressor(applicationContext).run(job.video.uri, job.source, plan, temp, job.video.takenAtMs) { percent, pass ->
                show(job, percent, pass, null, SystemClock.elapsedRealtime() - started)
            }
        }
        val size = temp.length()
        if (!audio && size >= job.source.sizeBytes) return JobState.NoGain
        return publish(job, listOf(temp), audio)
    }

    private suspend fun share(job: Job, newFile: (String) -> File): JobState {
        val parts = Planner.shareParts(job.source)
        if (!store.hasRoomFor(Planner.SHARE_LIMIT * parts)) throw IOException(NO_ROOM)
        var started = 0L
        val files = ShareMaker(applicationContext).run(job.video, job.source, newFile) { p ->
            if (p.stage == null && started == 0L) started = SystemClock.elapsedRealtime()
            show(job, p.percent, 1, p.stage, if (p.stage == null) SystemClock.elapsedRealtime() - started else 0)
        }
        return publish(job, files, audio = false)
    }

    private fun show(job: Job, exact: Float, pass: Int, stage: String?, activeMs: Long) {
        val left = if (exact >= 0.5f && activeMs > 5000 && pass == 1) (activeMs * (100 - exact) / exact / 1000).toLong() else null
        val before = Jobs.find(job.id)?.state as? JobState.Running
        val now = JobState.Running(exact.toInt().coerceIn(0, 100), pass, left, stage)
        Jobs.set(job.id, now)
        if (before?.percent != now.percent || before?.stage != now.stage) {
            manager.notify(Notifications.ID_PROGRESS, currentNotification())
        }
    }

    /** Biten dosyaları galeriye taşır. Bu aşama yarıda kesilmez; hata olursa taşınanlar geri alınır. */
    private suspend fun publish(job: Job, files: List<File>, audio: Boolean): JobState = withContext(NonCancellable) {
        val base = job.video.name.substringBeforeLast('.').ifBlank { "video" }.take(110)
        val group = if (files.size > 1) "${job.video.uri}#${System.currentTimeMillis()}" else null
        val done = ArrayList<Uri>()
        var total = 0L
        try {
            files.forEachIndexed { i, file ->
                val part = if (files.size > 1) "_${i + 1}-${files.size}" else ""
                val size = file.length()
                val uri = store.publish(file, "${base}_${job.preset.suffix}$part.${if (audio) "m4a" else "mp4"}", audio, job.video.takenAtMs)
                done += uri
                total += size
                remember(job, uri, size, group)
            }
        } catch (e: Exception) {
            done.forEach { runCatching { contentResolver.delete(it, null, null) } }
            throw e
        }
        JobState.Done(done, total)
    }

    /** Çıktı ile orijinali eşleştirir. Kayıt yazılamazsa dosya yine geçerlidir, yalnızca silme önerilmez. */
    private suspend fun remember(job: Job, uri: Uri, size: Long, group: String?) = withContext(Dispatchers.IO) {
        runCatching {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return@withContext
            History.add(
                applicationContext,
                Record(
                    uri, name, size, job.video.uri, job.video.name, job.source.sizeBytes, job.source.durationMs, job.preset, group,
                ),
            )
        }.onFailure { Log.e(TAG, "Kayıt yazılamadı", it) }
        Unit
    }

    private fun currentNotification(): Notification {
        val current = nowWork ?: queueWork
        val job = current?.let { Jobs.find(it.first) }
        val waiting = Jobs.list.value.count { it.inQueue && it.state is JobState.Queued }
        return Notifications.progress(this, job, if (nowWork != null) null else Jobs.hold.value, waiting)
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

    override fun onDestroy() {
        destroyed = true
        unregisterReceiver(batteryReceiver)
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "iptal"
        const val ACTION_START = "baslat"
        const val ACTION_PAUSE = "duraklat"
        const val EXTRA_ID = "id"
        const val BATTERY_FLOOR = 20
        private const val NO_ROOM = "Telefonda yeterli boş yer yok"
        private const val TAG = "CompressService"
    }
}
