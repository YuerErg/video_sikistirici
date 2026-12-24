package com.yuererg.videokucultucu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.Options
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import com.yuererg.videokucultucu.core.SourceInfo
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatResolution
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.Shares
import com.yuererg.videokucultucu.data.Video
import kotlin.math.roundToInt

@Composable
fun DetailScreen(model: AppViewModel, video: Video) {
    val holder = rememberPlayer(listOf(video.uri), autoPlay = false)
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    BackHandler(fullscreen) { fullscreen = false }
    if (fullscreen) FullscreenMode(holder.landscape)

    Column(Modifier.fillMaxSize().then(if (fullscreen) Modifier else Modifier.statusBarsPadding())) {
        if (!fullscreen) TopBar(video.name, model::back)
        VideoSurface(
            holder, fullscreen, { fullscreen = it },
            if (fullscreen) Modifier.fillMaxWidth().weight(1f)
            else Modifier.fillMaxWidth().height(if (holder.landscape) 232.dp else 320.dp),
        )
        if (!fullscreen) Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            val result = model.options
            Text(formatSize(video.sizeBytes), style = MaterialTheme.typography.headlineMedium)
            Text(
                describe(video, result?.getOrNull()?.source),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            when {
                result == null -> Box(Modifier.fillMaxWidth().height(160.dp), Alignment.Center) { CircularProgressIndicator() }
                result.isFailure -> Text(
                    "Bu dosya okunamadı; bozuk ya da desteklenmeyen bir biçimde olabilir.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error,
                )
                else -> OptionList(video, result.getOrThrow()) { preset, plan ->
                    holder.player.pause()
                    model.start(video, result.getOrThrow().source, preset, plan)
                }
            }
        }
    }
}

private fun describe(video: Video, source: SourceInfo?): String = listOfNotNull(
    formatDuration(source?.durationMs ?: video.durationMs),
    formatResolution(source?.width ?: video.width, source?.height ?: video.height),
    source?.let { "${it.fps.roundToInt()} fps" },
    source?.videoMime?.let {
        when (it) {
            "video/avc" -> "H.264"
            "video/hevc" -> "H.265"
            "video/av01" -> "AV1"
            "video/x-vnd.on2.vp9" -> "VP9"
            "video/dolby-vision" -> "Dolby Vision"
            else -> it.substringAfter('/').uppercase()
        }
    },
    "HDR".takeIf { source?.isHdr == true },
).joinToString(" · ")

@Composable
private fun OptionList(video: Video, options: Options, onStart: (Preset, Plan?) -> Unit) {
    val context = LocalContext.current
    val src = options.source
    val jobs by Jobs.list.collectAsStateWithLifecycle()
    val action = if (jobs.any { it.inQueue && !it.state.finished }) "Sıraya ekle" else "Başlat"
    var bestOpen by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val ready = src.sizeBytes <= Planner.SHARE_LIMIT
        val problem = Planner.shareProblem(src)
        val hdr = remember(src) { if (!src.isHdr) "" else if (Probe.keepsHdr(src)) ". HDR korunur" else ". Bu telefon HDR kodlayamadığı için renkler normale çevrilir" }
        val parts = if (ready || problem != null) 1 else Planner.shareParts(src)
        Option(
            R.drawable.ic_share, "Paylaşmaya Hazırla",
            when {
                problem != null -> problem
                ready -> "Zaten 100 MB'ın altında. Hiç dokunulmadan paylaşılır"
                parts > 1 -> "Uzun video: her biri 100 MB altında en az $parts parçaya bölünür$hdr"
                else -> "100 MB altına indirir. Kaliteyi en az bozan ayarı ölçerek bulur$hdr"
            },
            if (problem != null) null else if (ready) formatSize(src.sizeBytes) else if (parts > 1) "$parts × 100 MB" else "≤ 100 MB",
            enabled = problem == null,
        ) {
            if (ready) Shares.send(context, listOf(video.uri), audio = false, remember = false) else onStart(Preset.SHARE, null)
        }

        Surface({ bestOpen = !bestOpen }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                OptionContent(
                    R.drawable.ic_best, "En iyi sıkıştırma",
                    "En yüksek kalite, en küçük dosya. Çok uzun sürer, ekran kapalıyken de devam eder", null,
                )
                AnimatedVisibility(bestOpen) {
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BestButton("1080p", options.plans.getValue(Preset.BEST_1080), src, action, Modifier.weight(1f).fillMaxHeight()) { onStart(Preset.BEST_1080, it) }
                        BestButton("Kaynak", options.plans.getValue(Preset.BEST), src, action, Modifier.weight(1f).fillMaxHeight()) { onStart(Preset.BEST, it) }
                    }
                }
            }
        }

        val audio = options.plans.getValue(Preset.AUDIO)
        val audioPlan = (audio as? PlanResult.Ok)?.plan
        Option(
            R.drawable.ic_audio, "Sadece sesi çıkar",
            when {
                audio is PlanResult.Impossible -> audio.reason
                audioPlan?.audioBitrate == null -> "Orijinal ses, hiç bozulmadan Müzik klasörüne kaydedilir"
                else -> "Yüksek kalite M4A olarak Müzik klasörüne kaydedilir"
            },
            audioPlan?.let { "≈ ${formatSize(it.estimatedBytes)}" }, enabled = audioPlan != null,
        ) { onStart(Preset.AUDIO, audioPlan) }

        Text(
            "Orijinal video sen silmedikçe kalır.",
            Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Option(icon: Int, title: String, body: String, size: String?, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick, Modifier.alpha(if (enabled) 1f else 0.55f), enabled = enabled,
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
    ) { OptionContent(icon, title, body, size) }
}

@Composable
private fun OptionContent(icon: Int, title: String, body: String, size: String?) {
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(46.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (size != null) {
            Spacer(Modifier.width(10.dp))
            Text(size, style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** Sonuç sabit kalitede üretildiği için boyut önceden bilinemez; yazan değer üst sınırdır. */
@Composable
private fun BestButton(label: String, result: PlanResult, src: SourceInfo, action: String, modifier: Modifier, onAdd: (Plan) -> Unit) {
    val plan = (result as? PlanResult.Ok)?.plan
    Surface(
        { plan?.let(onAdd) }, modifier.alpha(if (plan == null) 0.45f else 1f), enabled = plan != null,
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            when (result) {
                is PlanResult.Impossible -> Text(result.reason, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                is PlanResult.Ok -> {
                    val percent = 100 - result.plan.estimatedBytes * 100 / src.sizeBytes.coerceAtLeast(1)
                    Text(
                        "≤ ${formatSize(result.plan.estimatedBytes)}" + if (percent > 0) "\nen az %$percent küçük" else "",
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                    )
                    Text(action, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
