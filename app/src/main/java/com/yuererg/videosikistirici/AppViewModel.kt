package com.yuererg.videosikistirici

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yuererg.videosikistirici.core.Codec
import com.yuererg.videosikistirici.core.Jobs
import com.yuererg.videosikistirici.core.Plan
import com.yuererg.videosikistirici.core.PlanResult
import com.yuererg.videosikistirici.core.Planner
import com.yuererg.videosikistirici.core.Preset
import com.yuererg.videosikistirici.core.Probe
import com.yuererg.videosikistirici.core.SourceInfo
import com.yuererg.videosikistirici.data.Video
import com.yuererg.videosikistirici.data.VideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Library : Screen
    data class Detail(val video: Video) : Screen
    data object JobList : Screen
    data class Player(val uri: Uri, val title: String) : Screen
}

data class Options(val source: SourceInfo, val plans: Map<Preset, PlanResult>)

class AppViewModel(private val app: Application) : AndroidViewModel(app) {
    private val repository = VideoRepository(app)
    private var scan: Job? = null

    var videos by mutableStateOf<List<Video>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    /** İlk tarama bitmeden "video yok" denmesin diye. */
    var scannedOnce by mutableStateOf(false)
        private set

    private val stack = mutableStateListOf<Screen>(Screen.Library)
    val screen get() = stack.last()
    val canGoBack get() = stack.size > 1

    /** null: okunuyor; başarısızsa Result.failure. */
    var options by mutableStateOf<Result<Options>?>(null)
        private set

    fun refresh() {
        scan?.cancel()
        scan = viewModelScope.launch {
            scanning = true
            try {
                val indexed = repository.indexed()
                if (!VideoRepository.canScanHidden()) {
                    videos = indexed
                } else {
                    // Gizli klasör taraması uzun sürebilir: önce hazır olanları göster.
                    if (videos.isEmpty()) videos = indexed
                    videos = (indexed + repository.hidden(indexed)).sortedByDescending { it.sizeBytes }
                }
                scannedOnce = true
            } finally {
                scanning = false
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
                    Options(source, Preset.entries.associateWith { Planner.plan(source, it, codec) })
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
