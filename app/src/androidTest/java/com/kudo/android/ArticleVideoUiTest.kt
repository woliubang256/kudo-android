package com.kudo.android

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import com.kudo.android.data.DisplaySettings
import com.kudo.android.ui.theme.KudoTheme
import com.kudo.android.ui.topic.ArticleBlock
import com.kudo.android.ui.topic.ArticleVideo
import com.kudo.android.ui.topic.ArticleVideoSource
import com.kudo.android.ui.topic.LocalArticleVideoEnabled
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ArticleVideoUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val players = mutableListOf<ExoPlayer>()
    private val opens = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var frames = 0
    private var rejectAll = false
    private var badSourceGate: CountDownLatch? = null
    private val video = ArticleBlock.Video(listOf(ArticleVideoSource("https://example.test/good.mp4", "video/mp4")))

    private fun player(context: android.content.Context): ExoPlayer {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("article-video.mp4").use { it.readBytes() }
        val data = DataSource.Factory { object : DataSource {
            val delegate = ByteArrayDataSource(bytes)
            override fun open(spec: DataSpec): Long {
                opens += spec.uri.toString()
                if (spec.uri.path?.contains("bad") == true) badSourceGate?.await(5, TimeUnit.SECONDS)
                if (rejectAll || spec.uri.path?.contains("bad") == true) throw FileNotFoundException("offline fixture")
                return delegate.open(spec)
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = delegate.read(buffer, offset, length)
            override fun getUri() = delegate.uri
            override fun addTransferListener(listener: TransferListener) = delegate.addTransferListener(listener)
            override fun close() = delegate.close()
        } }
        return ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(data)).build().also {
            it.volume = 0f
            it.addListener(object : Player.Listener { override fun onRenderedFirstFrame() { frames++ } })
            players += it
        }
    }

    private fun awaitPlayer(condition: (ExoPlayer) -> Boolean) {
        compose.waitUntil(15000) {
            var ready = false
            compose.runOnIdle { ready = players.lastOrNull()?.let(condition) == true }
            ready
        }
    }

    private fun controls(): PlayerView = findPlayer(compose.activity.window.decorView)!!
    private fun findPlayer(view: View): PlayerView? {
        if (view is PlayerView) return view
        return (view as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { findPlayer(group.getChildAt(it)) }
        }
    }

    @Test fun manualPlaybackDecodesAndFullscreenKeepsTheSamePlayerAndPosition() {
        compose.setContent { KudoTheme(DisplaySettings()) {
            Column(Modifier.fillMaxSize().padding(16.dp)) { ArticleVideo(video, {}, playerFactory = ::player) }
        } }
        compose.onNodeWithContentDescription("播放视频").assertIsDisplayed()
        compose.runOnIdle { assertTrue("封面阶段不能创建播放器或请求视频", players.isEmpty()) }
        compose.onNodeWithContentDescription("播放视频").performClick()
        awaitPlayer { it.isPlaying && it.duration == 8000L && frames > 0 }
        compose.runOnIdle {
            val view = controls()
            assertNull("不能暴露不跟随应用材质的默认设置弹窗", view.findViewById<View>(androidx.media3.ui.R.id.exo_settings))
            view.showController()
            view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause).performClick()
        }
        awaitPlayer { !it.isPlaying }
        compose.runOnIdle {
            val bar = controls().findViewById<View>(androidx.media3.ui.R.id.exo_progress)
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(now, now + action, action, bar.width / 2f, bar.height / 2f, 0)
                try { bar.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        awaitPlayer { it.currentPosition in 3500..4500 }
        var seekPosition = 0L
        compose.runOnIdle { seekPosition = players.single().currentPosition }
        compose.runOnIdle { controls().findViewById<View>(androidx.media3.ui.R.id.exo_fullscreen).performClick() }
        compose.onNodeWithTag("article-video-fullscreen").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, players.size)
            assertEquals(seekPosition, players.single().currentPosition)
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("article-video-fullscreen").assertDoesNotExist()
        compose.onNodeWithTag("article-video-player").assertIsDisplayed()
        compose.runOnIdle { assertEquals(seekPosition, players.single().currentPosition) }
    }

    @Test fun scrollingAwayPausesAndLeavingTheArticleReleasesThePlayer() {
        var show by mutableStateOf(true)
        lateinit var scrollAway: () -> Unit
        compose.setContent { KudoTheme(DisplaySettings()) {
            val scroll = rememberScrollState()
            val scope = rememberCoroutineScope()
            scrollAway = { scope.launch { scroll.scrollTo(scroll.maxValue) } }
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                if (show) ArticleVideo(video, {}, playerFactory = ::player)
                Spacer(Modifier.height(1600.dp))
            }
        } }
        compose.onNodeWithContentDescription("播放视频").performClick()
        awaitPlayer { it.isPlaying && frames > 0 }
        compose.runOnIdle { scrollAway() }
        awaitPlayer { !it.playWhenReady }
        compose.runOnIdle { show = false }
        compose.runOnIdle { assertTrue(players.single().isReleased) }
    }

    @Test fun backgroundAndHidingSpoilersPauseWithoutAutoResuming() {
        var enabled by mutableStateOf(true)
        compose.setContent { KudoTheme(DisplaySettings()) {
            CompositionLocalProvider(LocalArticleVideoEnabled provides enabled) {
                ArticleVideo(video, {}, playerFactory = ::player)
            }
        } }
        compose.onNodeWithContentDescription("播放视频").performClick()
        awaitPlayer { it.isPlaying && frames > 0 }
        compose.runOnIdle { enabled = false }
        awaitPlayer { !it.playWhenReady }
        compose.runOnIdle { enabled = true }
        compose.runOnIdle { assertFalse(players.single().playWhenReady); players.single().play() }
        awaitPlayer { it.isPlaying }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        awaitPlayer { !it.playWhenReady }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle { assertFalse(players.single().playWhenReady) }
    }

    @Test fun aFailedSourceFallsBackToTheNextSource() {
        val fallback = video.copy(sources = listOf(ArticleVideoSource("https://example.test/bad.mp4")) + video.sources)
        compose.setContent { KudoTheme(DisplaySettings()) { ArticleVideo(fallback, {}, playerFactory = ::player) } }
        compose.onNodeWithContentDescription("播放视频").performClick()
        awaitPlayer { it.isPlaying && frames > 0 }
        compose.runOnIdle {
            assertEquals(listOf("https://example.test/bad.mp4", "https://example.test/good.mp4"), opens)
        }
        compose.onNodeWithText("视频播放失败").assertDoesNotExist()
    }

    @Test fun sourceFallbackCannotUndoAnExplicitPause() {
        val gate = CountDownLatch(1)
        badSourceGate = gate
        val fallback = video.copy(sources = listOf(ArticleVideoSource("https://example.test/bad.mp4")) + video.sources)
        compose.setContent { KudoTheme(DisplaySettings()) { ArticleVideo(fallback, {}, playerFactory = ::player) } }
        compose.onNodeWithContentDescription("播放视频").performClick()
        compose.waitUntil(5000) { opens.isNotEmpty() }
        compose.runOnIdle { players.single().pause(); gate.countDown() }
        awaitPlayer { it.playbackState == Player.STATE_READY }
        compose.runOnIdle { assertFalse("切换后备播放源不能撤销用户的暂停", players.single().playWhenReady) }
    }

    @Test fun spoilerRevealsOnlyTheCoverAndCanBeHiddenAgain() {
        compose.setContent { KudoTheme(DisplaySettings()) {
            com.kudo.android.ui.topic.RichContent("""<p><span class="spoiler"><video src="https://example.test/good.mp4"></video></span></p>""", {}, {})
        } }
        compose.onNodeWithTag("article-spoiler-root-0").performClick()
        compose.onNodeWithContentDescription("播放视频").assertIsDisplayed()
        compose.runOnIdle { assertNull("揭开剧透不能自动创建播放器", findPlayer(compose.activity.window.decorView)) }
        compose.onNodeWithContentDescription("隐藏剧透").performClick()
        compose.onNodeWithTag("article-spoiler-root-0").assert(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "剧透已隐藏"))
    }

    @Test fun exhaustedSourcesOfferAnExplicitRetryAndWebFallback() {
        rejectAll = true
        val links = mutableListOf<String>()
        compose.setContent { KudoTheme(DisplaySettings()) { ArticleVideo(video, { links += it }, playerFactory = ::player) } }
        compose.onNodeWithContentDescription("播放视频").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("视频播放失败").fetchSemanticsNodes().isNotEmpty() }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        try { java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "post-video-error.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
        compose.onNodeWithText("打开原链接").performClick()
        compose.runOnIdle { assertEquals(listOf(video.sources.first().url), links); rejectAll = false }
        compose.onNodeWithText("重试").performClick()
        awaitPlayer { it.isPlaying && frames > 0 }
        compose.runOnIdle { assertEquals(2, players.size); assertTrue(players.first().isReleased) }
        compose.onNodeWithText("视频播放失败").assertDoesNotExist()
    }
}
