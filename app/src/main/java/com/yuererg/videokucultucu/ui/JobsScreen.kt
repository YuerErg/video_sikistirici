package com.yuererg.videokucultucu.ui

import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.Job
import com.yuererg.videokucultucu.core.JobState
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.OutputItem

@Composable
fun JobsScreen(model: AppViewModel, jobs: List<Job>) {
    val context = LocalContext.current
    val deleteOriginal = rememberDeleteOriginal(model::refresh)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("İşlemler", model::back) {
            if (jobs.any { it.state.finished }) TextButton(Jobs::clearFinished) {
                Text("Bitenleri temizle", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (jobs.isEmpty()) Text(
            "Henüz işlem yok. Listeden bir video seçip küçültmeye başlayabilirsin.",
            Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(
            Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(jobs, key = { it.id }) { job ->
                val done = job.state as? JobState.Done
                val output = done?.let { d ->
                    model.outputs.find { it.audio == (job.plan.preset == Preset.AUDIO) && it.uri.lastPathSegment == d.uri.lastPathSegment }
                }
                JobCard(
                    job, output, Modifier.animateItem(),
                    onCancel = { Jobs.cancel(context, job.id) },
                    onPlay = { model.play(it, job.video.name) },
                    onShare = { context.shareMedia(it, job.plan.preset == Preset.AUDIO) },
                    onDeleteOriginal = { output?.let(deleteOriginal) },
                )
            }
        }
    }
}

@Composable
private fun JobCard(
    job: Job, output: OutputItem?, modifier: Modifier,
    onCancel: () -> Unit, onPlay: (Uri) -> Unit, onShare: (Uri) -> Unit, onDeleteOriginal: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Orijinal silinse de küçük resim kalsın diye biten işte yeni dosya kullanılır.
                Thumbnail(output?.takeIf { !it.audio }?.uri ?: job.video.uri, Modifier.size(64.dp, 48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(job.video.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(job.plan.preset.title, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (!job.state.finished) IconAction(R.drawable.ic_close, "İptal", onCancel)
            }
            Spacer(Modifier.height(14.dp))
            when (val s = job.state) {
                JobState.Queued -> Status(R.drawable.ic_wait, "Sırada bekliyor", muted)
                is JobState.Running -> Progress(s)
                is JobState.Done -> {
                    if (job.plan.preset == Preset.AUDIO) {
                        Status(R.drawable.ic_done, "Ses kaydedildi · ${formatSize(s.sizeBytes)}", MaterialTheme.colorScheme.primary)
                    } else BeforeAfter(job.source.sizeBytes, s.sizeBytes)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ onShare(s.uri) }, Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                            ButtonLabel(R.drawable.ic_share, "Paylaş")
                        }
                        FilledTonalButton({ onPlay(s.uri) }, Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                            ButtonLabel(R.drawable.ic_play, "Oynat")
                        }
                    }
                    if (output?.canDeleteOriginal == true) {
                        DeleteOriginalButton(job.source.sizeBytes, onDeleteOriginal, Modifier.fillMaxWidth().padding(top = 10.dp))
                    } else if (output?.record != null && !output.audio) {
                        Spacer(Modifier.height(12.dp))
                        Status(R.drawable.ic_delete, "Orijinal video artık telefonda yok", muted)
                    }
                }
                JobState.NoGain -> Status(
                    R.drawable.ic_done, "Video zaten yeterince küçük. Yeni dosya daha küçük çıkmadığı için kaydedilmedi.", muted,
                )
                is JobState.Failed -> Status(R.drawable.ic_error, s.message, MaterialTheme.colorScheme.error)
                JobState.Cancelled -> Status(R.drawable.ic_close, "İptal edildi", muted)
            }
        }
    }
}

@Composable
private fun ButtonLabel(icon: Int, text: String) {
    Icon(painterResource(icon), null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Status(icon: Int, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun Progress(state: JobState.Running) {
    val width by animateFloatAsState(state.percent / 100f, label = "ilerleme")
    Row(verticalAlignment = Alignment.Bottom) {
        Text("%${state.percent}", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        Text(
            when {
                state.pass > 1 -> "Yeniden deneniyor (${state.pass}. tur)"
                state.secondsLeft != null -> "Kalan süre ${formatDuration(state.secondsLeft * 1000)}"
                else -> "Süre hesaplanıyor"
            },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(10.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)) {
        Box(Modifier.fillMaxWidth(width).height(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
    }
}

/** Aynı ölçekte iki çubuk: önce ve sonra. */
@Composable
private fun BeforeAfter(before: Long, after: Long) {
    val fraction = (after.toFloat() / before).coerceIn(0.02f, 1f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${formatSize(before - after)} daha az", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Text("%${100 - after * 100 / before} küçüldü", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Spacer(Modifier.height(12.dp))
    SizeBar("Önce", before, 1f, MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(6.dp))
    SizeBar("Sonra", after, fraction, MaterialTheme.colorScheme.primary)
}

@Composable
private fun SizeBar(label: String, bytes: Long, fraction: Float, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f)) { Box(Modifier.fillMaxWidth(fraction).height(10.dp).background(color, CircleShape)) }
        Text(
            formatSize(bytes), Modifier.width(76.dp).padding(start = 10.dp),
            style = MaterialTheme.typography.labelMedium, maxLines = 1,
        )
    }
}
