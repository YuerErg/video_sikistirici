package com.yuererg.videokucultucu

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yuererg.videokucultucu.core.Codec
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import com.yuererg.videokucultucu.core.SourceInfo
import com.yuererg.videokucultucu.core.X265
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
    data class Player(val uri: Uri, val title: String) : Screen
}

data class Options(val source: SourceInfo, val plans: Map<Preset, PlanResult>)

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
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val source = Probe.read(app, video.uri)
                    val codec = if (source.videoMime == null) Codec.AVC else Probe.optimalCodec(source)
                    val plans = Preset.entries.associateWith { Planner.plan(source, it, codec) }
                    Options(
                        source,
                        if (X265.available(app)) plans
                        else plans + (Preset.BEST to PlanResult.Impossible("Yalnızca 64 bit telefonlarda çalışır")),
                    )
                }
            }
            if ((screen as? Screen.Detail)?.video == video) options = result
        }
    }

    fun openJobs() {
        if (screen != Screen.JobList) {
            stack.removeAll { it == Screen.JobList }
            stack += Screen.JobList
        }
    }

    fun play(uri: Uri, title: String) {
        stack += Screen.Player(uri, title)
    }

    fun back() {
        if (canGoBack) stack.removeAt(stack.lastIndex)
    }

    fun start(video: Video, source: SourceInfo, plan: Plan) {
        Jobs.enqueue(app, video, source, plan)
        // Ayrıntı ekranı kapanır ki oynatıcı, kodlayıcıyla aynı donanımı paylaşmasın.
        back()
        openJobs()
    }
}
