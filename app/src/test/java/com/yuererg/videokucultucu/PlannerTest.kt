package com.yuererg.videokucultucu

import com.yuererg.videokucultucu.core.Codec
import com.yuererg.videokucultucu.core.Plan
import com.yuererg.videokucultucu.core.PlanResult
import com.yuererg.videokucultucu.core.Planner
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.ShareChoice
import com.yuererg.videokucultucu.core.ShareMaker
import com.yuererg.videokucultucu.core.SourceInfo
import com.yuererg.videokucultucu.data.History
import org.junit.Assert.assertEquals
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

    private fun plan(s: SourceInfo, p: Preset): Plan = (Planner.plan(s, p) as PlanResult.Ok).plan

    @Test fun `paylasimda hicbir parca siniri asmaz`() {
        for (sec in listOf(60, 180, 600, 1800, 7200, 36_000)) for (audio in listOf("audio/mp4a-latm", "audio/opus", null)) {
            val s = source(sec, audio = audio)
            val b = Planner.shareBudget(s, Planner.shareParts(s))
            val sound = if (audio == null) 0 else b.audioBitrate ?: s.audioBitrate
            val bytes = (b.videoBitrate.toLong() + sound) * sec / b.parts / 8
            assertTrue("$sec sn, ${b.parts} parça: $bytes", bytes <= Planner.SHARE_LIMIT)
            assertTrue(b.videoBitrate <= s.videoBitrate)
        }
    }

    @Test fun `yalnizca cok uzun video bolunur`() {
        assertEquals(1, Planner.shareParts(source(60)))
        assertEquals(1, Planner.shareParts(source(600)))
        assertEquals(2, Planner.shareParts(source(1800)))
        assertEquals(8, Planner.shareParts(source(7200)))
    }

    @Test fun `parcalar videonun tamamini bosluksuz kaplar`() {
        assertEquals(listOf(null), Planner.shareRanges(60_000, 1))
        val ranges = Planner.shareRanges(100_001, 3).map { it!! }
        assertEquals(0L, ranges.first().first)
        assertEquals(100_001L, ranges.last().last)
        ranges.zipWithNext { a, b -> assertEquals(a.last, b.first) }
    }

    @Test fun `denenecek ayarlar orijinalden baslar ve buyutmez`() {
        val s = source(600)
        val choices = Planner.shareChoices(s, 1_000_000)
        assertEquals(ShareChoice(null, null), choices.first())
        assertTrue(choices.size in 2..6)
        assertTrue(choices.all { it.shortSide == null || it.shortSide!! < 1080 })
        assertEquals("Bol veride hiçbir şey küçültülmez", listOf(ShareChoice(null, null)), Planner.shareChoices(s, 12_000_000))
        assertTrue(ShareChoice(null, 30) in Planner.shareChoices(source(300, fps = 60f), 5_000_000))
        assertEquals(540, Planner.guessChoice(s, 1_000_000, choices).shortSide)
    }

    @Test fun `en yuksek puan kazanir, esitlikte orijinale yakin olan`() {
        val a = ShareChoice(null, null)
        val b = ShareChoice(720, null)
        assertEquals(a, Planner.pickChoice(listOf(a to 0.950, b to 0.951)).first)
        assertEquals(b, Planner.pickChoice(listOf(a to 0.90, b to 0.95)).first)
    }

    @Test fun `kalite kotuyse parca artar ama sonsuza dek degil`() {
        val s = source(1800)
        assertEquals(3, Planner.moreParts(s, Planner.shareBudget(s, 2)))
        assertNull(Planner.moreParts(s, Planner.shareBudget(s, 10)))
    }

    @Test fun `hdr yalnizca istenince ve H265 ile korunur`() {
        val s = source(600).copy(isHdr = true)
        val b = Planner.shareBudget(s, 1)
        val c = ShareChoice(null, null)
        assertEquals(Codec.HEVC, Planner.sharePlan(b, c, null, s.durationMs, keepHdr = true).codec)
        assertEquals(Codec.AVC, Planner.sharePlan(b, c, null, s.durationMs).codec)
        assertEquals(Planner.SHARE_LIMIT, Planner.sharePlan(b, c, null, s.durationMs, keepHdr = true).maxBytes)
    }

    @Test fun `ssim ciktisi okunur`() {
        val text = "n:1 Y:0.90 U:0.99 V:0.99 All:0.93 (11.5)\nn:2 Y:0.80 U:0.99 V:0.99 All:0.86 (8.5)\n"
        assertEquals(0.85, ShareMaker.averageSsim(text)!!, 1e-9)
        assertNull(ShareMaker.averageSsim(""))
    }

    @Test fun `en iyi secenek her zaman orijinalden kucuk ust sinir koyar`() {
        for (s in listOf(source(60), source(5), source(60, 3840, 2160, mbps = 45.0), source(60, mbps = 1.0, mime = "video/hevc"))) {
            val p = plan(s, Preset.BEST)
            assertTrue(p.estimatedBytes < s.sizeBytes)
            assertEquals(22, p.crf)
            assertEquals("slow", p.x265Speed)
            assertNull(p.shortSide)
        }
        assertTrue(Planner.plan(source(60).copy(dolbyOnlyColors = true), Preset.BEST) is PlanResult.Impossible)
    }

    @Test fun `1080p yalnizca daha buyuk videolarda secilir`() {
        for (s in listOf(source(60, 3840, 2160, mbps = 45.0), source(60, 2160, 3840, mbps = 45.0))) {
            assertEquals(1080, plan(s, Preset.BEST_1080).shortSide)
            assertTrue(plan(s, Preset.BEST_1080).estimatedBytes < plan(s, Preset.BEST).estimatedBytes)
        }
        assertTrue(Planner.plan(source(60), Preset.BEST_1080) is PlanResult.Impossible)
        assertTrue(Planner.plan(source(60, 720, 1280), Preset.BEST_1080) is PlanResult.Impossible)
    }

    @Test fun `hicbir secenek bit hizini kaynagin ustune cikarmaz`() {
        for (mbps in listOf(0.2, 0.5, 1.0, 3.0, 50.0)) for (mime in listOf("video/avc", "video/hevc", "video/av01")) {
            val s = source(60, 1280, 720, mbps = mbps, mime = mime)
            assertTrue("$mbps $mime", plan(s, Preset.BEST).videoBitrate <= s.videoBitrate)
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

    @Test fun `ses secenegi`() {
        assertNull("AAC kopyalanır", plan(source(60), Preset.AUDIO).audioBitrate)
        assertEquals(256_000, plan(source(60, audio = "audio/opus"), Preset.AUDIO).audioBitrate)
        assertTrue(Planner.plan(source(60, audio = null), Preset.AUDIO) is PlanResult.Impossible)
    }
}
