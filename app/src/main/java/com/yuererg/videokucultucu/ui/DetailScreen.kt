package com.yuererg.videokucultucu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.Options
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.SourceInfo
import com.yuererg.videokucultucu.core.formatDuration
import com.yuererg.videokucultucu.core.formatResolution
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.Video
import kotlin.math.roundToInt

@Composable
fun DetailScreen(model: AppViewModel, video: Video) {
    val holder = rememberPlayer(video.uri, autoPlay = false)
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
                else -> OptionList(result.getOrThrow()) { source, plan ->
                    holder.player.pause()
                    model.start(video, source, plan)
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
private fun OptionList(options: Options, onStart: (SourceInfo, Plan) -> Unit) {
    var whatsappOpen by rememberSaveable { mutableStateOf(false) }
    val src = options.source
    val start = { plan: Plan -> onStart(src, plan) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            { whatsappOpen = !whatsappOpen }, shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column {
                OptionContent(R.drawable.ic_chat, "WhatsApp'a uygun", "Dosya sınırını sen seç: 100 MB ya da 64 MB", null)
                AnimatedVisibility(whatsappOpen) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LimitButton("100 MB altı", options.plans.getValue(Preset.WHATSAPP_100), src, start, Modifier.weight(1f))
                        LimitButton("64 MB altı", options.plans.getValue(Preset.WHATSAPP_64), src, start, Modifier.weight(1f))
                    }
                }
            }
        }
        Option(
            R.drawable.ic_hd, "720p",
            if (src.shortSide > 720) "Çözünürlüğü 720p'ye indirir" else "Video zaten ${src.shortSide}p; çözünürlük aynı kalır",
            options.plans.getValue(Preset.P720), src, start,
        )
        Option(
            R.drawable.ic_quality, "Kalite kayıpsız",
            "Çözünürlük aynı kalır, kalite farkı gözle seçilmez",
            options.plans.getValue(Preset.OPTIMAL), src, start,
        )
        Option(
            R.drawable.ic_best, "En iyi sıkıştırma",
            "x265 ile en iyi kalite/boyut. Çok yavaştır, telefonu şarja tak",
            options.plans.getValue(Preset.BEST), src, start,
        )
        Option(
            R.drawable.ic_audio, "Sadece sesi çıkar",
            "Müzik klasörüne M4A olarak kaydeder",
            options.plans.getValue(Preset.AUDIO), src, start,
        )
        Text(
            "Orijinal video sen silmedikçe kalır. Boyutlar tahminidir.",
            Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Option(icon: Int, title: String, body: String, result: PlanResult, src: SourceInfo, onStart: (Plan) -> Unit) {
    val plan = (result as? PlanResult.Ok)?.plan
    Surface(
        { plan?.let(onStart) }, Modifier.alpha(if (plan == null) 0.55f else 1f), enabled = plan != null,
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        OptionContent(
            icon, title,
            when {
                result is PlanResult.Impossible -> result.reason
                plan?.lowGain == true && plan.preset != Preset.AUDIO -> "Bu video zaten küçük, kazanç az olur"
                else -> body
            },
            plan?.let { it to src },
        )
    }
}

@Composable
private fun OptionContent(icon: Int, title: String, body: String, estimate: Pair<Plan, SourceInfo>?) {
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
        if (estimate != null) {
            val (plan, src) = estimate
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                val sign = if (plan.crf != null) "≤" else "≈"
                Text("$sign ${formatSize(plan.estimatedBytes)}", style = MaterialTheme.typography.titleSmall)
                saving(plan, src)?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private fun saving(plan: Plan, src: SourceInfo): String? {
    if (plan.preset == Preset.AUDIO) return null
    val percent = 100 - plan.estimatedBytes * 100 / src.sizeBytes.coerceAtLeast(1)
    return if (percent > 0) (if (plan.crf != null) "en az %$percent küçük" else "%$percent daha küçük") else null
}

@Composable
private fun LimitButton(label: String, result: PlanResult, src: SourceInfo, onStart: (Plan) -> Unit, modifier: Modifier) {
    val plan = (result as? PlanResult.Ok)?.plan
    Surface(
        { plan?.let(onStart) }, modifier.alpha(if (plan == null) 0.55f else 1f), enabled = plan != null,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                when {
                    result is PlanResult.Impossible -> result.reason
                    plan!!.lowQuality -> "≈ ${formatSize(plan.estimatedBytes)}, düşük kalite"
                    else -> "≈ ${formatSize(plan.estimatedBytes)}, ${plan.shortSide ?: src.shortSide}p"
                },
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            )
        }
    }
}
