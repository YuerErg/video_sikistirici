package com.yuererg.videosikistirici.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object Thumbnails {
    private val cache = object : LruCache<String, Bitmap>(40 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    // Aynı anda çok sayıda kare çözmek kaydırmayı takıltır.
    private val dispatcher = Dispatchers.IO.limitedParallelism(3)

    fun cached(uri: Uri): Bitmap? = cache.get(uri.toString())

    suspend fun load(context: Context, uri: Uri): Bitmap? = cached(uri) ?: withContext(dispatcher) {
        runCatching { decode(context, uri) }.getOrNull()?.also { cache.put(uri.toString(), it) }
    }

    @Suppress("DEPRECATION")
    private fun decode(context: Context, uri: Uri): Bitmap? {
        val size = Size(384, 384)
        return when {
            uri.scheme == "file" ->
                if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(File(uri.path!!), size, null)
                else ThumbnailUtils.createVideoThumbnail(uri.path!!, MediaStore.Video.Thumbnails.MINI_KIND)
            Build.VERSION.SDK_INT >= 29 -> context.contentResolver.loadThumbnail(uri, size, null)
            else -> MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver, ContentUris.parseId(uri), MediaStore.Video.Thumbnails.MINI_KIND, null,
            )
        }
    }
}
