package com.yuererg.videokucultucu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.CompressService
import com.yuererg.videokucultucu.core.Hold
import com.yuererg.videokucultucu.core.Job
import com.yuererg.videokucultucu.core.JobState
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.OutputItem
import com.yuererg.videokucultucu.data.Shares
import com.yuererg.videokucultucu.data.mediaKey

private fun Context.batteryRestricted() =
    !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

@SuppressLint("BatteryLife")
private fun Context.askBatteryExemption() {
    runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))) }
        .onFailure { runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
}

@Composable
fun JobsScreen(model: AppViewModel, jobs: List<Job>) {
    val context = LocalContext.current
    val hold by Jobs.hold.collectAsStateWithLifecycle()
    val started by Jobs.started.collectAsStateWithLifecycle()
    val shareVersion by Shares.version.collectAsStateWithLifecycle()
    val shared = remember(shareVersion) { Shares.shared(context) }
    val deleteOriginals = rememberDeleteOriginals(model::refresh)
    val deleteCompressed = rememberDeleteCompressed(model::refresh)
    var restricted by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        restricted = context.batteryRestricted()
        onPauseOrDispose { }
    }

    // Sıra ilk kez çalışınca, gece durmaması için pil kısıtlamasını kaldırma penceresi açılır.
    LaunchedEffect(started) {
        if (started && context.batteryRestricted() && Jobs.firstBatteryQuestion()) context.askBatteryExemption()
    }

    val active = jobs.filter { !it.state.finished && !it.inQueue }
    val queue = jobs.filter { !it.state.finished && it.inQueue }
    val finished = jobs.filter { it.state.finished }.asReversed()
    val outputs = remember(model.outputs) { model.outputs.associateBy { (if (it.audio) "a" else "v") + it.uri.mediaKey } }
    fun outputsOf(job: Job): List<OutputItem> = (job.state as? JobState.Done)?.uris.orEmpty()
        .mapNotNull { outputs[(if (job.preset == Preset.AUDIO) "a" else "v") + it.mediaKey] }
    val deletable = finished.flatMap(::outputsOf).filter { it.canDeleteOriginal }.distinctBy { it.record!!.original }

    val listState = rememberLazyListState()
    var dragged by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    /** Parmağın altındaki sıraya geçer; kart parmakla birlikte kalsın diye kayma düzeltilir. */
    fun drag(id: Long, dy: Float) {
        dragOffset += dy
        val visible = listState.layoutInfo.visibleItemsInfo
        val me = visible.find { it.key == id } ?: return
        val center = me.offset + me.size / 2 + dragOffset
        val waiting = Jobs.list.value.filter { it.inQueue && it.state is JobState.Queued }.map { it.id as Any }.toSet()
        val over = visible.find { it.key != id && it.key in waiting && center >= it.offset && center <= it.offset + it.size } ?: return
        val landing = if (over.offset > me.offset) over.offset + over.size - me.size else over.offset
        Jobs.move(id, over.key as Long)
        dragOffset += me.offset - landing
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("İşlemler", model::back) {
            if (finished.isNotEmpty()) TextButton(Jobs::clearFinished) {
                Text("Bitenleri temizle", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (jobs.isEmpty()) Text(
            "Henüz işlem yok. Listeden bir video seçerek ya da birkaçına basılı tutarak başlayabilirsin.",
            Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(
            Modifier.fillMaxSize().navigationBarsPadding(), state = listState,
            contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(active, key = { it.id }) { job ->
                ActiveCard(job, null, Modifier.animateItem()) { Jobs.cancel(job.id) }
            }
            if (queue.isNotEmpty()) item(key = "sira") {
                QueueHeader(
                    queue, hold, started, restricted,
                    onStart = Jobs::startQueue,
                    onPause = Jobs::pauseQueue,
                    onBattery = { context.askBatteryExemption() },
                )
            }
            items(queue, key = { it.id }) { job ->
                if (job.state is JobState.Running) {
                    ActiveCard(job, hold, Modifier.animateItem()) { Jobs.cancel(job.id) }
                } else {
                    val lifted = dragged == job.id
                    QueuedRow(
                        job,
                        if (lifted) Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset; shadowElevation = 12f }
                        else Modifier.animateItem(),
                        handle = Modifier.pointerInput(job.id) {
                            detectDragGestures(
                                onDragStart = { dragged = job.id; dragOffset = 0f },
                                onDragEnd = { dragged = null; Jobs.saveOrder() },
                                onDragCancel = { dragged = null; Jobs.saveOrder() },
                            ) { change, amount ->
                                change.consume()
                                drag(job.id, amount.y)
                            }
                        },
                        onRemove = { Jobs.cancel(job.id) },
                    )
                }
            }
            if (deletable.size > 1) item(key = "toplu-sil") {
                OutlinedButton(
                    { deleteOriginals(deletable) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = MaterialTheme.shapes.small,
                ) {
                    Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Biten orijinalleri sil (${deletable.size} video, ${formatSize(deletable.sumOf { it.record!!.originalSize })})",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            items(finished, key = { it.id }) { job ->
                val files = outputsOf(job)
                FinishedCard(
                    job, files,
                    wasShared = files.isNotEmpty() && files.all { it.uri.mediaKey in shared },
                    modifier = Modifier.animateItem(),
                    onPlay = { model.play(it, job.video.name) },
                    onShare = { Shares.send(context, it, job.preset == Preset.AUDIO, remember = job.preset == Preset.SHARE) },
                    onDeleteOriginal = { deleteOriginals(files) },
                    onDeleteCompressed = { deleteCompressed(files) },
                )
            }
        }
    }
}

@Composable
private fun QueueHeader(
    queue: List<Job>, hold: Hold?, started: Boolean, restricted: Boolean,
    onStart: () -> Unit, onPause: () -> Unit, onBattery: () -> Unit,
) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("Sıra · ${queue.size} video", style = MaterialTheme.typography.titleLarge)
        Text(
            when {
                !started && queue.any { it.state is JobState.Running } -> "Duraklatıldı. Devam edince kaldığı yerden sürer."
                !started -> "Başlat dediğinde sırayla sıkıştırılır. Ekranı kapatabilirsin."
                hold == Hold.BATTERY -> "Pil %${CompressService.BATTERY_FLOOR}'nin altında. Telefonu şarja takınca kaldığı yerden sürer."
                hold == Hold.SHARE -> "Paylaşım ya da ses işi bitince kaldığı yerden sürer."
                else -> "Çalışıyor. Ekranı kapatabilirsin."
            },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (started) FilledTonalButton(onPause, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) {
            ButtonLabel(R.drawable.ic_pause, "Duraklat")
        } else Button(onStart, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.small) {
            ButtonLabel(R.drawable.ic_play, if (queue.any { it.state is JobState.Running }) "Devam et" else "Başlat")
        }
        if (restricted) TextButton(onBattery) {
            Text("Pil kısıtlaması açık, gece durabilir. Kaldır", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun QueuedRow(job: Job, modifier: Modifier, handle: Modifier, onRemove: () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(start = 4.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_drag), "Sürükleyerek taşı", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Thumbnail(job.video.uri, Modifier.size(64.dp, 48.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(job.video.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    "${if (job.preset == Preset.BEST_1080) "1080p" else "Kaynak"} · ${formatSize(job.source.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconAction(R.drawable.ic_close, "Sıradan çıkar", onRemove)
        }
    }
}

@Composable
private fun CardFrame(job: Job, thumbnail: Uri, modifier: Modifier, onThumbnail: (() -> Unit)?, action: @Composable () -> Unit, body: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(
                    thumbnail,
                    Modifier.size(64.dp, 48.dp).then(if (onThumbnail != null) Modifier.clickable(onClickLabel = "Oynat", onClick = onThumbnail) else Modifier),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(job.video.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(job.preset.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                action()
            }
            Spacer(Modifier.height(14.dp))
            body()
        }
    }
}

@Composable
private fun ActiveCard(job: Job, hold: Hold?, modifier: Modifier, onCancel: () -> Unit) {
    CardFrame(job, job.video.uri, modifier, null, { IconAction(R.drawable.ic_close, "İptal", onCancel) }) {
        val state = job.state
        if (state is JobState.Running) Progress(state, hold)
        else Status(R.drawable.ic_wait, "Sırada bekliyor", MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FinishedCard(
    job: Job, files: List<OutputItem>, wasShared: Boolean, modifier: Modifier,
    onPlay: (List<Uri>) -> Unit, onShare: (List<Uri>) -> Unit, onDeleteOriginal: () -> Unit, onDeleteCompressed: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val done = job.state as? JobState.Done
    // Orijinal silinse de küçük resim kalsın diye biten işte yeni dosya kullanılır.
    val thumbnail = files.firstOrNull { !it.audio }?.uri ?: job.video.uri
    CardFrame(job, thumbnail, modifier, done?.let { { onPlay(it.uris) } }, {}) {
        when (val s = job.state) {
            is JobState.Done -> {
                val share = @Composable { m: Modifier ->
                    Button({ onShare(s.uris) }, m.heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                        ButtonLabel(R.drawable.ic_share, if (s.uris.size > 1) "${s.uris.size} parçayı paylaş" else "Paylaş")
                    }
                }
                when (job.preset) {
                    Preset.AUDIO -> Status(R.drawable.ic_done, "Ses kaydedildi · ${formatSize(s.sizeBytes)}", MaterialTheme.colorScheme.primary)
                    Preset.SHARE -> Status(
                        R.drawable.ic_done,
                        "Paylaşmaya hazır · ${formatSize(s.sizeBytes)}" +
                            if (s.uris.size > 1) "\n100 MB'da görüntü bozulacağı için ${s.uris.size} parçaya bölündü" else "",
                        MaterialTheme.colorScheme.primary,
                    )
                    else -> BeforeAfter(job.source.sizeBytes, s.sizeBytes)
                }
                Spacer(Modifier.height(16.dp))
                if (job.preset == Preset.SHARE) {
                    share(Modifier.fillMaxWidth())
                    if (wasShared) DeleteCompressedButton(onDeleteCompressed, Modifier.fillMaxWidth().padding(top = 10.dp))
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        share(Modifier.weight(1f))
                        FilledTonalButton({ onPlay(s.uris) }, Modifier.weight(1f).heightIn(min = 48.dp), shape = MaterialTheme.shapes.small) {
                            ButtonLabel(R.drawable.ic_play, "Oynat")
                        }
                    }
                    val output = files.firstOrNull()
                    if (output?.canDeleteOriginal == true) {
                        DeleteOriginalButton(job.source.sizeBytes, onDeleteOriginal, Modifier.fillMaxWidth().padding(top = 10.dp))
                    } else if (output?.record != null && output.isBest) {
                        Spacer(Modifier.height(12.dp))
                        Status(R.drawable.ic_delete, "Orijinal video artık telefonda yok", muted)
                    }
                }
            }
            JobState.NoGain -> Status(
                R.drawable.ic_done, "Video zaten yeterince küçük. Yeni dosya daha küçük çıkmadığı için kaydedilmedi.", muted,
            )
            is JobState.Failed -> Status(R.drawable.ic_error, s.message, MaterialTheme.colorScheme.error)
            else -> Status(R.drawable.ic_close, "İptal edildi", muted)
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
private fun Progress(state: JobState.Running, hold: Hold?) {
    val width by animateFloatAsState(state.percent / 100f, label = "ilerleme")
    Row(verticalAlignment = Alignment.Bottom) {
        Text("%${state.percent}", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
        Text(
            when {
                hold != null -> "Bekliyor"
                state.stage != null -> state.stage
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
