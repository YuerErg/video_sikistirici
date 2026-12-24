package com.yuererg.videokucultucu.ui

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Orijinali silme akışı. Önce küçültülmüş dosyanın sağlamlığı denetlenir, sonra kullanıcı onaylar:
 * Android 11+ sistemin kendi onay penceresiyle, diğer durumlarda uygulamanın penceresiyle.
 */
@Composable
fun rememberDeleteOriginal(onChanged: () -> Unit): (OutputItem) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<Record?>(null) }
    var retry by remember { mutableStateOf<Record?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    // Lambda kendini çağırabilsin diye tutucu: Android 10, izin verildikten sonra yeniden silinmesini ister.
    val delete = remember { arrayOfNulls<(Record) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val again = retry
        retry = null
        if (result.resultCode == Activity.RESULT_OK && again != null) delete[0]?.invoke(again) else onChanged()
    }
    delete[0] = { record ->
        scope.launch {
            try {
                if (!withContext(Dispatchers.IO) { deleteDirectly(context, record) }) message = "Orijinal video silinemedi."
                onChanged()
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                    retry = record
                    launcher.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
                } else {
                    Log.e("DeleteOriginal", "Silinemedi", e)
                    message = "Android bu videonun silinmesine izin vermedi."
                }
            }
        }
    }

    confirm?.let { record ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Orijinal video silinsin mi?", style = MaterialTheme.typography.titleLarge) },
            text = {
                Text(
                    "${record.originalName} (${formatSize(record.originalSize)}) kalıcı olarak silinir. Küçültülmüş hali kalır.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton({ confirm = null; delete[0]?.invoke(record) }) {
                    Text("Sil", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton({ confirm = null }) { Text("Vazgeç", style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
    message?.let { text ->
        AlertDialog(
            onDismissRequest = { message = null },
            text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
            confirmButton = { TextButton({ message = null }) { Text("Tamam", style = MaterialTheme.typography.labelLarge) } },
        )
    }

    return request@{ item ->
        val record = item.record ?: return@request
        if (checking) return@request
        if (Jobs.list.value.any { !it.state.finished && it.video.uri == record.original }) {
            message = "Bu video şu an başka bir işlemde kullanılıyor. İşlem bitince silebilirsin."
            return@request
        }
        checking = true
        scope.launch {
            val check = withContext(Dispatchers.IO) { History.check(context, item) }
            checking = false
            when (check) {
                DeleteCheck.ORIGINAL_GONE -> {
                    message = "Orijinal video telefonda bulunamadı; silinmiş, taşınmış ya da değiştirilmiş olabilir."
                    onChanged()
                }
                DeleteCheck.OUTPUT_BROKEN ->
                    message = "Küçültülmüş dosya eksik görünüyor. Kayıp olmasın diye orijinal silinmedi."
                DeleteCheck.READY ->
                    if (Build.VERSION.SDK_INT >= 30 && record.original.scheme == "content") {
                        val intent = MediaStore.createDeleteRequest(context.contentResolver, listOf(record.original))
                        launcher.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                    } else confirm = record
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun deleteDirectly(context: Context, record: Record): Boolean {
    if (record.original.scheme == "file") return File(record.original.path!!).delete()
    context.contentResolver.delete(record.original, null, null)
    return !History.originalExists(context, record)
}
