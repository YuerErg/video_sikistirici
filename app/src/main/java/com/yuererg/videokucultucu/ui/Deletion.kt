package com.yuererg.videokucultucu.ui

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.core.formatSize
import com.yuererg.videokucultucu.data.DeleteCheck
import com.yuererg.videokucultucu.data.History
import com.yuererg.videokucultucu.data.OutputItem
import com.yuererg.videokucultucu.data.Record
import com.yuererg.videokucultucu.data.Shares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ConfirmDelete(title: String, text: String, dismiss: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onDelete) {
                Text("Sil", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(dismiss, style = MaterialTheme.typography.labelLarge) } },
    )
}

@Composable
fun MessageDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(onDismiss) { Text("Tamam", style = MaterialTheme.typography.labelLarge) } },
    )
}

/**
 * Dosya silici. İkinci parametre true ise önce doğrudan silmeyi dener (kullanıcı uygulamada onayladı);
 * false ise Android 11+ sistemin kendi onay penceresini açar. Biterken gerçekten silinenler bildirilir.
 */
@Composable
private fun rememberFileDeleter(onFinished: (deleted: List<Uri>, error: String?) -> Unit): (List<Uri>, Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var waiting by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // Android 10, izin verildikten sonra silmenin yinelenmesini ister; bu yüzden adım kendini çağırabilmeli.
    val step = remember { arrayOfNulls<(List<Uri>, Boolean) -> Unit>(1) }

    fun finish(error: String?) {
        val asked = all
        scope.launch {
            val gone = withContext(Dispatchers.IO) { asked.filterNot { exists(context, it) } }
            onFinished(gone, error)
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val rest = waiting
        waiting = emptyList()
        if (result.resultCode == Activity.RESULT_OK && Build.VERSION.SDK_INT < 30 && rest.isNotEmpty()) step[0]?.invoke(rest, true)
        else finish(null)
    }

    @RequiresApi(30)
    fun askSystem(uris: List<Uri>) {
        try {
            val sender = MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
            waiting = uris
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (e: Exception) {
            Log.e("Deletion", "Silme penceresi açılamadı", e)
            finish("Android silme penceresini açamadı.")
        }
    }

    step[0] = { uris, direct ->
        if (!direct && Build.VERSION.SDK_INT >= 30) askSystem(uris)
        else scope.launch {
            val blocked = ArrayList<Uri>()
            var recovery: IntentSender? = null
            var failed = false
            withContext(Dispatchers.IO) {
                for (uri in uris) try {
                    if (uri.scheme == "file") {
                        if (!File(uri.path!!).delete()) failed = true
                    } else context.contentResolver.delete(uri, null, null)
                } catch (e: SecurityException) {
                    blocked += uri
                    if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException && recovery == null) {
                        recovery = e.userAction.actionIntent.intentSender
                    }
                }
            }
            val sender = recovery
            when {
                blocked.isEmpty() -> finish(if (failed) "Bazı dosyalar silinemedi." else null)
                Build.VERSION.SDK_INT >= 30 -> askSystem(blocked)
                sender != null -> {
                    waiting = blocked
                    launcher.launch(IntentSenderRequest.Builder(sender).build())
                }
                else -> finish("Android silmeye izin vermedi.")
            }
        }
    }
    return { uris, direct ->
        all = uris
        step[0]?.invoke(uris, direct)
    }
}

private fun exists(context: Context, uri: Uri): Boolean =
    if (uri.scheme == "file") File(uri.path!!).exists()
    else runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 }
    }.getOrNull() ?: false

/**
 * Bir ya da birçok orijinali silme akışı. Önce her küçültülmüş dosyanın sağlam ve eksiksiz olduğu
 * denetlenir; sorunlu olanların orijinaline dokunulmaz. Sonra kullanıcı onaylar.
 */
@Composable
fun rememberDeleteOriginals(onChanged: () -> Unit): (List<OutputItem>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<List<Record>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var skipped by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val delete = rememberFileDeleter { _, error ->
        message = listOfNotNull(error, skipped).joinToString("\n").ifEmpty { null }
        skipped = null
        onChanged()
    }

    if (confirm.isNotEmpty()) {
        val records = confirm
        val size = formatSize(records.sumOf { it.originalSize })
        ConfirmDelete(
            if (records.size == 1) "Orijinal video silinsin mi?" else "${records.size} orijinal video silinsin mi?",
            (if (records.size == 1) "${records[0].originalName} ($size)" else "Toplam $size") +
                " kalıcı olarak silinir. Sıkıştırılmış halleri kalır.",
            "Vazgeç", { confirm = emptyList() },
        ) {
            confirm = emptyList()
            delete(records.map { it.original }, true)
        }
    }
    message?.let { text -> MessageDialog(text) { message = null } }

    return request@{ items ->
        if (checking) return@request
        checking = true
        scope.launch {
            val busy = Jobs.list.value.filterNot { it.state.finished }.map { it.video.uri }.toSet()
            val results = withContext(Dispatchers.IO) {
                items.filter { it.record != null }.distinctBy { it.record!!.original }
                    .map { it.record!! to if (it.record.original in busy) null else History.check(context, it) }
            }
            checking = false
            val ready = results.filter { it.second == DeleteCheck.READY }.map { it.first }
            val notes = listOfNotNull(
                results.count { it.second == null }.takeIf { it > 0 }?.let { "$it video başka bir işte kullanılıyor, orijinali silinmedi." },
                results.count { it.second == DeleteCheck.OUTPUT_BROKEN }.takeIf { it > 0 }
                    ?.let { "$it videonun sıkıştırılmış hali eksik görünüyor. Kayıp olmasın diye orijinali silinmedi." },
                results.count { it.second == DeleteCheck.ORIGINAL_GONE }.takeIf { it > 0 }
                    ?.let { "$it orijinal video telefonda bulunamadı; silinmiş, taşınmış ya da değiştirilmiş olabilir." },
            ).joinToString("\n").ifEmpty { null }
            when {
                ready.isEmpty() -> {
                    message = notes
                    onChanged()
                }
                Build.VERSION.SDK_INT >= 30 && ready.all { it.original.scheme == "content" } -> {
                    skipped = notes
                    delete(ready.map { it.original }, false)
                }
                else -> {
                    skipped = notes
                    confirm = ready
                }
            }
        }
    }
}

/** Paylaşılan sıkıştırılmış videoyu (bütün parçalarıyla) onay alarak siler. */
@Composable
fun rememberDeleteCompressed(onChanged: () -> Unit): (List<OutputItem>) -> Unit {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf<List<OutputItem>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    val delete = rememberFileDeleter { deleted, error ->
        Shares.forget(context, deleted)
        Jobs.forget(deleted)
        message = error
        onChanged()
    }
    if (confirm.isNotEmpty()) {
        val items = confirm
        ConfirmDelete(
            "Sıkıştırılmış video silinsin mi?",
            "Gönderim bittiyse silebilirsin; bitmeden silersen video karşıya ulaşmayabilir.\n\n" +
                if (items.all { it.originalExists }) "Orijinal video telefonunda kalır."
                else "Dikkat: Orijinal video telefonda bulunamadı. Bu, elindeki tek kopya olabilir.",
            "Hayır", { confirm = emptyList() },
        ) {
            confirm = emptyList()
            delete(items.map { it.uri }, true)
        }
    }
    message?.let { text -> MessageDialog(text) { message = null } }
    return { confirm = it }
}
