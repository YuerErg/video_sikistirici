package com.yuererg.videokucultucu.core

import android.content.Context
import android.net.Uri
import android.util.Log
import com.yuererg.videokucultucu.data.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.math.max

class X265Exception(message: String) : Exception(message)

/**
 * "En iyi sıkıştırma": telefonun donanımı yerine işlemcide çalışan x265.
 * FFmpeg ayrı bir süreç olarak çalışır; çökerse uygulama etkilenmez, iptalde süreç öldürülür.
 */
class X265(private val context: Context) {

    suspend fun run(video: Video, src: SourceInfo, plan: Plan, output: File, onProgress: (Float) -> Unit) {
        val direct = readablePath(video)
        val copy = if (direct == null) File(output.path + ".kaynak") else null
        try {
            withContext(Dispatchers.IO) { copy?.let { copySource(video.uri, src, plan, it) } }
            encode(direct ?: copy!!.path, src, plan, output, video.takenAtMs, onProgress)
        } finally {
            copy?.delete()
        }
    }

    /** FFmpeg dosyayı yoluyla açar. Android 10'da galeri dosyaları yoldan okunamaz; o zaman kopyalanır. */
    private fun readablePath(video: Video): String? {
        val path = (if (video.uri.scheme == "file") video.uri.path else video.path) ?: return null
        return path.takeIf { runCatching { File(it).inputStream().use { s -> s.read() >= 0 } }.getOrDefault(false) }
    }

    private suspend fun copySource(uri: Uri, src: SourceInfo, plan: Plan, target: File) = coroutineScope {
        if (target.parentFile!!.usableSpace < src.sizeBytes + plan.estimatedBytes * 2) {
            throw IOException("Telefonda yeterli boş yer yok")
        }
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

    private suspend fun encode(
        input: String, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long, onProgress: (Float) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val errors = File(output.path + ".txt")
        val process = ProcessBuilder(command(input, src, plan, output, takenAtMs)).redirectError(errors).start()
        try {
            coroutineScope {
                // Okuma engelleyicidir; iptalde süreç öldürülünce okuma da biter.
                val killer = launch { try { awaitCancellation() } finally { process.destroyForcibly() } }
                process.inputStream.bufferedReader().forEachLine { line ->
                    val us = line.substringAfter("out_time_us=", "").toLongOrNull() ?: return@forEachLine
                    val fraction = (us / 1000f / src.durationMs).coerceIn(0f, 1f)
                    launch(Dispatchers.Main) { onProgress(fraction * 100) }
                }
                val code = process.waitFor()
                ensureActive()
                killer.cancel()
                if (code != 0) {
                    val log = errors.readText().trim()
                    Log.e(TAG, "FFmpeg $code ile bitti: $log")
                    throw if ("No space left" in log) IOException("Telefonda yeterli boş yer yok")
                    else X265Exception("Bu video işlenemedi (x265: ${log.lines().last().takeLast(120).ifBlank { "kod $code" }})")
                }
            }
        } finally {
            process.destroyForcibly()
            errors.delete()
        }
    }

    private fun command(input: String, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long) = buildList {
        add(program(context).path)
        addAll(listOf("-hide_banner", "-nostdin", "-y", "-v", "error", "-nostats", "-progress", "pipe:1"))
        addAll(listOf("-i", input, "-map", "0:V:0", "-map", "0:a:0?", "-map_metadata", "0"))
        // 10 bit (HDR) kaynak 10 bit kalır, diğerleri her telefonda oynayan 8 bit 4:2:0 olur.
        addAll(listOf("-vf", "format=pix_fmts=yuv420p|yuv420p10le"))
        addAll(listOf("-c:v", "libx265", "-preset", plan.x265Speed!!, "-crf", plan.crf!!.toString()))
        addAll(listOf("-maxrate", "${plan.videoBitrate}", "-bufsize", "${plan.videoBitrate}"))
        // Bir çekirdek boş kalsın ki telefon bu sırada kullanılabilsin.
        val pools = max(1, Runtime.getRuntime().availableProcessors() - 1)
        addAll(listOf("-x265-params", "log-level=error:pools=$pools", "-tag:v", "hvc1"))
        if (src.audioMime == "audio/mp4a-latm") addAll(listOf("-c:a", "copy"))
        else addAll(listOf("-c:a", "aac", "-b:a", "192k"))
        if (takenAtMs > 0) addAll(listOf("-metadata", "creation_time=${Instant.ofEpochMilli(takenAtMs)}"))
        addAll(listOf("-movflags", "+faststart", "-f", "mp4", output.path))
    }

    companion object {
        private const val TAG = "X265"

        private fun program(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

        /** Program yalnızca 64 bit ARM telefonlar için paketlenir. */
        fun available(context: Context) = program(context).canExecute()
    }
}
