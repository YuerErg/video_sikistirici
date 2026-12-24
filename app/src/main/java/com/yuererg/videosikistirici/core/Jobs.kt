package com.yuererg.videosikistirici.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import com.yuererg.videosikistirici.data.Video
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface JobState {
    data object Queued : JobState
    data class Running(val percent: Int, val pass: Int, val secondsLeft: Long?) : JobState
    data class Done(val uri: Uri, val sizeBytes: Long) : JobState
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
    val plan: Plan,
    val state: JobState = JobState.Queued,
)

/** Arayüz ile servis arasındaki ortak iş listesi. İşler sırayla yapılır. */
object Jobs {
    private val _list = MutableStateFlow<List<Job>>(emptyList())
    val list = _list.asStateFlow()
    private var nextId = 1L

    fun enqueue(context: Context, video: Video, source: SourceInfo, plan: Plan) {
        _list.update { listOf(Job(nextId++, video, source, plan)) + it }
        ContextCompat.startForegroundService(context, Intent(context, CompressService::class.java))
    }

    fun cancel(context: Context, id: Long) {
        when (find(id)?.state) {
            is JobState.Queued -> set(id, JobState.Cancelled)
            is JobState.Running -> context.startService(
                Intent(context, CompressService::class.java)
                    .setAction(CompressService.ACTION_CANCEL).putExtra(CompressService.EXTRA_ID, id)
            )
            else -> Unit
        }
    }

    fun clearFinished() = _list.update { all -> all.filterNot { it.state.finished } }

    internal fun find(id: Long) = _list.value.find { it.id == id }
    internal fun next() = _list.value.lastOrNull { it.state is JobState.Queued }
    internal fun set(id: Long, state: JobState) =
        _list.update { all -> all.map { if (it.id == id) it.copy(state = state) else it } }
}
