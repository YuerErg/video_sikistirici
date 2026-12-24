package com.yuererg.videokucultucu.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatResolution
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.OutputItem

private enum class Kind(val label: String) { ALL("Tümü"), VIDEO("Videolar"), AUDIO("Sesler") }

/** Uygulamanın ürettiği videolar ve sesler, yeniden eskiye. */
@Composable
fun HistoryScreen(model: AppViewModel, listState: LazyListState) {
    val context = LocalContext.current
    var kind by rememberSaveable { mutableStateOf(Kind.ALL) }
    val deleteOriginal = rememberDeleteOriginal(model::refresh)
    val shown = model.outputs.filter { kind == Kind.ALL || it.audio == (kind == Kind.AUDIO) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(), state = listState,
        contentPadding = PaddingValues(bottom = 110.dp),
    ) {
        item(key = "baslik") {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) {
                Text("Küçültülenler", style = MaterialTheme.typography.headlineMedium)
                if (model.outputs.isNotEmpty()) Text(
                    "${model.outputs.size} dosya · ${formatSize(model.outputs.sumOf { it.sizeBytes })}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Kind.entries.forEach { k ->
                        FilterChip(kind == k, { kind = k }, { Text(k.label, style = MaterialTheme.typography.titleSmall) })
                    }
                }
            }
        }
        if (shown.isEmpty() && model.scannedOnce) item(key = "bos") {
            Text(
                when (kind) {
                    Kind.ALL -> "Küçülttüğün videolar ve çıkardığın sesler burada görünecek."
                    Kind.VIDEO -> "Henüz küçültülmüş video yok."
                    Kind.AUDIO -> "Henüz çıkarılmış ses yok."
                },
                Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(shown, key = { it.key }) { item ->
            OutputRow(
                item,
                onPlay = { model.play(item.uri, item.name) },
                onShare = { context.shareMedia(item.uri, item.audio) },
                onDeleteOriginal = { deleteOriginal(item) },
            )
        }
    }
}

fun Context.shareMedia(uri: Uri, audio: Boolean) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(if (audio) "audio/mp4" else "video/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(send, "Paylaş"))
}

@Composable
private fun OutputRow(item: OutputItem, onPlay: () -> Unit, onShare: () -> Unit, onDeleteOriginal: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.audio) Box(
                Modifier.size(96.dp, 64.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_audio), null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            } else Thumbnail(item.uri, Modifier.size(96.dp, 64.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(formatSize(item.sizeBytes), style = MaterialTheme.typography.titleMedium)
                Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    listOfNotNull(
                        item.durationMs.takeIf { it > 0 }?.let(::formatDuration),
                        formatResolution(item.width, item.height),
                        item.record?.takeIf { !item.audio }?.let { "önceki ${formatSize(it.originalSize)}" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconAction(R.drawable.ic_share, "Paylaş", onShare)
        }
        if (item.canDeleteOriginal) DeleteOriginalButton(
            item.record!!.originalSize, onDeleteOriginal, Modifier.padding(start = 110.dp, top = 6.dp),
        )
    }
}

@Composable
fun DeleteOriginalButton(originalSize: Long, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick, modifier.heightIn(min = 44.dp), shape = MaterialTheme.shapes.small) {
        Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text(
            "Orijinali sil (${formatSize(originalSize)})",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error,
        )
    }
}
