package com.yuererg.videokucultucu.core

import kotlin.math.ceil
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
    SHARE("Paylaşmaya Hazırla", "paylas"),
    BEST_1080("En iyi sıkıştırma · 1080p", "eniyi1080p"),
    BEST("En iyi sıkıştırma · Kaynak", "eniyi"),
    AUDIO("Sadece ses", "ses"),

    // Eski sürümlerin seçenekleri: artık sunulmaz, ama kayıtlı dosyalarda adları geçer. Silinirlerse kayıtlar okunamaz.
    WHATSAPP_100("WhatsApp · 100 MB altı", "whatsapp100"),
    WHATSAPP_64("WhatsApp · 64 MB altı", "whatsapp64"),
    P720("720p", "720p"),
    OPTIMAL("Kalite kayıpsız", "kalite");

    /** Sıraya giren, orijinali silinebilen x265 seçenekleri. */
    val isBest get() = this == BEST || this == BEST_1080
}

/** Çıktının video biçimi. */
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
    /** x265 sabit kalite değeri; küçük sayı daha yüksek kalite. */
    val crf: Int? = null,
    val x265Speed: String? = null,
    /** Çıktı bunu aşarsa daha düşük bit hızıyla yeniden denenir. */
    val maxBytes: Long? = null,
    /** Doluysa videonun yalnızca bu bölümü işlenir (milisaniye). */
    val range: LongRange? = null,
)

sealed interface PlanResult {
    data class Ok(val plan: Plan) : PlanResult
    data class Impossible(val reason: String) : PlanResult
}

/** Paylaşım dosyasının her parçasına düşen bit hızları. */
data class ShareBudget(val parts: Int, val videoBitrate: Int, val audioBitrate: Int?, val totalBitrate: Int)

/** Paylaşım için denenecek bir ayar. null: orijinaldeki gibi kalır. */
data class ShareChoice(val shortSide: Int?, val maxFps: Int?)

/** Bit hızı ve çözünürlük kararları. Android'e bağlı değildir; birim testleri PlannerTest'te. */
object Planner {
    const val SHARE_LIMIT = 100_000_000L

    /** Bunun altında ölçülen benzerlik (SSIM, 1 = aynısı) gözle görülür biçimde bozuktur. */
    const val POOR_QUALITY = 0.88

    private const val AAC = "audio/mp4a-latm"
    private const val HARD_FLOOR = 150_000
    private const val MAX_SHARE_PARTS = 100

    fun plan(src: SourceInfo, preset: Preset): PlanResult {
        if (src.durationMs <= 0) return PlanResult.Impossible("Videonun süresi okunamadı")
        return when (preset) {
            Preset.BEST -> best(src, null)
            Preset.BEST_1080 ->
                if (src.shortSide in 1..1080) PlanResult.Impossible("Video zaten 1080p ya da altında") else best(src, 1080)
            Preset.AUDIO -> audio(src)
            else -> PlanResult.Impossible("Bu seçenek artık kullanılmıyor")
        }
    }

    /**
     * x265, sabit kalite (CRF 22): her sahne gerektiği kadar veri alır. Bit hızı yalnızca üst sınırdır;
     * çok gürültülü videoda bile dosyanın orijinalden küçük çıkmasını sağlar.
     */
    private fun best(src: SourceInfo, side: Int?): PlanResult {
        noVideo(src)?.let { return PlanResult.Impossible(it) }
        if (src.dolbyOnlyColors) return PlanResult.Impossible("Dolby Vision filmlerde kullanılamıyor")
        val cap = matchSource(src, side ?: src.shortSide)
        val audio = if (src.hasAudio) src.audioBitrate.takeIf { it > 0 } ?: 192_000 else 0
        return PlanResult.Ok(
            Plan(
                if (side == null) Preset.BEST else Preset.BEST_1080, Codec.HEVC, cap, side, null, null,
                estimatedBytes = ((cap.toLong() + audio) * src.seconds / 8 + cap / 8).toLong(),
                crf = 22, x265Speed = "slow",
            )
        )
    }

    /** Ses hiç bozulmadan kopyalanır; yalnızca M4A'ya konamayan biçimler yüksek kalite AAC'ye çevrilir. */
    private fun audio(src: SourceInfo): PlanResult {
        if (!src.hasAudio) return PlanResult.Impossible("Bu videoda ses yok")
        val copy = src.audioMime == AAC
        val rate = if (copy) src.audioBitrate.takeIf { it > 0 } ?: 128_000 else 256_000
        return PlanResult.Ok(
            Plan(
                Preset.AUDIO, null, 0, null, null,
                audioBitrate = if (copy) null else rate,
                estimatedBytes = (rate * src.seconds / 8).toLong(),
            )
        )
    }

    // ---- Paylaşmaya Hazırla ----

    /** Paylaşım neden yapılamaz? null: yapılabilir. */
    fun shareProblem(src: SourceInfo): String? = when {
        src.sizeBytes <= SHARE_LIMIT -> null
        src.durationMs <= 0 -> "Videonun süresi okunamadı"
        else -> noVideo(src)
    }

    /** Görüntünün 100 MB'da baştan kötü olacağı belli olan uzun videolar için en az parça sayısı. */
    fun shareParts(src: SourceInfo): Int {
        val sourceRate = src.sizeBytes * 8 / src.seconds
        val wanted = min(800_000.0, sourceRate * 0.9)
        return ceil(wanted / totalRate(src, 1)).toInt().coerceIn(1, MAX_SHARE_PARTS)
    }

