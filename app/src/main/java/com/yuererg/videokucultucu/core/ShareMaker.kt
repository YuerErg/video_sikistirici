package com.yuererg.videokucultucu.core

import android.content.Context
import android.net.Uri
import android.util.Log
import com.yuererg.videokucultucu.data.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * "Paylaşmaya Hazırla": her dosyayı 100 MB altına, orijinalden en az değişimle indirir.
 *
 * 1. 100 MB'a sığan en yüksek bit hızı hesaplanır.
 * 2. Videodan alınan iki kısa örnek, o bit hızıyla birkaç çözünürlük ve kare hızında gerçekten kodlanır.
 * 3. Her deneme, orijinal çözünürlük ve kare hızına geri getirilip orijinalle kare kare karşılaştırılır (SSIM).
 *    Bulanıklık, bloklanma ve atılan kareler aynı puanda toplanır; en yüksek puan kazanır.
 *    HDR video, telefon kodlayabiliyorsa HDR kalır; denemede HDR'nin gerçekten korunduğu da denetlenir.
 * 4. En iyi puan bile kötüyse video parçalara bölünür: parça başına düşen bit hızı artar, ölçüm yinelenir.
 */
class ShareMaker(private val context: Context) {
    private val compressor = Compressor(context)

    /** @param stage null: asıl küçültme; dolu: hazırlık aşamasının adı */
    data class Progress(val percent: Float, val stage: String?)

    private data class Decision(val budget: ShareBudget, val choice: ShareChoice, val keepHdr: Boolean)

    /** Kodlayıcı HDR'yi sessizce kaldırdı. */
    private class HdrLostException : Exception()

    suspend fun run(
        video: Video, src: SourceInfo, newFile: (String) -> File, onProgress: (Progress) -> Unit,
    ): List<File> {
        val (budget, choice, keepHdr) = decide(video, src, newFile, onProgress)
        val ranges = Planner.shareRanges(src.durationMs, budget.parts)
        val files = ArrayList<File>()
        try {
            ranges.forEachIndexed { i, range ->
                val file = newFile("parca-$i.mp4").also { files += it }
                val plan = Planner.sharePlan(budget, choice, range, src.durationMs, keepHdr)
                compressor.run(video.uri, src, plan, file, video.takenAtMs) { percent, _ ->
                    onProgress(Progress((i * 100 + percent) / ranges.size, null))
                }
            }
        } catch (e: Throwable) {
            files.forEach { it.delete() }
            throw e
        }
        return files
    }

