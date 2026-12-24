package com.yuererg.videokucultucu

import com.yuererg.videokucultucu.core.Codec
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.SourceInfo
import org.junit.Assert.assertEquals
import com.yuererg.videokucultucu.data.History
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private fun source(
        seconds: Int, w: Int = 1920, h: Int = 1080, fps: Float = 30f, mbps: Double = 17.0,
        mime: String = "video/avc", audio: String? = "audio/mp4a-latm", audioRate: Int = 192_000,
    ): SourceInfo {
        val video = (mbps * 1e6).toInt()
        return SourceInfo(
            ((video.toLong() + audioRate) * seconds / 8), seconds * 1000L, w, h, fps, mime, video, audio, audioRate,
        )
    }

    private fun plan(s: SourceInfo, p: Preset, c: Codec = Codec.HEVC): Plan = (Planner.plan(s, p, c) as PlanResult.Ok).plan

    @Test fun `whatsapp tahmini hicbir surede siniri asmaz`() {
        for (preset in listOf(Preset.WHATSAPP_100, Preset.WHATSAPP_64)) for (sec in listOf(5, 60, 180, 600, 1800, 3000)) {
            val p = plan(source(sec), preset)
            assertTrue("$preset $sec sn: ${p.estimatedBytes}", p.estimatedBytes <= preset.maxBytes!!)
            assertEquals(Codec.AVC, p.codec)
        }
    }

    @Test fun `uzun video dusuk cozunurluge iner, cok uzunu reddedilir`() {
        assertEquals(720, plan(source(120), Preset.WHATSAPP_64).shortSide)
        assertTrue(plan(source(1500), Preset.WHATSAPP_64).shortSide!! < 480)
        assertTrue(Planner.plan(source(3 * 3600), Preset.WHATSAPP_64) is PlanResult.Impossible)
    }

    @Test fun `720p yalnizca kucultur`() {
        assertEquals(720, plan(source(60, 3840, 2160), Preset.P720).shortSide)
        assertEquals(720, plan(source(60, 1080, 1920), Preset.P720).shortSide)
        assertNull(plan(source(60, 854, 480, mbps = 2.0), Preset.P720).shortSide)
    }

    @Test fun `kalite kayipsiz cozunurluk ve kare hizina dokunmaz, dosyayi kucultur`() {
        for (s in listOf(source(60), source(60, 3840, 2160, mbps = 45.0), source(60, fps = 60f, mbps = 20.0, mime = "video/hevc"), source(60, mbps = 1.0))) {
            val p = plan(s, Preset.OPTIMAL)
            assertNull(p.shortSide)
            assertNull(p.maxFps)
            assertTrue("$s -> ${p.videoBitrate}", p.videoBitrate < s.videoBitrate)
        }
        assertEquals(6_000_000, plan(source(60), Preset.OPTIMAL).videoBitrate)
    }

    @Test fun `hicbir secenek bit hizini kaynagin ustune cikarmaz`() {
        for (mbps in listOf(0.2, 0.5, 1.0, 3.0, 50.0)) for (mime in listOf("video/avc", "video/hevc", "video/av01")) {
            val s = source(60, 1280, 720, mbps = mbps, mime = mime)
            for (p in Preset.entries - Preset.AUDIO) assertTrue("$mbps $mime $p", plan(s, p).videoBitrate <= s.videoBitrate)
        }
    }

    @Test fun `eksik cikti varken orijinal silinmez`() {
        assertTrue(History.coversWhole(60_000, 59_950))
        assertTrue(History.coversWhole(3_600_000, 3_590_000))
        assertFalse(History.coversWhole(60_000, 45_000))
        assertFalse(History.coversWhole(3_600_000, 3_000_000))
        assertFalse(History.coversWhole(60_000, 0))
        assertFalse(History.coversWhole(0, 60_000))
    }

    @Test fun `en iyi secenek her zaman orijinalden kucuk ust sinir koyar`() {
        for (s in listOf(source(60), source(5), source(60, 3840, 2160, mbps = 45.0), source(60, mbps = 1.0, mime = "video/hevc"))) {
            val p = plan(s, Preset.BEST)
            assertTrue(p.estimatedBytes < s.sizeBytes)
            assertEquals(22, p.crf)
        }
        assertEquals("slow", plan(source(60), Preset.BEST).x265Speed)
        assertEquals("medium", plan(source(60, 2160, 3840), Preset.BEST).x265Speed)
        assertTrue(Planner.plan(source(60).copy(dolbyOnlyColors = true), Preset.BEST) is PlanResult.Impossible)
    }

    @Test fun `ses secenegi`() {
        assertNull("AAC kopyalanır", plan(source(60), Preset.AUDIO).audioBitrate)
        assertEquals(192_000, plan(source(60, audio = "audio/opus"), Preset.AUDIO).audioBitrate)
        assertTrue(Planner.plan(source(60, audio = null), Preset.AUDIO) is PlanResult.Impossible)
    }

    @Test fun `60 fps whatsapp icin 30a iner`() = assertEquals(30, plan(source(60, fps = 60f), Preset.WHATSAPP_100).maxFps)
}