    /** Ölçüm sonucu kötüyse bir sonraki denenecek parça sayısı; bölmek artık yarar sağlamıyorsa null. */
    fun moreParts(src: SourceInfo, budget: ShareBudget): Int? {
        val sourceRate = src.sizeBytes * 8 / src.seconds
        if (budget.totalBitrate >= min(2_000_000.0, sourceRate * 0.9)) return null
        return ceil(budget.parts * 1.5).toInt().takeIf { it <= MAX_SHARE_PARTS }
    }

    /** %5 pay: MP4 başlıkları ve kodlayıcının hedefi hafif aşması için. */
    private fun totalRate(src: SourceInfo, parts: Int) = SHARE_LIMIT * 0.95 * 8 / (src.seconds / parts)

    /** Parçanın 100 MB'ı görüntü ve ses arasında paylaştırılır; görüntüye kaynaktaki kadarından fazlası verilmez. */
    fun shareBudget(src: SourceInfo, parts: Int): ShareBudget {
        val total = totalRate(src, parts)
        val target = when {
            total >= 1_000_000 -> 128_000
            total >= 500_000 -> 96_000
            total >= 250_000 -> 64_000
            else -> 48_000
        }
        val copyAudio = src.audioMime == AAC && src.audioBitrate > 0 && src.audioBitrate <= maxOf(target.toDouble(), total * 0.1)
        val audio = if (!src.hasAudio) 0 else if (copyAudio) src.audioBitrate else target
        val video = min(total - audio, src.videoBitrate.toDouble()).toInt().coerceAtLeast(60_000)
        return ShareBudget(parts, video, if (!src.hasAudio || copyAudio) null else target, total.toInt())
    }

    /**
     * Eldeki bit hızıyla denenmeye değer ayarlar, orijinale en yakından en uzağa.
     * Piksel başına düşen veri çok azsa görüntü dağılır, bol olunca daha da küçültmek yarar sağlamaz.
     */
    fun shareChoices(src: SourceInfo, videoBitrate: Int): List<ShareChoice> {
        val sides = listOf<Int?>(null) + listOf(1440, 1080, 720, 540, 480, 360).filter { it < src.shortSide }
        val rates = if (src.fps > 36f) listOf(null, 30) else listOf(null)
        val all = sides.flatMap { s -> rates.map { r -> ShareChoice(s, r) } }.sortedByDescending { pixelRate(src, it) }
        val dense = all.filter { videoBitrate / pixelRate(src, it) >= 0.012 }.ifEmpty { listOf(all.last()) }
        val enough = dense.indexOfFirst { videoBitrate / pixelRate(src, it) >= 0.12 }
        return (if (enough >= 0) dense.take(enough + 1) else dense).takeLast(6)
    }

    /** Ölçüm yapılamadığında: piksel başına yeterli veri düşen, orijinale en yakın ayar. */
    fun guessChoice(src: SourceInfo, videoBitrate: Int, choices: List<ShareChoice>): ShareChoice =
        choices.firstOrNull { videoBitrate / pixelRate(src, it) >= 0.05 } ?: choices.last()

    /** En yüksek puanlı ayar; fark ölçüm hatası kadarsa orijinale daha yakın olan kazanır. */
    fun pickChoice(scores: List<Pair<ShareChoice, Double>>): Pair<ShareChoice, Double> {
        val best = scores.maxOf { it.second }
        return scores.first { it.second >= best - 0.002 }
    }

    /** HDR yalnızca H.265 ile saklanabilir; diğer paylaşımlar her yerde açılan H.264'tür. */
    fun sharePlan(budget: ShareBudget, choice: ShareChoice, range: LongRange?, durationMs: Long, keepHdr: Boolean = false): Plan {
        val seconds = (if (range == null) durationMs else range.last - range.first) / 1000.0
        return Plan(
            Preset.SHARE, if (keepHdr) Codec.HEVC else Codec.AVC, budget.videoBitrate, choice.shortSide, choice.maxFps, budget.audioBitrate,
            estimatedBytes = min(SHARE_LIMIT.toDouble(), (budget.videoBitrate + 192_000) * seconds / 8).toLong(),
            maxBytes = SHARE_LIMIT, range = range,
        )
    }

    /** Videoyu eşit sürelere böler; tek parçada null döner. */
    fun shareRanges(durationMs: Long, parts: Int): List<LongRange?> =
        if (parts <= 1) listOf(null) else (0 until parts).map { i -> durationMs * i / parts..durationMs * (i + 1) / parts }

    private fun pixelRate(src: SourceInfo, choice: ShareChoice): Double =
        pixels(src, choice.shortSide ?: src.shortSide) * min(src.fps, choice.maxFps?.toFloat() ?: src.fps)

    // ---- Ortak ----

    private fun noVideo(src: SourceInfo): String? =
        if (src.videoMime == null || src.shortSide <= 0) "Görüntü okunamadı" else null

    private fun pixels(src: SourceInfo, side: Int): Double {
        val scale = side.toDouble() / src.shortSide
        return src.width * scale * src.height * scale
    }

    /** Kaynağın kalitesini H.265 ile korumaya yeten bit hızı; üstüne çıkmak dosyayı boşuna büyütür. */
    private fun matchSource(src: SourceInfo, side: Int): Int {
        val efficientSource = src.videoMime != "video/avc" && src.videoMime !in OLD_CODECS
        val shrink = (pixels(src, side) / pixels(src, src.shortSide)).pow(0.75)
        val rate = src.videoBitrate * (if (efficientSource) 0.80 else 0.60) * shrink
        return rate.toInt().coerceAtLeast(min(HARD_FLOOR, src.videoBitrate))
    }

    private val OLD_CODECS = setOf("video/mp4v-es", "video/3gpp", "video/mpeg2", "video/x-vnd.on2.vp8")
}
