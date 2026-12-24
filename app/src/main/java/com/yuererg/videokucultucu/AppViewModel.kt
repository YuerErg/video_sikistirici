package com.yuererg.videokucultucu

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yuererg.videokucultucu.core.Ffmpeg
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import com.yuererg.videokucultucu.core.QueueItem
import com.yuererg.videokucultucu.core.SourceInfo
import com.yuererg.videokucultucu.data.History
import com.yuererg.videokucultucu.data.OutputItem
import com.yuererg.videokucultucu.data.Video
import com.yuererg.videokucultucu.data.VideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(val title: String) { LIBRARY("Videolar"), HISTORY("Küçültülenler") }

sealed interface Screen {
    data object Home : Screen
    data class Detail(val video: Video) : Screen
    data object JobList : Screen
    data class Player(val uris: List<Uri>, val title: String) : Screen
}

data class Options(val source: SourceInfo, val plans: Map<Preset, PlanResult>)

private const val ONLY_64_BIT = "Yalnızca 64 bit telefonlarda çalışır"

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val repository = VideoRepository(app)
    private var scan: Job? = null
    private var scanId = 0

    var tab by mutableStateOf(Tab.LIBRARY)

    var videos by mutableStateOf<List<Video>>(emptyList())
        private set
    /** Uygulamanın ürettiği dosyalar. */
    var outputs by mutableStateOf<List<OutputItem>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    /** İlk tarama bitmeden "video yok" denmesin diye. */
    var scannedOnce by mutableStateOf(false)
        private set

    /** Toplu seçimde işaretlenen videoların adresleri. */
    var selected by mutableStateOf<Set<Uri>>(emptySet())
        private set
    /** Toplu ekleme sürerken true. */
    var adding by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen get() = stack.last()
    val canGoBack get() = stack.size > 1

    /** null: okunuyor; başarısızsa Result.failure. */
    var options by mutableStateOf<Result<Options>?>(null)
        private set

    fun refresh() {
        scan?.cancel()
        val id = ++scanId
        scan = viewModelScope.launch {
            scanning = true
            try {
                val records = withContext(Dispatchers.IO) { History.records(app) }
                outputs = withContext(Dispatchers.IO) { History.outputs(app) }
                val all = repository.indexed()
                // Küçültülen dosya başka klasöre taşınmış olsa da adı ve boyutuyla tanınır.
                val moved = records.mapTo(HashSet()) { it.outputName to it.outputSize }
                val indexed = all.filterNot { it.isOutput || (it.name to it.sizeBytes) in moved }
                if (!VideoRepository.canScanHidden()) {
                    videos = indexed
                } else {
                    // Gizli klasör taraması uzun sürebilir: önce hazır olanları göster.
                    if (videos.isEmpty()) videos = indexed
                    videos = (indexed + repository.hidden(all).filterNot { (it.name to it.sizeBytes) in moved }).sortedByDescending { it.sizeBytes }
                }
                val present = videos.mapTo(HashSet()) { it.uri }
                selected = selected.filterTo(HashSet()) { it in present }
                scannedOnce = true
            } finally {
                // İptal edilen eski tarama, yenisinin göstergesini kapatmasın.
                if (id == scanId) scanning = false
            }
        }
    }

    fun open(video: Video) {
        options = null
        stack += Screen.Detail(video)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { read(video) } }
            if ((screen as? Screen.Detail)?.video == video) options = result
        }
    }

    private fun read(video: Video): Options {
        val source = Probe.read(app, video.uri)
        val x265 = Ffmpeg.available(app)
        return Options(
            source,
            listOf(Preset.BEST_1080, Preset.BEST, Preset.AUDIO).associateWith {
                if (it.isBest && !x265) PlanResult.Impossible(ONLY_64_BIT) else Planner.plan(source, it)
            },
        )
    }

    fun toggle(video: Video) {
        selected = if (video.uri in selected) selected - video.uri else selected + video.uri
    }

    fun clearSelection() { selected = emptySet() }

    /** Seçilenleri sıraya ekler. 1080p seçildiyse zaten küçük olanlar kendi çözünürlüğünde kalır. */
    fun addSelected(preset: Preset) {
        if (adding) return
        val chosen = videos.filter { it.uri in selected }
        adding = true
        viewModelScope.launch {
            val ready = ArrayList<QueueItem>()
            val problems = ArrayList<String>()
            try {
                for (video in chosen) {
                    val result = withContext(Dispatchers.IO) { runCatching { read(video) } }.getOrNull()
                    if (result == null) {
                        problems += "${video.name}: dosya okunamadı"
                        continue
                    }
                    val source = result.source
                    val fits = preset == Preset.BEST_1080 && source.shortSide in 1..1080
                    when (val plan = result.plans.getValue(if (fits) Preset.BEST else preset)) {
                        is PlanResult.Ok -> ready += QueueItem(video, source, plan.plan)
                        is PlanResult.Impossible -> problems += "${video.name}: ${plan.reason}"
                    }
                }
            } finally {
                adding = false
            }
            Jobs.addToQueue(ready)
            clearSelection()
            if (problems.isNotEmpty()) {
                message = "${problems.size} video sıraya eklenemedi:\n" + problems.take(5).joinToString("\n") +
                    if (problems.size > 5) "\n…" else ""
            }
            if (ready.isNotEmpty()) openJobs()
        }
    }

    fun openJobs() {
        if (screen != Screen.JobList) {
            stack.removeAll { it == Screen.JobList }
            stack += Screen.JobList
        }
    }

    fun play(uris: List<Uri>, title: String) {
        stack += Screen.Player(uris, title)
    }

    fun back() {
        if (canGoBack) stack.removeAt(stack.lastIndex)
    }

    /** Sıkıştırma sıraya girer ve sırayı çalıştırır; paylaşım ve ses hemen başlar. */
    fun start(video: Video, source: SourceInfo, preset: Preset, plan: Plan?) {
        if (preset.isBest) Jobs.addToQueue(listOf(QueueItem(video, source, plan!!))) else Jobs.startNow(video, source, preset, plan)
        // Ayrıntı ekranı kapanır ki oynatıcı, kodlayıcıyla aynı donanımı paylaşmasın.
        back()
        openJobs()
    }
}
