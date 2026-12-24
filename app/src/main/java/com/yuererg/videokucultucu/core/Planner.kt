package com.yuererg.videokucultucu.core

import kotlin.math.min
import kotlin.math.pow

/** Kaynak dosyadan okunan teknik bilgiler. Genişlik/yükseklik ekranda göründüğü yöndedir. */
data class SourceInfo(
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val videoMime: String?,
    val videoBitrate: Int,
    val audioMime: String?,
    /** Bilinmiyorsa 0. */
    val audioBitrate: Int,
    val isHdr: Boolean = false,
    /** Dolby Vision profil 5: FFmpeg renkleri yanlış çözer. */
    val dolbyOnlyColors: Boolean = false,
) {
    val shortSide get() = min(width, height)
    val hasAudio get() = audioMime != null
    val seconds get() = durationMs / 1000.0
}

enum class Preset(val title: String, val suffix: String) {
    WHATSAPP_100("WhatsApp · 100 MB altı", "whatsapp100"),
    WHATSAPP_64("WhatsApp · 64 MB altı", "whatsapp64"),
    P720("720p", "720p"),
    OPTIMAL("Kalite kayıpsız", "kalite"),
    BEST("En iyi sıkıştırma", "eniyi"),
    AUDIO("Sadece ses", "ses");

    val maxBytes: Long?
        get() = when (this) {
            WHATSAPP_100 -> 100_000_000L
            WHATSAPP_64 -> 64_000_000L
            else -> null
        }
}

/** Bu telefonda hangi video kodlayıcısının kullanılacağı. */
enum class Codec(val mime: String) { AVC("video/avc"), HEVC("video/hevc") }

data class Plan(
    val preset: Preset,
    val codec: Codec?,
    /** [crf] doluysa hedef değil üst sınırdır. */
    val videoBitrate: Int,
    /** null: çözünürlük değişmez. */
    val shortSide: Int?,
    /** null: kare hızı değişmez. */
    val maxFps: Int?,
    /** null: ses olduğu gibi kopyalanır. */
    val audioBitrate: Int?,
    val estimatedBytes: Long,
    val lowGain: Boolean = false,
    val lowQuality: Boolean = false,
    /** x265 sabit kalite değeri; küçük sayı daha yüksek kalite. */
    val crf: Int? = null,
    val x265Speed: String? = null,
)

sealed interface PlanResult {
    data class Ok(val plan: Plan) : PlanResult
    data class Impossible(val reason: String) : PlanResult
}

/** Bit hızı ve çözünürlük kararları. Android'e bağlı değildir; birim testleri PlannerTest'te. */
object Planner {
    private const val AAC = "audio/mp4a-latm"
    private const val MIN_VIDEO_BITRATE = 100_000
    private const val HARD_FLOOR = 150_000

    fun plan(src: SourceInfo, preset: Preset, optimalCodec: Codec = Codec.HEVC): PlanResult {
        if (src.durationMs <= 0) return PlanResult.Impossible("Videonun süresi okunamadı")
        return when (preset) {
            Preset.WHATSAPP_100 -> whatsapp(src, preset, ceiling = 5_000_000)
            Preset.WHATSAPP_64 -> whatsapp(src, preset, ceiling = 3_500_000)
            Preset.P720 -> p720(src)
            Preset.OPTIMAL -> optimal(src, optimalCodec)
            Preset.BEST -> best(src)
            Preset.AUDIO -> audio(src)
        }
    }

    private fun whatsapp(src: SourceInfo, preset: Preset, ceiling: Int): PlanResult {
        noVideo(src)?.let { return it }
        val limit = preset.maxBytes!!
        // %7 pay: MP4 başlıkları ve kodlayıcının hedefi hafif aşması için.
        val total = limit * 0.93 * 8 / src.seconds
        val audioTarget = when {
            !src.hasAudio -> 0
            total >= 1_000_000 -> 128_000
            total >= 500_000 -> 96_000
            total >= 250_000 -> 64_000
            else -> 48_000
        }
        val keepAudio = src.audioMime == AAC && src.audioBitrate in 1..audioTarget
        val audio = if (keepAudio) src.audioBitrate else audioTarget
        val room = total - audio
        if (room < MIN_VIDEO_BITRATE) {
            return PlanResult.Impossible("Video ${limit / 1_000_000} MB'a sığmayacak kadar uzun")
        }
        val (tier, fps) = when {
            room >= 1_400_000 -> 720 to 30
            room >= 800_000 -> 540 to 30
            room >= 550_000 -> 480 to 30
            room >= 280_000 -> 360 to 30
            else -> 240 to 24
        }
        val side = tier.takeIf { it < src.shortSide }
        val cap = matchSource(src, side ?: src.shortSide, min(src.fps, fps.toFloat()), Codec.AVC)
        val video = min(min(room, ceiling.toDouble()), cap.toDouble()).toInt()
            .coerceAtLeast(MIN_VIDEO_BITRATE)
        return ok(
            src, preset, Codec.AVC, video, side,
            maxFps = fps.takeIf { src.fps > it * 1.1f },
            audioBitrate = if (!src.hasAudio || keepAudio) null else audio,
            lowQuality = tier <= 240,
        )
    }

