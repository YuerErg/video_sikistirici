package com.yuererg.videokucultucu.ui

import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.LayoutInflater
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.yuererg.videokucultucu.R

class PlayerHolder(val player: ExoPlayer) {
    var error by mutableStateOf(false)
    var landscape by mutableStateOf(true)
}

/** Oynatıcı ekranla birlikte açılır ve kapanır; uygulama arkaya geçince duraklar. */
@Composable
fun rememberPlayer(uris: List<Uri>, autoPlay: Boolean): PlayerHolder {
    val context = LocalContext.current
    val holder = remember(uris) {
        PlayerHolder(
            ExoPlayer.Builder(context)
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    /* handleAudioFocus= */ true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
        ).apply {
            player.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) { error = true }
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width > 0) landscape = size.width * size.pixelWidthHeightRatio >= size.height
                }
            })
            player.setMediaItems(uris.map(MediaItem::fromUri))
            player.playWhenReady = autoPlay
            player.prepare()
        }
    }
    DisposableEffect(holder) { onDispose { holder.player.release() } }
    LifecycleStartEffect(holder) { onStopOrDispose { holder.player.pause() } }
    return holder
}

@Composable
fun VideoSurface(holder: PlayerHolder, fullscreen: Boolean?, onFullscreen: (Boolean) -> Unit, modifier: Modifier) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { LayoutInflater.from(it).inflate(R.layout.player, null) as PlayerView },
            update = { view ->
                view.player = holder.player
                val parts = holder.player.mediaItemCount > 1
                view.setShowNextButton(parts)
                view.setShowPreviousButton(parts)
                if (fullscreen != null) {
                    view.setFullscreenButtonClickListener { onFullscreen(it) }
                    view.setFullscreenButtonState(fullscreen)
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (holder.error) Text(
            "Telefon bu video biçimini oynatamıyor.", Modifier.padding(24.dp),
            style = MaterialTheme.typography.titleSmall, color = Color.White, textAlign = TextAlign.Center,
        )
    }
}

/** Tam ekranda sistem çubuklarını gizler ve yatay videoyu yatay çevirir. */
@Composable
fun FullscreenMode(landscape: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(landscape) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** Biten dosyayı oynatır (ses dosyaları dahil); parçalar arka arkaya oynar. */
@Composable
fun PlayerScreen(uris: List<Uri>, title: String, onBack: () -> Unit) {
    val holder = rememberPlayer(uris, autoPlay = true)
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    BackHandler(fullscreen) { fullscreen = false }
    if (fullscreen) FullscreenMode(holder.landscape)
    Column(Modifier.fillMaxSize().then(if (fullscreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding())) {
        if (!fullscreen) TopBar(title, onBack)
        VideoSurface(holder, fullscreen, { fullscreen = it }, Modifier.fillMaxWidth().weight(1f))
    }
}
