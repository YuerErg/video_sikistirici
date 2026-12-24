package com.yuererg.videokucultucu.core

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/** Biten dosyayı galeriye taşır: videolar Movies/VideoKucultucu, sesler Music/VideoKucultucu. */
class OutputStore(private val context: Context) {

    private val tempDir = File(context.externalCacheDir ?: context.cacheDir, "isler")

    fun newTempFile(name: String): File {
        tempDir.mkdirs()
        return File(tempDir, name)
    }

    fun clearTemp() {
        tempDir.listFiles()?.forEach { it.delete() }
    }

    /** Geçici dosya + galeriye kopya aynı anda yer kaplar. */
    fun hasRoomFor(estimatedBytes: Long): Boolean {
        tempDir.mkdirs()
        return StatFs(tempDir.path).availableBytes > estimatedBytes * 2 + 100_000_000
    }

    suspend fun publish(temp: File, name: String, audio: Boolean, takenAtMs: Long): Uri = withContext(Dispatchers.IO) {
        val uri = if (Build.VERSION.SDK_INT >= 29) insert(temp, name, audio, takenAtMs) else copyLegacy(temp, name, audio)
        temp.delete()
        uri
    }

    private fun insert(temp: File, name: String, audio: Boolean, takenAtMs: Long): Uri {
        val resolver = context.contentResolver
        val collection =
            if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (audio) "audio/mp4" else "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) "Music/" else "Movies/") + FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (!audio && takenAtMs > 0) put(MediaStore.MediaColumns.DATE_TAKEN, takenAtMs)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Galeriye kaydedilemedi")
        try {
            resolver.openOutputStream(uri)!!.use { out -> temp.inputStream().use { it.copyTo(out, 1 shl 20) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    @Suppress("DEPRECATION")
    private suspend fun copyLegacy(temp: File, name: String, audio: Boolean): Uri {
        val type = if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val dir = File(Environment.getExternalStoragePublicDirectory(type), FOLDER).apply { mkdirs() }
        var target = File(dir, name)
        var n = 1
        while (target.exists()) target = File(dir, "${name.substringBeforeLast('.')} (${n++}).${name.substringAfterLast('.')}")
        try {
            temp.copyTo(target)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return suspendCancellableCoroutine { cont ->
            MediaScannerConnection.scanFile(context, arrayOf(target.path), null) { _, uri ->
                cont.resume(uri ?: Uri.fromFile(target))
            }
        }
    }

    companion object {
        const val FOLDER = "VideoKucultucu"

        /** Uygulamanın yazdığı bütün klasörler; ikincisi eski adıyla kaydedilmiş dosyalar için. */
        val FOLDERS = setOf(FOLDER, "VideoSikistirici")
    }
}
