package com.yuererg.videokucultucu.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.core.content.ContextCompat
import com.yuererg.videokucultucu.data.Video
import com.yuererg.videokucultucu.data.mediaKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

sealed interface JobState {
    data object Queued : JobState
    data class Running(val percent: Int, val pass: Int, val secondsLeft: Long?, val stage: String? = null) : JobState
    /** Paylaşım videosu birden çok parça olabilir. [sizeBytes] toplamdır. */
    data class Done(val uris: List<Uri>, val sizeBytes: Long) : JobState
    /** Sonuç orijinalden küçük çıkmadı; dosya kaydedilmedi. */
    data object NoGain : JobState
    data class Failed(val message: String) : JobState
    data object Cancelled : JobState

    val finished get() = this !is Queued && this !is Running
}

data class Job(
    val id: Long,
    val video: Video,
    val source: SourceInfo,
    val preset: Preset,
    /** Paylaşımda null: ayar iş sırasında ölçülerek bulunur. */
    val plan: Plan?,
    val state: JobState = JobState.Queued,
) {
    /** x265 işleri sırayla yapılır, durdurulup sürdürülebilir; diğerleri araya girer. */
    val inQueue get() = preset.isBest
}

/** Sıraya eklenecek video ve seçilen ayar. */
data class QueueItem(val video: Video, val source: SourceInfo, val plan: Plan)

/** Sıra neden ilerlemiyor? */
enum class Hold { STOPPED, SHARE, BATTERY }

/**
 * Arayüz ile servis arasındaki ortak iş listesi. Liste yapılış sırasındadır.
 * x265 sırası dosyada saklanır: telefon yeniden başlasa da kaybolmaz.
 */
object Jobs {
    private const val TAG = "Jobs"
    private const val KEY_STARTED = "calisiyor"
    private const val KEY_BATTERY_ASKED = "pilSoruldu"

    private val _list = MutableStateFlow<List<Job>>(emptyList())
    val list = _list.asStateFlow()

    /** Kullanıcı sırayı başlattı mı? Uygulama yeniden açılınca hep kapalıdır; devam için onay istenir. */
    private val _started = MutableStateFlow(false)
    val started = _started.asStateFlow()

    private val _hold = MutableStateFlow<Hold?>(Hold.STOPPED)
    val hold = _hold.asStateFlow()

    /** Sıra çalışırken uygulama kapandı mı? Açılışta bir kez izin bildirimi göstermek için. */
    var interrupted = false

    private var nextId = 1L
    private lateinit var app: Context

    /** Uygulama açılırken bir kez çağrılır. Yarım kalan iş baştan yapılmak üzere sıraya döner. */
    fun load(context: Context) {
        app = context.applicationContext
        _list.value = read().map { it.copy(id = nextId++) }
        interrupted = prefs().getBoolean(KEY_STARTED, false) && _list.value.isNotEmpty()
    }

    private fun prefs() = app.getSharedPreferences("sira", Context.MODE_PRIVATE)

    /** Pil kısıtlaması penceresi yalnızca ilk Başlat'ta kendiliğinden açılır. */
    fun firstBatteryQuestion(): Boolean {
        if (prefs().getBoolean(KEY_BATTERY_ASKED, false)) return false
        prefs().edit().putBoolean(KEY_BATTERY_ASKED, true).apply()
        return true
    }

    /** Hemen başlayan işler: paylaşım ve ses. */
    fun startNow(video: Video, source: SourceInfo, preset: Preset, plan: Plan?) {
        _list.update { it + Job(newId(), video, source, preset, plan) }
        sync()
    }

    /**
     * Videoları sıraya koyar ve sırayı çalıştırır. Çalışan sırada sona, duraklatılmış sırada yarım kalan
     * videonun hemen arkasına eklenir. Aynı video zaten bekliyorsa ikinci kez eklenmez, seçimi güncellenir.
     */
    fun addToQueue(items: List<QueueItem>) {
        if (items.isEmpty()) return
        val paused = !_started.value
        _list.update { all ->
            val result = all.toMutableList()
            val half = if (paused) result.indexOfFirst { it.inQueue && it.state is JobState.Running } else -1
            var at = if (half >= 0) half + 1 else result.size
            for ((video, source, plan) in items) {
                val same = result.indexOfFirst { it.inQueue && it.video.uri == video.uri && !it.state.finished }
                if (same < 0) result.add(at++, Job(newId(), video, source, plan.preset, plan))
                else if (result[same].state is JobState.Queued) result[same] = result[same].copy(preset = plan.preset, plan = plan)
            }
            result
        }
        save()
        if (paused) startQueue() else sync()
    }
    /** Ekran açıkken çağrılmalı; bkz. [Ffmpeg.warmUp]. */
    fun startQueue() {
        if (_list.value.none { it.inQueue && !it.state.finished }) return
        Ffmpeg.warmUp()
        setStarted(true)
        sync()
    }

    fun pauseQueue() {
        setStarted(false)
        sync()
    }

    fun cancel(id: Long) {
        val job = find(id) ?: return
        when (job.state) {
            is JobState.Queued -> {
                _list.update { all -> all.filterNot { it.id == id } }
                save()
            }
            is JobState.Running -> app.startService(
                Intent(app, CompressService::class.java)
                    .setAction(CompressService.ACTION_CANCEL).putExtra(CompressService.EXTRA_ID, id)
            )
            else -> Unit
        }
    }

