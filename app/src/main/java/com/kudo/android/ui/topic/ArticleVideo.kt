package com.kudo.android.ui.topic

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.kudo.android.KudoApplication
import com.kudo.android.media.articleVideoCalls

internal val LocalArticleVideoEnabled = staticCompositionLocalOf { true }
internal val LocalHideArticleVideoSpoiler = staticCompositionLocalOf<(() -> Unit)?> { null }

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun createArticlePlayer(context: Context): ExoPlayer {
    val app = (context.applicationContext as KudoApplication).container
    val data = OkHttpDataSource.Factory(articleVideoCalls(app.videoHttpClient, app.cookies))
        .setUserAgent(app.userAgent).setDefaultRequestProperties(mapOf("Referer" to "https://linux.do/"))
    return ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(data)).build()
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun ArticleVideo(video: ArticleBlock.Video, onLink: (String) -> Unit, tag: String = "article-video",
    playerFactory: (Context) -> ExoPlayer = ::createArticlePlayer) {
    val context = LocalContext.current
    val enabled = LocalArticleVideoEnabled.current
    val hideSpoiler = LocalHideArticleVideoSpoiler.current
    var started by remember(video) { mutableStateOf(false) }
    var attempt by remember(video) { mutableIntStateOf(0) }
    var fullscreen by remember(video) { mutableStateOf(false) }
    var visible by remember(video) { mutableStateOf(true) }
    var failed by remember(video, attempt) { mutableStateOf(false) }
    var playing by remember(video, attempt) { mutableStateOf(false) }
    var buffering by remember(video, attempt) { mutableStateOf(false) }
    var ratio by remember(video) { mutableStateOf(video.ratio ?: (16f / 9f)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val allowed by rememberUpdatedState(enabled && (visible || fullscreen))
    val player = remember(video, started, attempt) { if (started) playerFactory(context) else null }
    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose { }
        var sourceIndex = 0
        fun source(shouldPlay: Boolean = true) {
            val value = video.sources[sourceIndex]
            player.setMediaItem(MediaItem.Builder().setUri(value.url).setMimeType(value.mimeType).build())
            player.prepare()
            if (shouldPlay && allowed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) player.play() else player.pause()
        }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) { buffering = state == Player.STATE_BUFFERING }
            override fun onVideoSizeChanged(size: VideoSize) {
                val actual = size.width * size.pixelWidthHeightRatio / size.height
                if (actual.isFinite() && actual > 0) ratio = actual
            }
            override fun onPlayerError(error: PlaybackException) {
                if (sourceIndex < video.sources.lastIndex) { sourceIndex++; source(player.playWhenReady) }
                else { failed = true; buffering = false; player.pause() }
            }
        }
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        player.addListener(listener)
        source()
        onDispose { player.removeListener(listener); player.release() }
    }
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) player?.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(player, enabled, visible, fullscreen) {
        if (!enabled || (!visible && !fullscreen) || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) player?.pause()
    }
    val status = when { failed -> "播放失败"; buffering -> "加载中"; playing -> "正在播放"; else -> "已暂停" }
    @Composable fun content(full: Boolean) {
        if (player != null) AndroidView(
            factory = { ctx -> PlayerView(ctx).apply {
                setShowPreviousButton(false); setShowNextButton(false)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setEnableComposeSurfaceSyncWorkaround(true)
                setFullscreenButtonClickListener { fullscreen = it }
                // Advanced settings need the app's material-aware menu before being exposed.
                findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.let { settings ->
                    (settings.parent as? ViewGroup)?.removeView(settings)
                }
            } },
            modifier = Modifier.fillMaxSize().testTag(if (full) "$tag-fullscreen-player" else "$tag-player")
                .semantics { stateDescription = status },
            update = { view ->
                view.player = player
                view.keepScreenOn = playing
                view.setFullscreenButtonState(full)
            }, onRelease = { it.player = null },
        )
        if (failed) Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .8f)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("视频播放失败", color = Color.White, style = MaterialTheme.typography.bodyMedium)
            Row {
                Text("重试", Modifier.clickable(role = Role.Button) { attempt++ }
                    .padding(horizontal = 18.dp, vertical = 14.dp), color = Color.White)
                Text("打开原链接", Modifier.clickable(role = Role.Button) {
                    fullscreen = false; player?.pause(); onLink(video.sources.first().url)
                }.padding(horizontal = 18.dp, vertical = 14.dp), color = Color.White)
            }
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(.5f, 3f)).onGloballyPositioned {
        val bounds = it.boundsInWindow()
        visible = bounds.width > 0 && bounds.height > 0
    }.clip(RoundedCornerShape(11.dp)).background(Color.Black).testTag(tag)) {
        if (!started || fullscreen) {
            video.poster?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        if (!started) Box(Modifier.fillMaxSize().clickable(enabled = enabled, role = Role.Button) { started = true }
            .semantics { contentDescription = "播放视频" }, contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(54.dp).background(Color.Black.copy(alpha = .5f), CircleShape)
                .padding(9.dp), tint = Color.White)
        } else if (!fullscreen) content(false)
        if (hideSpoiler != null) Box(Modifier.align(Alignment.TopStart).padding(4.dp).size(48.dp)
            .clickable(role = Role.Button, onClick = hideSpoiler).semantics { contentDescription = "隐藏剧透" },
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(32.dp).background(Color.Black.copy(alpha = .5f), CircleShape)
                .padding(7.dp), tint = Color.White)
        }
    }
    if (fullscreen && player != null) Dialog(onDismissRequest = { fullscreen = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as DialogWindowProvider).window
        DisposableEffect(window) {
            val controller = WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            val hideBars = Runnable { controller.hide(WindowInsetsCompat.Type.systemBars()) }
            // The dialog may not have a window token yet during the initial composition.
            window.decorView.post(hideBars)
            onDispose { window.decorView.removeCallbacks(hideBars) }
        }
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("$tag-fullscreen")) { content(true) }
    }
}
