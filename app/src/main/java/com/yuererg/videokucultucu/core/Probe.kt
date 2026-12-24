package com.yuererg.videokucultucu.core

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlin.math.min

object Probe {
    private const val TAG = "Probe"

    /** Dosyanın içindeki izleri okur. Okunamayan dosyada istisna atar. */
    fun read(context: Context, uri: Uri): SourceInfo {
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")!!.use { it.length }
        var durationMs = 0L
        var width = 0
        var height = 0
        var frameCount = 0
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            fun int(key: Int) = retriever.extractMetadata(key)?.toIntOrNull() ?: 0
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            width = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            height = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) {
                width = height.also { height = width }
            }
            if (Build.VERSION.SDK_INT >= 28) frameCount = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
        } finally {
            retriever.release()
        }

        var videoMime: String? = null
        var audioMime: String? = null
        var audioBitrate = 0
        var videoTrackBitrate = 0
        var fps = 0f
        var hdr = false
        var dolbyOnly = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoMime == null) {
                    videoMime = mime
                    fps = f.number(MediaFormat.KEY_FRAME_RATE)
                    videoTrackBitrate = f.number(MediaFormat.KEY_BIT_RATE).toInt()
                    val transfer = f.number(MediaFormat.KEY_COLOR_TRANSFER).toInt()
                    dolbyOnly = mime == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION &&
                        f.number(MediaFormat.KEY_PROFILE).toInt() == MediaCodecInfo.CodecProfileLevel.DolbyVisionProfileDvheStn
                    hdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084
                } else if (mime.startsWith("audio/") && audioMime == null) {
                    audioMime = mime
                    audioBitrate = f.number(MediaFormat.KEY_BIT_RATE).toInt()
                }
            }
        } finally {
            extractor.release()
        }

        if (frameCount > 1 && durationMs > 0) fps = frameCount * 1000f / durationMs
        if (fps !in 1f..1000f) fps = 30f
        val total = if (durationMs > 0) size * 8000 / durationMs else 0
        val videoBitrate = when {
            videoTrackBitrate > 0 -> min(videoTrackBitrate.toLong(), total)
            else -> total - (if (audioMime == null) 0 else audioBitrate.takeIf { it > 0 } ?: 128_000)
        }.coerceIn(50_000L, 400_000_000L).toInt()

        return SourceInfo(
            size, durationMs, width, height, fps, videoMime, videoBitrate, audioMime, audioBitrate, hdr, dolbyOnly,
        ).also { Log.i(TAG, "$it") }
    }

    /** Telefonun donanımı HDR'yi koruyarak kodlayabiliyor mu? */
    fun canEncodeHdr(): Boolean = Build.VERSION.SDK_INT >= 33 &&
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            c.isEncoder && !c.isAlias && c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) } &&
                c.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC)
                    .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_HdrEditing)
        }

    /** Paylaşım videosu HDR kalabilir mi? */
    fun keepsHdr(src: SourceInfo) = src.isHdr && !src.dolbyOnlyColors && canEncodeHdr()

    private fun MediaFormat.number(key: String): Float {
        if (!containsKey(key)) return 0f
        return runCatching { getInteger(key).toFloat() }.getOrElse { runCatching { getFloat(key) }.getOrDefault(0f) }
    }
}
