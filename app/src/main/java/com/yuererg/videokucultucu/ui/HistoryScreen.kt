package com.yuererg.videokucultucu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatResolution
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.OutputGroup
import com.yuererg.videokucultucu.data.OutputItem
import com.yuererg.videokucultucu.data.Shares
import com.yuererg.videokucultucu.data.grouped
import com.yuererg.videokucultucu.data.mediaKey

private enum class Kind(val label: String, val matches: (OutputItem) -> Boolean) {
    ALL("Tümü", { true }),
    /** Paylaşmaya hazırlananlar ve eski seçeneklerle (WhatsApp, 720p, Kalite) küçültülenler. */
    SHARE("Paylaşım", { it.isShare }),
    VIDEO("Videolar", { it.isBest }),
    AUDIO("Ses", { it.audio }),
}

/** Uygulamanın ürettiği videolar ve sesler, yeniden eskiye. */
@Composable
fun HistoryScreen(model: AppViewModel, listState: LazyListState) {
    val context = LocalContext.current
    var kind by rememberSaveable { mutableStateOf(Kind.ALL) }
    val shareVersion by Shares.version.collectAsStateWithLifecycle()
    val shared = remember(shareVersion) { Shares.shared(context) }
    val deleteOriginals = rememberDeleteOriginals(model::refresh)
    val deleteCompressed = rememberDeleteCompressed(model::refresh)
    val shown = remember(model.outputs, kind) {
        model.outputs.filter(kind.matches).grouped()
    }
    val deletable = remember(model.outputs) { model.outputs.filter { it.canDeleteOriginal }.distinctBy { it.record!!.original } }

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
                if (deletable.size > 1 && (kind == Kind.ALL || kind == Kind.VIDEO)) OutlinedButton(
                    { deleteOriginals(deletable) }, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.small,
                ) {
                    Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Biten orijinalleri sil (${deletable.size} video, ${formatSize(deletable.sumOf { it.record!!.originalSize })})",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Kind.SHARE -> "Henüz paylaşım videosu yok."
                    Kind.VIDEO -> "Henüz en iyi sıkıştırma ile küçültülmüş video yok."
                    Kind.AUDIO -> "Henüz çıkarılmış ses yok."
                },
                Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(shown, key = { it.first.key }) { group ->
            OutputRow(
                group, wasShared = group.uris.all { it.mediaKey in shared },
                onPlay = { model.play(group.uris, group.first.name) },
                onShare = { Shares.send(context, group.uris, group.first.audio, remember = group.first.isShare) },
                onDeleteOriginal = { deleteOriginals(listOf(group.first)) },
                onDeleteCompressed = { deleteCompressed(group.items) },
            )
        }
    }
}

@Composable
private fun OutputRow(
    group: OutputGroup, wasShared: Boolean,
    onPlay: () -> Unit, onShare: () -> Unit, onDeleteOriginal: () -> Unit, onDeleteCompressed: () -> Unit,
) {
    val item = group.first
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
                Text(formatSize(group.sizeBytes), style = MaterialTheme.typography.titleMedium)
                Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    listOfNotNull(
                        "${group.items.size} parça".takeIf { group.items.size > 1 },
                        group.items.sumOf { it.durationMs }.takeIf { it > 0 }?.let(::formatDuration),
                        formatResolution(item.width, item.height),
                        item.record?.takeIf { !item.audio }?.let { "önceki ${formatSize(it.originalSize)}" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconAction(R.drawable.ic_share, "Paylaş", onShare)
        }
        val below = Modifier.padding(start = 110.dp, top = 6.dp)
        if (item.canDeleteOriginal) DeleteOriginalButton(item.record!!.originalSize, onDeleteOriginal, below)
        else if (item.isShare && wasShared) DeleteCompressedButton(onDeleteCompressed, below)
    }
}

@Composable
fun DeleteOriginalButton(originalSize: Long, onClick: () -> Unit, modifier: Modifier = Modifier) =
    DeleteButton("Orijinali sil (${formatSize(originalSize)})", onClick, modifier)

@Composable
fun DeleteCompressedButton(onClick: () -> Unit, modifier: Modifier = Modifier) = DeleteButton("Sıkıştırılmışı sil", onClick, modifier)

@Composable
private fun DeleteButton(label: String, onClick: () -> Unit, modifier: Modifier) {
    OutlinedButton(onClick, modifier.heightIn(min = 44.dp), shape = MaterialTheme.shapes.small) {
        Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
    }
}
