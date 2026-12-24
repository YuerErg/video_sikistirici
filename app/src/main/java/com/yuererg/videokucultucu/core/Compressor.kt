package com.yuererg.videokucultucu.core

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.container.Mp4TimestampData
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class SizeLimitException : Exception("Video istenen boyuta sığdırılamadı")

/** Bir planı uygular. Geçici dosyaya yazar; kaynağa hiçbir zaman dokunmaz. */
class Compressor(private val context: Context) {

    /**
     * @param takenAtMs çekim tarihi; çıktıya işlenir ki galeride doğru yerde görünsün (0: bilinmiyor)
     * @param onProgress (yüzde, kaçıncı deneme)
     */
    suspend fun run(
        uri: Uri, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long,
        onProgress: (Float, Int) -> Unit,
    ) {
        var current = plan
        var pass = 1
        while (true) {
            try {
                export(uri, src, current, output, takenAtMs) { onProgress(it.toFloat(), pass) }
            } catch (e: ExportException) {
                // Bazı telefonların HEVC kodlayıcısı belli videolarda açılmıyor: H.264 ile bir kez daha dene.
                if (current.codec != Codec.HEVC || e.errorCode !in ENCODER_ERRORS) throw e
                Log.w(TAG, "HEVC başarısız, H.264 deneniyor", e)
                current = (Planner.plan(src, current.preset, Codec.AVC) as PlanResult.Ok).plan
                pass++
                continue
            }
            val limit = plan.preset.maxBytes ?: return
            val size = output.length()
            Log.i(TAG, "Deneme $pass: $size bayt, sınır $limit, bit hızı ${current.videoBitrate}")
            if (size <= limit) return
            if (pass >= MAX_PASSES) throw SizeLimitException()
            // Kodlayıcı hedefi aştı: aşma oranı kadar kısıp yeniden kodla.
            val ratio = limit.toDouble() / size * 0.92
            current = current.copy(
                videoBitrate = (current.videoBitrate * ratio).toInt().coerceAtLeast(60_000),
                shortSide = if (pass == 1) current.shortSide else smaller(current.shortSide ?: src.shortSide),
            )
            pass++
        }
    }

    private fun smaller(side: Int) = listOf(540, 480, 360, 240, 144).firstOrNull { it < side } ?: side

    private suspend fun export(
        uri: Uri, src: SourceInfo, plan: Plan, output: File, takenAtMs: Long, onProgress: (Int) -> Unit,
    ) = withContext(Dispatchers.Main) {
        coroutineScope {
            lateinit var transformer: Transformer
            val ticker = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val holder = ProgressHolder()
                while (isActive) {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                    delay(300)
                }
            }
            try {
                suspendCancellableCoroutine<Unit> { cont ->
                    transformer = build(plan, takenAtMs, object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            Log.i(TAG, "Bitti: ${exportResult.videoEncoderName} ${exportResult.width}x${exportResult.height}")
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition, exportResult: ExportResult, exportException: ExportException,
                        ) {
                            Log.e(TAG, "Hata ${exportException.errorCodeName}", exportException)
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    transformer.start(composition(uri, src, plan), output.absolutePath)
                    ticker.start()
                    cont.invokeOnCancellation { transformer.cancel() }
                }
            } finally {
                ticker.cancel()
            }
        }
    }

    private fun build(plan: Plan, takenAtMs: Long, listener: Transformer.Listener): Transformer {
        val encoders = DefaultEncoderFactory.Builder(context).setEnableFallback(true)
        if (plan.codec != null) {
            encoders.setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(plan.videoBitrate)
                    // Uzun anahtar kare aralığı aynı kalitede daha küçük dosya verir.
                    .setiFrameIntervalSeconds(3f)
                    .build()
            )
        }
        plan.audioBitrate?.let {
            encoders.setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(it).build())
        }
        val muxer = InAppMp4Muxer.Factory { entries ->
            if (takenAtMs > 0) {
                entries.removeAll { it is Mp4TimestampData }
                val t = Mp4TimestampData.unixTimeToMp4TimeSeconds(takenAtMs)
                entries.add(Mp4TimestampData(t, t))
            }
        }
        return Transformer.Builder(context)
            .setEncoderFactory(encoders.build())
            .setMuxerFactory(muxer)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .apply { plan.codec?.let { setVideoMimeType(it.mime) } }
            // Yazılımsal kodlayıcılar yavaş olabilir; varsayılan süre dolup iş iptal olmasın.
            .setMaxDelayBetweenMuxerSamplesMs(90_000)
            .addListener(listener)
            .build()
    }

    private fun composition(uri: Uri, src: SourceInfo, plan: Plan): Composition {
        val effects = buildList<Effect> {
            plan.maxFps?.let { add(FrameDropEffect.createDefaultFrameDropEffect(it.toFloat())) }
            plan.shortSide?.let { add(Presentation.createForShortSide(it)) }
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setRemoveVideo(plan.codec == null)
            .setEffects(Effects(emptyList(), effects))
            .build()
        // H.264 çıktı 8 bittir: HDR video, renkleri solmasın diye SDR'ye dönüştürülür.
        val hdrMode = if (src.isHdr && plan.codec == Codec.AVC) {
            Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
        } else {
            Composition.HDR_MODE_KEEP_HDR
        }
        // Bu kurucu, izleri kaynaktan belirler: sessiz videoya sahte ses izi eklenmez.
        @Suppress("DEPRECATION")
        val sequence = EditedMediaItemSequence.Builder(item).build()
        return Composition.Builder(sequence).setHdrMode(hdrMode).build()
    }

    private companion object {
        const val TAG = "Compressor"
        const val MAX_PASSES = 4
        val ENCODER_ERRORS = setOf(
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
            ExportException.ERROR_CODE_ENCODING_FAILED,
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
        )
    }
}
