package com.yuererg.videokucultucu.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Aynı dosyanın adresi farklı yazılabilir (external / external_primary); numarası değişmez. */
val Uri.mediaKey: String get() = if (scheme == "content") "no:$lastPathSegment" else toString()

/**
 * Paylaşma ve paylaşılanları hatırlama. Android gönderimin bittiğini bildirmez; yalnızca paylaşım
 * ekranında bir uygulama seçildiğini haber verir. "Paylaşıldı" burada bu demektir.
 */
object Shares {
    private const val EXTRA_KEYS = "dosyalar"
    private const val SHARED = "paylasilan"
    private const val ASK = "sorulacak"

    private fun prefs(context: Context) = context.getSharedPreferences("paylasim", Context.MODE_PRIVATE)

    /** Değiştikçe arayüz yenilensin diye sayaç. */
    private val _version = MutableStateFlow(0)
    val version = _version.asStateFlow()

    fun shared(context: Context): Set<String> = prefs(context).getStringSet(SHARED, emptySet())!!.toSet()

    /** Uygulamaya dönünce "silinsin mi?" diye sorulacak dosyalar; okununca unutulur. */
    fun takeQuestion(context: Context): Set<String> {
        val keys = prefs(context).getStringSet(ASK, emptySet())!!.toSet()
        if (keys.isNotEmpty()) prefs(context).edit().remove(ASK).apply()
        return keys
    }

    internal fun chosen(context: Context, keys: Collection<String>) {
        prefs(context).edit().putStringSet(SHARED, shared(context) + keys).putStringSet(ASK, keys.toSet()).apply()
        _version.value++
    }

    fun forget(context: Context, uris: Collection<Uri>) {
        prefs(context).edit().putStringSet(SHARED, shared(context) - uris.map { it.mediaKey }.toSet()).apply()
        _version.value++
    }

    /** @param remember paylaşım videosuysa true: seçim yapılınca silme sorulur */
    fun send(context: Context, uris: List<Uri>, audio: Boolean, remember: Boolean) {
        val open = ArrayList(uris.map { if (it.scheme == "file") contentUri(context, it) else it })
        val type = if (audio) "audio/mp4" else "video/*"
        val send = if (open.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, open.first())
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, open)
        send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = if (!remember) Intent.createChooser(send, "Paylaş") else {
            val keys = uris.map { it.mediaKey }.toTypedArray()
            val callback = Intent(context, ShareChosenReceiver::class.java).putExtra(EXTRA_KEYS, keys)
            // Android seçilen uygulamanın adını bu niyete ekler; bu yüzden değiştirilebilir olmalı.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, 0, callback, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
            Intent.createChooser(send, "Paylaş", pending.intentSender)
        }
        context.startActivity(chooser)
    }

    private fun contentUri(context: Context, uri: Uri): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.dosyalar", File(uri.path!!))

    internal fun keys(intent: Intent): List<String> = intent.getStringArrayExtra(EXTRA_KEYS)?.toList().orEmpty()
}

class ShareChosenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Shares.chosen(context, Shares.keys(intent))
}
