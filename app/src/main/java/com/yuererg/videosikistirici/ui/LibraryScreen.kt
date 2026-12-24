package com.yuererg.videosikistirici.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuererg.videosikistirici.AppViewModel
import com.yuererg.videosikistirici.R
import com.yuererg.videosikistirici.core.Job
import com.yuererg.videosikistirici.core.JobState
import com.yuererg.videosikistirici.core.formatDuration
import com.yuererg.videosikistirici.core.formatResolution
import com.yuererg.videosikistirici.core.formatSize
import com.yuererg.videosikistirici.data.Video
import com.yuererg.videosikistirici.data.VideoRepository
import kotlin.math.sqrt

@Composable
fun LibraryScreen(
    model: AppViewModel, listState: LazyListState, jobs: List<Job>, partial: Boolean, onAskFull: () -> Unit,
) {
    val context = LocalContext.current
    val videos = model.videos
    var pulled by remember { mutableStateOf(false) }
    val offerHidden = Build.VERSION.SDK_INT >= 30 && !partial && !VideoRepository.canScanHidden()

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = pulled && model.scanning,
            onRefresh = { pulled = true; model.refresh() },
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(bottom = 140.dp),
            ) {
                item(key = "ozet") { Summary(videos, model.scanning) }
                if (partial) item(key = "kismi") {
                    Notice(
                        R.drawable.ic_library, "Yalnızca seçtiğin videolar görünüyor",
                        "Hepsini listelemek için tümüne izin ver.", onAskFull,
                    )
                }
                items(videos, key = { it.uri.toString() }) { video ->
                    VideoRow(video, videos.first().sizeBytes) { model.open(video) }
                }
                if (videos.isEmpty() && model.scannedOnce && !model.scanning) item(key = "bos") {
                    Text(
                        "Bu telefonda video bulunamadı.", Modifier.padding(24.dp),
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (offerHidden && model.scannedOnce) item(key = "gizli") {
                    Notice(
                        R.drawable.ic_folder, "Gizli klasörleri de tara",
                        "WhatsApp'ta gönderdiklerin gibi galeride görünmeyen videolar için “tüm dosyalara erişim” izni gerekir.",
                    ) { context.openAllFilesSettings() }
                }
            }
        }
        JobsBar(jobs, Modifier.align(Alignment.BottomCenter), model::openJobs)
    }
}

/** Toplam yer ve ilk 10 videonun bu yerdeki payı. */
@Composable
private fun Summary(videos: List<Video>, scanning: Boolean) {
    val total = videos.sumOf { it.sizeBytes }
    val top = videos.take(10)
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Videoların kapladığı yer", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.5.dp)
        }
        Text(if (videos.isEmpty()) "—" else formatSize(total), style = MaterialTheme.typography.displaySmall)
        if (total <= 0) return@Column
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            top.forEach { v ->
                Box(
                    Modifier.fillMaxHeight().weight((v.sizeBytes.toFloat() / total).coerceAtLeast(0.002f))
                        .background(heat(ratio(v.sizeBytes, videos.first().sizeBytes)))
                )
            }
            val rest = 1f - top.sumOf { it.sizeBytes }.toFloat() / total
            if (rest > 0.004f) Spacer(Modifier.weight(rest))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (videos.size > 10) "${videos.size} video · en büyük 10 tanesi yerin %${top.sumOf { it.sizeBytes } * 100 / total} kadarını kaplıyor"
            else "${videos.size} video, büyükten küçüğe",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Karekök ölçek: tek bir dev video diğer bütün çubukları görünmez yapmasın. */
private fun ratio(size: Long, max: Long) = sqrt(size.toFloat() / max)

@Composable
private fun VideoRow(video: Video, max: Long, onClick: () -> Unit) {
    val fraction = ratio(video.sizeBytes, max)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Thumbnail(video.uri, Modifier.size(width = 124.dp, height = 80.dp))
            if (video.durationMs > 0) Text(
                formatDuration(video.durationMs),
                Modifier.align(Alignment.BottomEnd).padding(5.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall, color = Color.White,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(formatSize(video.sizeBytes), style = MaterialTheme.typography.titleLarge)
            Text(video.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                listOfNotNull(
                    formatResolution(video.width, video.height),
                    if (video.isOutput) "Sıkıştırılmış" else video.folder,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth(fraction.coerceAtLeast(0.02f)).height(4.dp).background(heat(fraction), CircleShape))
        }
    }
}

@Composable
private fun Notice(icon: Int, title: String, body: String, onClick: () -> Unit) {
    Surface(
        onClick, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** İş varken alttan çıkan çubuk; İşlemler ekranını açar. */
@Composable
private fun JobsBar(jobs: List<Job>, modifier: Modifier, onClick: () -> Unit) {
    val running = jobs.find { it.state is JobState.Running }
    val waiting = jobs.count { it.state is JobState.Queued }
    AnimatedVisibility(jobs.isNotEmpty(), modifier) {
        Surface(
            onClick, Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary, shadowElevation = 6.dp,
        ) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val state = running?.state as? JobState.Running
                Icon(painterResource(if (running != null) R.drawable.ic_compress else R.drawable.ic_done), null, Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (running != null) "Sıkıştırılıyor" + (if (waiting > 0) " · $waiting sırada" else "") else "İşlemler",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        running?.video?.name ?: "${jobs.count { it.state.finished }} işlem bitti",
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (state != null) Text("%${state.percent}", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}