    /** Bekleyen videoyu [target] numaralı işin yerine taşır; aradakiler kayar. */
    fun move(id: Long, target: Long) = _list.update { all ->
        val from = all.indexOfFirst { it.id == id }
        val to = all.indexOfFirst { it.id == target }
        fun waiting(i: Int) = i >= 0 && all[i].inQueue && all[i].state is JobState.Queued
        if (!waiting(from) || !waiting(to)) all
        else all.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun saveOrder() = save()

    fun clearFinished() = _list.update { all -> all.filterNot { it.state.finished } }

    /** Çıktısı silinen işin kartı da kalkar. */
    fun forget(outputs: Collection<Uri>) {
        val keys = outputs.map { it.mediaKey }.toSet()
        _list.update { all ->
            all.filterNot { job -> job.preset != Preset.AUDIO && (job.state as? JobState.Done)?.uris?.any { it.mediaKey in keys } == true }
        }
    }

    internal fun find(id: Long) = _list.value.find { it.id == id }
    internal fun nextNow() = _list.value.firstOrNull { !it.inQueue && it.state is JobState.Queued }
    internal fun nextQueued() = _list.value.firstOrNull { it.inQueue && it.state is JobState.Queued }

    internal fun set(id: Long, state: JobState) {
        val before = find(id)
        _list.update { all -> all.map { if (it.id == id) it.copy(state = state) else it } }
        if (before?.inQueue == true && before.state::class != state::class) save()
    }

    internal fun setHold(value: Hold?) { _hold.value = value }
    internal fun setStarted(value: Boolean) {
        if (_started.value == value) return
        _started.value = value
        prefs().edit().putBoolean(KEY_STARTED, value).apply()
    }

    /** Servis beklenmedik biçimde kapanıp yeniden açıldıysa yarım işler baştan yapılmak üzere bekler. */
    internal fun resetRunning() = _list.update { all ->
        all.map { if (it.state is JobState.Running) it.copy(state = JobState.Queued) else it }
    }

    private fun newId() = synchronized(this) { nextId++ }

    /** Servise "duruma yeniden bak" der. */
    private fun sync() = ContextCompat.startForegroundService(app, Intent(app, CompressService::class.java))

    // ---- Dosyada saklama ----

    private fun file() = AtomicFile(File(app.filesDir, "sira.json"))

    @Synchronized
    private fun save() {
        val array = JSONArray()
        _list.value.filter { it.inQueue && !it.state.finished }.forEach { array.put(write(it)) }
        val f = file()
        try {
            val stream = f.startWrite()
            try {
                stream.write(array.toString().toByteArray())
                f.finishWrite(stream)
            } catch (e: Exception) {
                f.failWrite(stream)
                throw e
            }
        } catch (e: Exception) {
            Log.e(TAG, "Sıra kaydedilemedi", e)
        }
    }

    private fun read(): List<Job> {
        val f = file()
        if (!f.baseFile.exists()) return emptyList()
        val array = runCatching { JSONArray(String(f.readFully())) }
            .onFailure { Log.e(TAG, "Sıra okunamadı", it) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            runCatching { parse(array.getJSONObject(i)) }.onFailure { Log.e(TAG, "Sıradaki iş okunamadı", it) }.getOrNull()
        }
    }

    private fun write(job: Job) = JSONObject().apply {
        put("secenek", job.preset.name)
        job.video.let { v ->
            put("uri", v.uri.toString()).put("ad", v.name).put("boyut", v.sizeBytes).put("sure", v.durationMs)
            put("en", v.width).put("boy", v.height).put("klasor", v.folder).put("tarih", v.takenAtMs).put("yol", v.path)
        }
        job.source.let { s ->
            put("k_boyut", s.sizeBytes).put("k_sure", s.durationMs).put("k_en", s.width).put("k_boy", s.height)
            put("k_fps", s.fps.toDouble()).put("k_video", s.videoMime).put("k_videoHiz", s.videoBitrate)
            put("k_ses", s.audioMime).put("k_sesHiz", s.audioBitrate).put("k_hdr", s.isHdr).put("k_dolby", s.dolbyOnlyColors)
        }
    }

    private fun parse(o: JSONObject): Job? {
        fun text(key: String) = if (o.isNull(key)) null else o.getString(key)
        val video = Video(
            Uri.parse(o.getString("uri")), o.getString("ad"), o.getLong("boyut"), o.getLong("sure"),
            o.getInt("en"), o.getInt("boy"), o.getString("klasor"), o.getLong("tarih"), text("yol"),
        )
        val source = SourceInfo(
            o.getLong("k_boyut"), o.getLong("k_sure"), o.getInt("k_en"), o.getInt("k_boy"), o.getDouble("k_fps").toFloat(),
            text("k_video"), o.getInt("k_videoHiz"), text("k_ses"), o.getInt("k_sesHiz"),
            o.getBoolean("k_hdr"), o.getBoolean("k_dolby"),
        )
        val preset = Preset.valueOf(o.getString("secenek"))
        val plan = (Planner.plan(source, preset) as? PlanResult.Ok)?.plan ?: return null
        return Job(0, video, source, preset, plan)
    }
}
