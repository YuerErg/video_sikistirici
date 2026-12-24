package com.yuererg.videokucultucu.ui

import android.Manifest.permission
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yuererg.videokucultucu.AppViewModel
import com.yuererg.videokucultucu.R
import com.yuererg.videokucultucu.Screen
import com.yuererg.videokucultucu.core.JobState
import com.yuererg.videokucultucu.core.Jobs
import com.yuererg.videokucultucu.data.Shares
import com.yuererg.videokucultucu.data.mediaKey

enum class Access { NONE, PARTIAL, FULL }

private fun Context.has(name: String) = ContextCompat.checkSelfPermission(this, name) == PERMISSION_GRANTED

private fun Context.access(): Access = when {
    Build.VERSION.SDK_INT >= 33 && has(permission.READ_MEDIA_VIDEO) -> Access.FULL
    Build.VERSION.SDK_INT >= 34 && has(permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.PARTIAL
    Build.VERSION.SDK_INT in 29..32 && has(permission.READ_EXTERNAL_STORAGE) -> Access.FULL
    Build.VERSION.SDK_INT <= 28 && has(permission.WRITE_EXTERNAL_STORAGE) && has(permission.READ_EXTERNAL_STORAGE) -> Access.FULL
    else -> Access.NONE
}

private val mediaPermissions: Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        permission.READ_MEDIA_VIDEO, permission.READ_MEDIA_VISUAL_USER_SELECTED, permission.POST_NOTIFICATIONS,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(permission.READ_MEDIA_VIDEO, permission.POST_NOTIFICATIONS)
    Build.VERSION.SDK_INT >= 29 -> arrayOf(permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(permission.READ_EXTERNAL_STORAGE, permission.WRITE_EXTERNAL_STORAGE)
}

private fun Context.openAppSettings() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
)

fun Context.openAllFilesSettings() {
    val direct = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", packageName, null))
    runCatching { startActivity(direct) }
        .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
}

@Composable
fun App(model: AppViewModel) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var access by remember { mutableStateOf(context.access()) }
    var blocked by rememberSaveable { mutableStateOf(false) }
    val jobs by Jobs.list.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val historyState = rememberLazyListState()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = context.access()
        // Android bir daha sormuyorsa düğme uygulama ayarlarını açar.
        blocked = access != Access.FULL && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, mediaPermissions[0])
        if (access != Access.NONE) model.refresh()
    }
    val ask = { if (blocked) context.openAppSettings() else launcher.launch(mediaPermissions) }

    LifecycleResumeEffect(Unit) {
        access = context.access()
        if (access != Access.NONE) model.refresh()
        onPauseOrDispose { }
    }
    // Paylaşım ekranından dönünce, bir uygulama seçildiyse sıkıştırılmış videonun silinmesi sorulur.
    val shareVersion by Shares.version.collectAsStateWithLifecycle()
    val askDelete = rememberDeleteCompressed(model::refresh)
    LifecycleResumeEffect(shareVersion) {
        val keys = Shares.takeQuestion(context)
        val items = model.outputs.filter { it.isShare && it.uri.mediaKey in keys }
        if (items.isNotEmpty()) askDelete(items)
        onPauseOrDispose { }
    }
    model.message?.let { text -> MessageDialog(text) { model.message = null } }

    val doneCount = jobs.count { it.state is JobState.Done }
    LaunchedEffect(doneCount) { if (doneCount > 0 && access != Access.NONE) model.refresh() }

    BackHandler(enabled = model.canGoBack) { model.back() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (access == Access.NONE) {
            PermissionScreen(blocked, ask)
            return@Surface
        }
        AnimatedContent(
            targetState = model.screen,
            transitionSpec = {
                val forward = targetState != Screen.Home
                val dir = if (forward) 1 else -1
                (slideInHorizontally { it / 8 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 8 * dir } + fadeOut())
            },
            label = "ekran",
        ) { screen ->
            when (screen) {
                Screen.Home -> HomeScreen(model, listState, historyState, jobs, access == Access.PARTIAL, ask)
                is Screen.Detail -> DetailScreen(model, screen.video)
                Screen.JobList -> JobsScreen(model, jobs)
                is Screen.Player -> PlayerScreen(screen.uris, screen.title, model::back)
            }
        }
    }
}

@Composable
private fun PermissionScreen(blocked: Boolean, onAsk: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(72.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_stat), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Spacer(Modifier.height(28.dp))
        Text("Telefonunda en çok yeri hangi videolar kaplıyor?", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text(
            if (blocked) "Video izni kapalı. Ayarlarda İzinler bölümünden “Fotoğraflar ve videolar”a izin ver, sonra buraya dön."
            else "Videoları bulup büyükten küçüğe sıralayabilmem için erişim izni gerekiyor. Videolar telefonundan çıkmaz; uygulamanın internet izni yok.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(32.dp))
        Button(onAsk, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium) {
            Text(if (blocked) "Ayarları aç" else "Videolara izin ver", style = MaterialTheme.typography.labelLarge)
        }
    }
}
