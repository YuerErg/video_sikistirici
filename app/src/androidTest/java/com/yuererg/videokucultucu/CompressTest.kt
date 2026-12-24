package com.yuererg.videokucultucu

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuererg.videokucultucu.core.Compressor
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import com.yuererg.videokucultucu.core.X265
import com.yuererg.videokucultucu.data.Video
import com.yuererg.videokucultucu.data.VideoRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.min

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
        assertTrue("Test videoları bulunamadı", videos.size >= 6)
    }

    @Test fun listeBuyuktenKucuge() =
        assertEquals(videos.map { it.sizeBytes }.sortedDescending(), videos.map { it.sizeBytes })

    @Test fun yatay() = all("yatay")
    @Test fun dikey() = all("dikey")
    @Test fun sessiz() = all("sessiz")
    @Test fun hdr() = all("hdr")
    @Test fun kucuk() = all("kucuk")
    @Test fun uzunWhatsapp64() = check(find("uzun"), Preset.WHATSAPP_64)

    private fun find(name: String) = videos.first { it.name.startsWith(name) }

    private fun all(name: String) = Preset.entries.forEach { check(find(name), it) }

    private fun check(video: Video, preset: Preset) = runBlocking {
        val src = Probe.read(context, video.uri)
        val result = Planner.plan(src, preset, Probe.optimalCodec(src))
        if (preset == Preset.AUDIO && !src.hasAudio) {
            assertTrue(result is PlanResult.Impossible)
            return@runBlocking
        }
        val plan = (result as PlanResult.Ok).plan
        val out = File(context.cacheDir, "test.mp4")
        val started = System.currentTimeMillis()
        val taken = 1_600_000_000_000L
        if (plan.crf != null) X265(context).run(video.copy(takenAtMs = taken), src, plan, out) { }
        else Compressor(context).run(video.uri, src, plan, out, taken) { _, _ -> }
        val o = Probe.read(context, Uri.fromFile(out))
        Log.i(
            "SONUC", "${video.name} | $preset | ${src.width}x${src.height}@${src.fps} ${src.videoMime} ${src.sizeBytes} -> " +
                "${o.width}x${o.height}@${o.fps} ${o.videoMime} ${o.audioMime} ${o.sizeBytes} " +
                "(tahmin ${plan.estimatedBytes}, hedef ${plan.videoBitrate}, gerçek ${o.videoBitrate}) hdr=${o.isHdr} " +
                "${System.currentTimeMillis() - started} ms",
        )
        assertTrue("süre ${src.durationMs} -> ${o.durationMs}", abs(o.durationMs - src.durationMs) < 400)
        assertEquals("ses izi", src.hasAudio, o.hasAudio)
        if (preset == Preset.AUDIO) {
            assertEquals(null, o.videoMime)
            return@runBlocking
        }
        assertEquals(plan.codec!!.mime, o.videoMime)
        if (plan.crf != null) assertEquals("HDR korunmalı", src.isHdr, o.isHdr)
        assertEquals("yön korunmalı", src.width > src.height, o.width > o.height)
        val side = plan.shortSide ?: src.shortSide
        assertTrue("kısa kenar $side beklenirken ${o.shortSide}", abs(min(o.width, o.height) - side) <= 8)
        preset.maxBytes?.let { assertTrue("${o.sizeBytes} > $it", o.sizeBytes <= it) }
        out.delete()
    }
}