    private fun p720(src: SourceInfo): PlanResult {
        noVideo(src)?.let { return it }
        val side = 720.takeIf { it < src.shortSide }
        val outSide = side ?: src.shortSide
        val wanted = 3_500_000 * load(src, outSide, src.fps, basePixels = 1280.0 * 720)
        val video = min(wanted, matchSource(src, outSide, src.fps, Codec.AVC).toDouble()).toInt()
        return ok(src, Preset.P720, Codec.AVC, video, side)
    }

    /**
     * Çözünürlük ve kare hızı sabit kalır. Hedef, gözle fark edilmeyecek kalitenin
     * gerektirdiği en düşük bit hızıdır: 1080p30 HEVC için 6 Mb/sn, diğer boyutlara
     * piksel yükünün 0,75. kuvvetiyle ölçeklenir.
     */
    private fun optimal(src: SourceInfo, codec: Codec): PlanResult {
        noVideo(src)?.let { return it }
        val base = if (codec == Codec.HEVC) 6_000_000 else 9_500_000
        val wanted = base * load(src, src.shortSide, src.fps, basePixels = 1920.0 * 1080)
        val video = min(wanted, matchSource(src, src.shortSide, src.fps, codec).toDouble()).toInt()
        return ok(src, Preset.OPTIMAL, codec, video, null)
    }

    /**
     * x265, sabit kalite (CRF 22): her sahne gerektiği kadar veri alır. Bit hızı yalnızca üst sınırdır;
     * çok gürültülü videoda bile dosyanın orijinalden küçük çıkmasını sağlar.
     */
    private fun best(src: SourceInfo): PlanResult {
        noVideo(src)?.let { return it }
        if (src.dolbyOnlyColors) return PlanResult.Impossible("Dolby Vision filmlerde kullanılamıyor")
        val cap = matchSource(src, src.shortSide, src.fps, Codec.HEVC)
        val audio = if (src.hasAudio) src.audioBitrate.takeIf { it > 0 } ?: 192_000 else 0
        // 1080p üstünde "slow" telefonda saatler sürer; "medium" kalite farkı küçük, süresi yarısından az.
        val large = src.width.toLong() * src.height > 1920L * 1088
        return PlanResult.Ok(
            Plan(
                Preset.BEST, Codec.HEVC, cap, null, null, null,
                estimatedBytes = ((cap.toLong() + audio) * src.seconds / 8 + cap / 8).toLong(),
                crf = 22, x265Speed = if (large) "medium" else "slow",
            )
        )
    }

    private fun audio(src: SourceInfo): PlanResult {
        if (!src.hasAudio) return PlanResult.Impossible("Bu videoda ses yok")
        val copy = src.audioMime == AAC
        val rate = if (copy) src.audioBitrate.takeIf { it > 0 } ?: 128_000 else 192_000
        return PlanResult.Ok(
            Plan(
                Preset.AUDIO, null, 0, null, null,
                audioBitrate = if (copy) null else rate,
                estimatedBytes = (rate * src.seconds / 8).toLong(),
            )
        )
    }

    private fun noVideo(src: SourceInfo) =
        if (src.videoMime == null || src.shortSide <= 0) PlanResult.Impossible("Görüntü okunamadı") else null

    private fun load(src: SourceInfo, side: Int, fps: Float, basePixels: Double): Double =
        (pixels(src, side) * fps / (basePixels * 30)).pow(0.75)

    private fun pixels(src: SourceInfo, side: Int): Double {
        val scale = side.toDouble() / src.shortSide
        return src.width * scale * src.height * scale
    }

    /** Kaynağın kalitesini korumaya yeten bit hızı; bunun üstüne çıkmak dosyayı boşuna büyütür. */
    private fun matchSource(src: SourceInfo, side: Int, fps: Float, out: Codec): Int {
        val efficientSource = src.videoMime != "video/avc" && src.videoMime !in OLD_CODECS
        val codecFactor = when {
            out == Codec.HEVC && efficientSource -> 0.80
            out == Codec.HEVC -> 0.60
            efficientSource -> 1.30
            else -> 0.85
        }
        val shrink = (pixels(src, side) * fps / (pixels(src, src.shortSide) * src.fps)).pow(0.75)
        val rate = min(src.videoBitrate * codecFactor * shrink, src.videoBitrate * 0.95)
        return rate.toInt().coerceAtLeast(min(HARD_FLOOR, src.videoBitrate))
    }

    private fun ok(
        src: SourceInfo, preset: Preset, codec: Codec, video: Int, side: Int?,
        maxFps: Int? = null, audioBitrate: Int? = null, lowQuality: Boolean = false,
    ): PlanResult {
        val audio = if (!src.hasAudio) 0 else audioBitrate ?: src.audioBitrate.takeIf { it > 0 } ?: 128_000
        val estimate = ((video.toLong() + audio) * src.seconds / 8 * 1.01).toLong()
        return PlanResult.Ok(
            Plan(
                preset, codec, video, side, maxFps, audioBitrate, estimate,
                lowGain = estimate > src.sizeBytes * 0.85,
                lowQuality = lowQuality,
            )
        )
    }

    private val OLD_CODECS = setOf("video/mp4v-es", "video/3gpp", "video/mpeg2", "video/x-vnd.on2.vp8")
}
