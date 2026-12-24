package com.yuererg.videokucultucu

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.media3.transformer.ExportException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuererg.videokucultucu.core.Compressor
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import com.yuererg.videokucultucu.core.ShareChoice
import com.yuererg.videokucultucu.core.ShareMaker
import com.yuererg.videokucultucu.core.X265
import com.yuererg.videokucultucu.data.Video
import com.yuererg.videokucultucu.data.VideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** Gerçek kodlayıcıyla uçtan uca deneme. Videoları ci/emulator.sh telefona kopyalar. */
@RunWith(AndroidJUnit4::class)
class CompressTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var videos: List<Video>

    @Before fun setUp() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 33 -> listOf("READ_MEDIA_VIDEO")
            Build.VERSION.SDK_INT >= 29 -> listOf("READ_EXTERNAL_STORAGE")
            else -> listOf("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE")
        }
        permissions.forEach { instrumentation.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.$it") }
        videos = runBlocking { VideoRepository(context).indexed() }
        assertTrue("Test videoları bulunamadı", videos.size >= 7)
    }

    @Test fun listeBuyuktenKucuge() =
        assertEquals(videos.map { it.sizeBytes }.sortedDescending(), videos.map { it.sizeBytes })

    @Test fun yatay() = both("yatay")
    @Test fun dikey() = both("dikey")
    @Test fun sessiz() = both("sessiz")
    @Test fun hdr() = both("hdr")
    @Test fun kucuk() = both("kucuk")
    @Test fun dortKdan1080p() = check(find("dortk"), Preset.BEST_1080)

    private fun find(name: String) = videos.first { it.name.startsWith(name) }

    private fun both(name: String) = listOf(Preset.BEST, Preset.AUDIO).forEach { check(find(name), it) }

    private fun file(name: String) = File(context.cacheDir, name)

    private fun check(video: Video, preset: Preset) = runBlocking {
        val src = Probe.read(context, video.uri)
        val result = Planner.plan(src, preset)
        if (preset == Preset.AUDIO && !src.hasAudio) {
            assertTrue(result is PlanResult.Impossible)
            return@runBlocking
        }
        val plan = (result as PlanResult.Ok).plan
        val out = file("test.mp4")
        val started = System.currentTimeMillis()
        val taken = 1_600_000_000_000L
        if (plan.crf != null) X265(context).run(video.copy(takenAtMs = taken), src, plan, out) { _, _ -> }
        else Compressor(context).run(video.uri, src, plan, out, taken) { _, _ -> }
        val o = Probe.read(context, Uri.fromFile(out))
        Log.i(
            "SONUC", "${video.name} | $preset | ${src.width}x${src.height}@${src.fps} ${src.videoMime} ${src.sizeBytes} -> " +
                "${o.width}x${o.height}@${o.fps} ${o.videoMime} ${o.audioMime} ${o.sizeBytes} " +
                "(tahmin ${plan.estimatedBytes}, sınır ${plan.videoBitrate}, gerçek ${o.videoBitrate}) hdr=${o.isHdr} " +
                "${System.currentTimeMillis() - started} ms",
        )
        assertTrue("süre ${src.durationMs} -> ${o.durationMs}", abs(o.durationMs - src.durationMs) < 400)
        assertEquals("ses izi", src.hasAudio, o.hasAudio)
        if (preset == Preset.AUDIO) {
            assertEquals(null, o.videoMime)
            return@runBlocking
        }
        assertEquals(plan.codec!!.mime, o.videoMime)
        assertEquals("HDR korunmalı", src.isHdr, o.isHdr)
        assertEquals("yön korunmalı", src.width > src.height, o.width > o.height)
        val side = plan.shortSide ?: src.shortSide
        assertTrue("kısa kenar $side beklenirken ${o.shortSide}", abs(o.shortSide - side) <= 8)
        out.delete()
        Unit
    }

    /** Ölçüm sessizce hesaba düşmesin: örnek kesilebilmeli ve SSIM gerçekten çalışmalı. */
    @Test fun kaliteOlcumu() = runBlocking {
        val video = find("dikey")
        val src = Probe.read(context, video.uri)
        val maker = ShareMaker(context)
        val samples = maker.cutSamples(video, src, ::file)
        assertEquals(2, samples.size)
        val same = maker.ssim(src, samples[0], samples[0])
        val poor = file("kotu.mp4")
        val plan = Planner.sharePlan(Planner.shareBudget(src, 1).copy(videoBitrate = 200_000), ShareChoice(360, 30), null, 2000)
        Compressor(context).run(Uri.fromFile(samples[0]), src.copy(audioMime = null), plan, poor, 0) { _, _ -> }
        val low = maker.ssim(src, samples[0], poor)
        Log.i("SONUC", "SSIM aynı=$same kötü=$low")
        assertTrue("$same", same > 0.999)
        assertTrue("$low", low < same - 0.02)
        (samples + poor).forEach { it.delete() }
    }

    @Test fun paylasmayaHazirla() = runBlocking {
        val video = find("uzun")
        val src = Probe.read(context, video.uri)
        assertTrue("Örnek 100 MB'tan büyük olmalı", src.sizeBytes > Planner.SHARE_LIMIT)
        val stages = HashSet<String?>()
        val files = ShareMaker(context).run(video, src, ::file) { stages += it.stage }
        val o = Probe.read(context, Uri.fromFile(files.single()))
        Log.i("SONUC", "paylaş | ${src.sizeBytes} -> ${o.width}x${o.height}@${o.fps} ${o.sizeBytes}")
        assertTrue("${o.sizeBytes}", o.sizeBytes <= Planner.SHARE_LIMIT)
        assertTrue("süre ${o.durationMs}", abs(o.durationMs - src.durationMs) < 400)
        assertEquals("video/avc", o.videoMime)
        assertTrue("ölçüm aşaması görünmeli", stages.size == 2)
        files.forEach { it.delete() }
    }

    /** Telefon HDR kodlayabiliyorsa HDR kalır, kodlayamıyorsa her yerde açılan H.264'e dönülür. */
    @Test fun paylasimdaHdr() = runBlocking {
        val video = find("hdr")
        val src = Probe.read(context, video.uri)
        val files = try {
            ShareMaker(context).run(video, src, ::file) { }
        } catch (e: ExportException) {
            // Emülatörün yazılımsal ekran kartı HDR işleyemez; gerçek telefonda denenmeli.
            val noHdr = generateSequence<Throwable>(e) { it.cause }.any { "GL_EXT_YUV_target" in it.message.orEmpty() }
            assumeFalse("Bu cihaz HDR işleyemiyor", noHdr)
            throw e
        }
        val o = Probe.read(context, Uri.fromFile(files.single()))
        Log.i("SONUC", "paylaş hdr | kodlayabilir=${Probe.canEncodeHdr()} -> hdr=${o.isHdr} ${o.videoMime} ${o.sizeBytes}")
        assertEquals(if (o.isHdr) "video/hevc" else "video/avc", o.videoMime)
        if (!Probe.canEncodeHdr()) assertFalse(o.isHdr)
        files.forEach { it.delete() }
    }

    @Test fun parcaKesme() = runBlocking {
        val video = find("uzun")
        val src = Probe.read(context, video.uri)
        val out = file("parca.mp4")
        val plan = Planner.sharePlan(Planner.shareBudget(src, 1), ShareChoice(null, null), 60_000L..70_000L, src.durationMs)
        Compressor(context).run(video.uri, src, plan, out, 0) { _, _ -> }
        val o = Probe.read(context, Uri.fromFile(out))
        assertTrue("süre ${o.durationMs}", abs(o.durationMs - 10_000) < 400)
        assertTrue(o.hasAudio)
        out.delete()
        Unit
    }

    /** Dondurulan iş ilerlememeli, çözülünce kaldığı yerden bitmeli. */
    @Test fun duraklatVeSurdur() = runBlocking {
        val video = find("yatay")
        val src = Probe.read(context, video.uri)
        val plan = (Planner.plan(src, Preset.BEST) as PlanResult.Ok).plan
        val out = file("durak.mp4")
        val paused = MutableStateFlow(false)
        var ticks = 0
        val work = async(Dispatchers.Default) { X265(context).run(video, src, plan, out, paused) { _, _ -> ticks++ } }
        delay(3000)
        paused.value = true
        delay(1500)
        val before = ticks
        val size = out.length()
        delay(4000)
        assertFalse("Dondurulmadan bitti; örnek çok kısa", work.isCompleted)
        assertEquals("ilerleme sürüyor", before, ticks)
        assertEquals("dosya büyüyor", size, out.length())
        paused.value = false
        work.await()
        assertTrue(abs(Probe.read(context, Uri.fromFile(out)).durationMs - src.durationMs) < 400)
        out.delete()
        Unit
    }
}