    private suspend fun decide(
        video: Video, src: SourceInfo, newFile: (String) -> File, onProgress: (Progress) -> Unit,
    ): Decision {
        var keepHdr = Probe.keepsHdr(src)
        var budget = Planner.shareBudget(src, Planner.shareParts(src))
        val samples = try {
            onProgress(Progress(0f, STAGE))
            cutSamples(video, src, newFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Örnek alınamadı, ayar hesapla seçilecek", e)
            emptyList()
        }
        try {
            while (true) {
                val choices = Planner.shareChoices(src, budget.videoBitrate)
                val guess = Decision(budget, Planner.guessChoice(src, budget.videoBitrate, choices), keepHdr)
                if (samples.isEmpty()) return guess
                val scores = try {
                    measure(src, budget, choices, samples, keepHdr, newFile, onProgress)
                } catch (e: HdrLostException) {
                    emptyList()
                }
                if (scores.isEmpty()) {
                    if (!keepHdr) return guess
                    Log.w(TAG, "Telefon HDR kodlayamadı, normal renkle denenecek")
                    keepHdr = false
                    continue
                }
                val (choice, score) = Planner.pickChoice(scores)
                Log.i(TAG, "${budget.parts} parça, ${budget.videoBitrate} b/sn, hdr=$keepHdr: $scores -> $choice")
                // HDR'den normal renge çevrilince puanın mutlak değeri anlamsızdır, yalnızca sıralaması kullanılır.
                val comparable = !src.isHdr || keepHdr
                val more = if (comparable && score < Planner.POOR_QUALITY) Planner.moreParts(src, budget) else null
                budget = Planner.shareBudget(src, more ?: return Decision(budget, choice, keepHdr))
            }
        } finally {
            samples.forEach { it.delete() }
        }
    }

    /** Örnekler yeniden kodlanmadan kesilir; böylece karşılaştırmada orijinalin kendisi kullanılır. */
    internal suspend fun cutSamples(video: Video, src: SourceInfo, newFile: (String) -> File): List<File> {
        if (!Ffmpeg.available(context) || src.dolbyOnlyColors) return emptyList()
        val path = readablePath(video) ?: return emptyList()
        return listOf(0.3, 0.7).mapIndexed { i, at ->
            val file = newFile("ornek-$i.mp4")
            val start = String.format(Locale.ROOT, "%.3f", src.seconds * at)
            Ffmpeg.run(
                context,
                listOf(
                    "-hide_banner", "-nostdin", "-y", "-v", "error", "-ss", start, "-i", path, "-t", "2", "-map", "0:V:0",
                    "-c", "copy", "-avoid_negative_ts", "make_zero", "-f", "mp4", file.path,
                ),
            )
            file
        }
    }

    private suspend fun measure(
        src: SourceInfo, budget: ShareBudget, choices: List<ShareChoice>, samples: List<File>, keepHdr: Boolean,
        newFile: (String) -> File, onProgress: (Progress) -> Unit,
    ): List<Pair<ShareChoice, Double>> {
        val silent = src.copy(audioMime = null, audioBitrate = 0)
        val scores = ArrayList<Pair<ShareChoice, Double>>()
        var done = 0
        for (choice in choices) {
            val values = samples.mapNotNull { sample ->
                val trial = newFile("deneme.mp4")
                try {
                    val plan = Planner.sharePlan(budget, choice, null, 2000, keepHdr).copy(maxBytes = null)
                    compressor.run(Uri.fromFile(sample), silent, plan, trial, 0) { _, _ -> }
                    if (keepHdr && !withContext(Dispatchers.IO) { Probe.read(context, Uri.fromFile(trial)) }.isHdr) throw HdrLostException()
                    ssim(src, sample, trial)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HdrLostException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Deneme başarısız: $choice", e)
                    null
                } finally {
                    trial.delete()
                    done++
                    onProgress(Progress(done * 100f / (choices.size * samples.size), STAGE))
                }
            }
            if (values.size == samples.size) scores += choice to values.average()
            delay(1)
        }
        return scores
    }

    /** Parlaklık benzerliği: 1 = birebir aynı. */
    internal suspend fun ssim(src: SourceInfo, sample: File, trial: File): Double {
        val fps = String.format(Locale.ROOT, "%.3f", src.fps.coerceAtMost(120f))
        val same = "setpts=PTS-STARTPTS,fps=$fps,scale=${src.width and 1.inv()}:${src.height and 1.inv()},format=yuv420p"
        val text = Ffmpeg.run(
            context,
            listOf(
                "-hide_banner", "-nostdin", "-v", "error", "-i", trial.path, "-i", sample.path,
                "-lavfi", "[0:v]$same[a];[1:v]$same[b];[a][b]ssim=stats_file=-:shortest=1", "-an", "-f", "null", "-",
            ),
        )
        return averageSsim(text) ?: throw IllegalStateException("SSIM okunamadı")
    }

    companion object {
        private const val TAG = "ShareMaker"
        private const val STAGE = "En iyi ayar aranıyor"

        /** "n:1 Y:0.98 U:0.99 V:0.99 All:0.98 (17.9)" satırlarındaki Y değerlerinin ortalaması. */
        fun averageSsim(text: String): Double? =
            Regex("""\bY:([0-9.]+)""").findAll(text).mapNotNull { it.groupValues[1].toDoubleOrNull() }
                .toList().takeIf { it.isNotEmpty() }?.average()
    }
}
