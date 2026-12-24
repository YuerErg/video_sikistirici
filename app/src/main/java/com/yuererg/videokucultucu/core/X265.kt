package com.yuererg.videokucultucu.core

import android.content.Context
import android.net.Uri
import com.yuererg.videokucultucu.data.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant

class X265Exception(message: String) : Exception(message)

/** FFmpeg dosyayı yoluyla açar. Android 10'da galeri dosyaları yoldan okunamaz; o zaman null döner. */
fun readablePath(video: Video): String? {
    val path = (if (video.uri.scheme == "file") video.uri.path else video.path) ?: return null
    return path.takeIf { runCatching { File(it).inputStream().use { s -> s.read() >= 0 } }.getOrDefault(false) }
}

/** "En iyi sıkıştırma": telefonun donanımı yerine işlemcide, bütün çekirdeklerde çalışan x265. */
class X265(private val context: Context) {

    /** @param onProgress yüzde ve duraklamalar hariç geçen süre (ms) */
    suspend fun run(
        video: Video, src: SourceInfo, plan: Plan, output: File, paused: StateFlow<Boolean>? = null,
        onProgress: suspend (Float, Long) -> Unit,
    ) {
        val direct = readablePath(video)
        val copy = if (direct == null) File(output.path + ".kaynak") else null
        try {
            copy?.let { copySource(video.uri, src, plan, it) }
            encode(direct ?: copy!!.path, src, plan, output, video.takenAtMs, paused, onProgress)
        } finally {
            copy?.delete()
        }
    }

    private suspend fun copySource(uri: Uri, src: SourceInfo, plan: Plan, target: File) = withContext(Dispatchers.IO) {
        if (target.parentFile!!.usableSpace < src.sizeBytes + plan.estimatedBytes * 2) {
            throw IOException("Telefonda yeterli boş yer yok")
        }
        coroutineScope {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
    }

    private suspend fun encode(
        input: String, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long,
        paused: StateFlow<Boolean>?, onProgress: suspend (Float, Long) -> Unit,
    ) {
        try {
            Ffmpeg.run(context, arguments(input, src, plan, output, takenAtMs), paused) { tail, activeMs ->
                val us = tail.substringAfterLast("out_time_us=", "").substringBefore('\n').trim().toLongOrNull()
                if (us != null) onProgress((us / 1000f / src.durationMs * 100).coerceIn(0f, 100f), activeMs)
            }
        } catch (e: FfmpegException) {
            throw if ("No space left" in e.log) IOException("Telefonda yeterli boş yer yok")
            else X265Exception("Bu video işlenemedi (x265: ${e.log.lines().last().takeLast(120).ifBlank { "kod ${e.code}" }})")
        }
    }

    private fun arguments(input: String, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long) = buildList {
        addAll(listOf("-hide_banner", "-nostdin", "-y", "-v", "error", "-nostats", "-stats_period", "1", "-progress", "pipe:1"))
        addAll(listOf("-i", input, "-map", "0:V:0", "-map", "0:a:0?", "-map_metadata", "0"))
        // Kısa kenar küçülür, en-boy oranı korunur.
        val scale = plan.shortSide?.let { "scale=w='if(lt(iw,ih),$it,-2)':h='if(lt(iw,ih),-2,$it)':flags=lanczos," }.orEmpty()
        // 10 bit (HDR) kaynak 10 bit kalır, diğerleri her telefonda oynayan 8 bit 4:2:0 olur.
        addAll(listOf("-vf", scale + "format=pix_fmts=yuv420p|yuv420p10le"))
        addAll(listOf("-c:v", "libx265", "-preset", plan.x265Speed!!, "-crf", plan.crf!!.toString()))
        addAll(listOf("-maxrate", "${plan.videoBitrate}", "-bufsize", "${plan.videoBitrate}"))
        val pools = Runtime.getRuntime().availableProcessors()
        addAll(listOf("-x265-params", "log-level=error:pools=$pools", "-tag:v", "hvc1"))
        if (src.audioMime == "audio/mp4a-latm") addAll(listOf("-c:a", "copy"))
        else addAll(listOf("-c:a", "aac", "-b:a", "256k"))
        if (takenAtMs > 0) addAll(listOf("-metadata", "creation_time=${Instant.ofEpochMilli(takenAtMs)}"))
        addAll(listOf("-movflags", "+faststart", "-f", "mp4", output.path))
    }
}
