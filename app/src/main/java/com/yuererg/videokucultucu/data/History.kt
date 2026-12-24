package com.yuererg.videokucultucu.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.AtomicFile
import android.util.Log
import com.yuererg.videokucultucu.core.OutputStore
import com.yuererg.videokucultucu.core.Preset
import com.yuererg.videokucultucu.core.Probe
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** Bir çıktının hangi orijinalden üretildiği. Orijinali güvenle silebilmek için saklanır. */
data class Record(
    val output: Uri,
    val outputName: String,
    val outputSize: Long,
    val original: Uri,
    val originalName: String,
    val originalSize: Long,
    val originalDurationMs: Long,
    val preset: Preset,
    /** Aynı videodan bölünen parçalarda ortaktır; tek dosyada null. */
    val group: String? = null,
)

/** "Küçültülenler" sekmesindeki bir dosya. Eski sürümde üretilen dosyalarda [record] yoktur. */
data class OutputItem(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val audio: Boolean,
    val record: Record?,
    val originalExists: Boolean,
) {
    val key get() = (if (audio) "a" else "v") + uri.lastPathSegment
    /** x265 çıktısı mı? Kaydı olmayan dosyada (ör. uygulama yeniden kurulduysa) adından anlaşılır. */
    val isBest get() = !audio && (record?.preset?.isBest ?: name.contains("_eniyi"))
    /** Paylaşım için küçültülen (ya da eski seçeneklerle yapılan) video: orijinali silinmez, paylaşıldıktan sonra kendisi silinebilir. */
    val isShare get() = !audio && !isBest
    val canDeleteOriginal get() = isBest && record != null && originalExists
}

/** Listede tek satır: tek dosya ya da aynı videonun parçaları. */
data class OutputGroup(val items: List<OutputItem>) {
    val first get() = items.first()
    val uris get() = items.map { it.uri }
    val sizeBytes get() = items.sumOf { it.sizeBytes }
}

/** Parçaları sırasıyla bir araya getirir; satırların sırası değişmez. */
fun List<OutputItem>.grouped(): List<OutputGroup> =
    groupBy { it.record?.group ?: it.key }.values.map { parts ->
        OutputGroup(parts.sortedWith(compareBy({ it.name.length }, { it.name })))
    }

enum class DeleteCheck { READY, ORIGINAL_GONE, OUTPUT_BROKEN }

object History {
    private const val TAG = "History"

    private fun file(context: Context) = AtomicFile(File(context.filesDir, "kucultulenler.json"))

    @Synchronized
    fun records(context: Context): List<Record> {
        val f = file(context)
        if (!f.baseFile.exists()) return emptyList()
        return try {
            val array = JSONArray(String(f.readFully()))
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Record(
                    Uri.parse(o.getString("cikti")), o.getString("ciktiAd"), o.getLong("ciktiBoyut"),
                    Uri.parse(o.getString("orijinal")), o.getString("orijinalAd"), o.getLong("orijinalBoyut"),
                    o.getLong("orijinalSure"), Preset.valueOf(o.getString("secenek")),
                    if (o.isNull("grup")) null else o.getString("grup"),
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Kayıtlar okunamadı", e)
            emptyList()
        }
    }

    @Synchronized
    fun add(context: Context, record: Record) {
        val array = JSONArray()
        (records(context) + record).forEach {
            array.put(
                JSONObject()
                    .put("cikti", it.output.toString()).put("ciktiAd", it.outputName).put("ciktiBoyut", it.outputSize)
                    .put("orijinal", it.original.toString()).put("orijinalAd", it.originalName)
                    .put("orijinalBoyut", it.originalSize).put("orijinalSure", it.originalDurationMs)
                    .put("secenek", it.preset.name).put("grup", it.group)
            )
        }
        val f = file(context)
        val stream = f.startWrite()
        try {
            stream.write(array.toString().toByteArray())
            f.finishWrite(stream)
        } catch (e: Exception) {
            f.failWrite(stream)
            throw e
        }
    }

    /** Uygulamanın klasörlerindeki videolar ve sesler, yeniden eskiye. */
    fun outputs(context: Context): List<OutputItem> {
        val records = records(context)
        val found = query(context, audio = false, records) + query(context, audio = true, records)
        return found.sortedByDescending { it.second }.map { it.first }
    }

    private fun query(context: Context, audio: Boolean, records: List<Record>): List<Pair<OutputItem, Long>> {
        val collection =
            if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        val columns = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATA,
        )
        if (!audio) columns += listOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT)
        val result = ArrayList<Pair<OutputItem, Long>>()
        context.contentResolver.query(collection, columns.toTypedArray(), null, null, null)?.use { q ->
            while (q.moveToNext()) {
                val path = q.getString(5) ?: continue
                if (File(path).parentFile?.name !in OutputStore.FOLDERS) continue
                val id = q.getLong(0)
                val size = q.getLong(2).takeIf { it > 0 } ?: File(path).length()
                // Medya dizini sıfırlanırsa numaralar başka dosyaya geçebilir; boyut da tutmalı.
                val record = records.lastOrNull {
                    it.outputSize == size && (it.preset == Preset.AUDIO) == audio && it.output.lastPathSegment == id.toString()
                }
                val item = OutputItem(
                    ContentUris.withAppendedId(collection, id), q.getString(1) ?: File(path).name, size, q.getLong(3),
                    if (audio) 0 else q.getInt(6), if (audio) 0 else q.getInt(7), audio, record,
                    originalExists = !audio && record != null && originalExists(context, record),
                )
                result += item to q.getLong(4)
            }
        }
        return result
    }

    /** Kayıttaki adreste hâlâ aynı ad ve boyutta dosya var mı? Başka bir dosya asla silinmemeli. */
    fun originalExists(context: Context, record: Record): Boolean = try {
        if (record.original.scheme == "file") {
            File(record.original.path!!).let { it.isFile && it.length() == record.originalSize }
        } else {
            val name = context.contentResolver.query(record.original, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            name == record.originalName &&
                context.contentResolver.openAssetFileDescriptor(record.original, "r")?.use { it.length } == record.originalSize
        }
    } catch (e: Exception) {
        false
    }

    /** Silmeden hemen önce: orijinal yerinde mi, küçültülmüş dosya sağlam ve tam mı? */
    fun check(context: Context, item: OutputItem): DeleteCheck {
        val record = item.record ?: return DeleteCheck.ORIGINAL_GONE
        if (!originalExists(context, record)) return DeleteCheck.ORIGINAL_GONE
        val output = runCatching { Probe.read(context, item.uri) }.getOrNull()
        val intact = output != null && output.videoMime != null && output.sizeBytes == record.outputSize &&
            coversWhole(record.originalDurationMs, output.durationMs)
        return if (intact) DeleteCheck.READY else DeleteCheck.OUTPUT_BROKEN
    }

    /** Çıktının süresi orijinalinkini karşılıyor mu (1 sn ya da %1 pay)? */
    fun coversWhole(originalMs: Long, outputMs: Long) =
        originalMs > 0 && outputMs > 0 && abs(originalMs - outputMs) <= max(1000L, originalMs / 100)
}
