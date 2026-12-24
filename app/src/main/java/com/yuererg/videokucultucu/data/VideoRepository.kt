package com.yuererg.videokucultucu.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.yuererg.videokucultucu.core.OutputStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class Video(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val folder: String,
    val takenAtMs: Long,
    val path: String?,
) {
    /** Bu uygulamanın kaydettiği dosya mı? */
    val isOutput get() = (path?.let { File(it).parentFile?.name } ?: folder) in OutputStore.FOLDERS
}

class VideoRepository(private val context: Context) {

    /** Android'in medya dizinindeki (iç depolama + SD kart) bütün videolar, büyükten küçüğe. */
    suspend fun indexed(): List<Video> = withContext(Dispatchers.IO) {
        val c = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.DATA,
        )
        val result = ArrayList<Video>()
        context.contentResolver.query(c, columns, null, null, null)?.use { q ->
            while (q.moveToNext()) {
                val path = q.getString(9)
                // Dizinde boyut bazen 0 kalıyor; gerçek boyutu dosyadan al.
                val size = q.getLong(2).takeIf { it > 0 } ?: path?.let { File(it).length() } ?: 0
                if (size <= 0) continue
                result += Video(
                    uri = ContentUris.withAppendedId(c, q.getLong(0)),
                    name = q.getString(1) ?: path?.substringAfterLast('/') ?: "Adsız video",
                    sizeBytes = size,
                    durationMs = q.getLong(3),
                    width = q.getInt(4),
                    height = q.getInt(5),
                    folder = q.getString(6) ?: "Dahili depolama",
                    takenAtMs = q.getLong(7).takeIf { it > 0 } ?: (q.getLong(8) * 1000),
                    path = path,
                )
            }
        }
        result.sortedByDescending { it.sizeBytes }
    }

    /**
     * .nomedia ile galeriden saklanan klasörlerdeki videolar (ör. WhatsApp'ta gönderilenler).
     * Android 11+ için "tüm dosyalara erişim" izni gerekir.
     */
    suspend fun hidden(known: List<Video>): List<Video> = withContext(Dispatchers.IO) {
        if (!canScanHidden()) return@withContext emptyList()
        val knownPaths = known.mapNotNullTo(HashSet()) { it.path }
        val roots = context.getExternalFilesDirs(null).filterNotNull()
            .map { File(it.path.substringBefore("/Android/")) }.distinct()
        val result = ArrayList<Video>()
        for (root in roots) {
            val stack = ArrayDeque(listOf(root))
            while (stack.isNotEmpty()) {
                coroutineContext.ensureActive()
                val dir = stack.removeLast()
                for (f in dir.listFiles() ?: continue) {
                    if (f.isDirectory) {
                        // Diğer uygulamaların özel alanları okunamaz; çöp kutusu da listelenmez.
                        val private = dir.name == "Android" && f.name in setOf("data", "obb")
                        if (!private && !f.name.startsWith(".Trash") && f.name !in OutputStore.FOLDERS) stack.addLast(f)
                    } else if (f.extension.lowercase() in EXTENSIONS && !f.name.startsWith(".trashed") &&
                        !f.name.startsWith(".pending") && f.path !in knownPaths && f.length() > 0
                    ) {
                        describe(f)?.let { result += it }
                    }
                }
            }
        }
        result
    }

    /** Dosya gerçekten görüntü içeriyorsa bilgilerini döndürür (.ts gibi uzantılar yanıltıcı olabilir). */
    private fun describe(file: File): Video? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            fun num(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0
            Video(
                uri = Uri.fromFile(file), name = file.name, sizeBytes = file.length(),
                durationMs = num(MediaMetadataRetriever.METADATA_KEY_DURATION),
                width = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(),
                height = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(),
                folder = file.parentFile?.name ?: "", takenAtMs = file.lastModified(), path = file.path,
            )
        } catch (e: RuntimeException) {
            Log.w("VideoRepository", "Okunamadı: $file", e)
            null
        } finally {
            r.release()
        }
    }

    companion object {
        private val EXTENSIONS = setOf(
            "mp4", "mkv", "mov", "webm", "3gp", "3g2", "avi", "m4v", "ts", "mts", "m2ts", "mpg", "mpeg", "flv", "wmv",
        )

        fun canScanHidden(): Boolean = when {
            Build.VERSION.SDK_INT >= 30 -> Environment.isExternalStorageManager()
            else -> Build.VERSION.SDK_INT <= 28
        }
    }
}
