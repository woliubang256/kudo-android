package com.kudo.android

import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in read-only media contract check; no post visits, timing writes or playback. */
class ArticleVideoLiveProbeTest {
    @Test fun inspectReportedTopicMedia() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("articleVideoLive") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = (context.applicationContext as KudoApplication).container
        val topic = withTimeout(45000) { app.client.get("/t/3308524.json") }
        val media = JSONArray()
        val posts = topic.getJSONObject("post_stream").getJSONArray("posts")
        for (index in 0 until posts.length()) {
            val post = posts.getJSONObject(index)
            val document = Jsoup.parseBodyFragment(post.getString("cooked"))
            document.select("video, audio, iframe").forEach { element ->
                media.put(JSONObject().put("postNumber", post.getInt("post_number"))
                    .put("html", element.outerHtml()).put("wrapper", element.parent()?.outerHtml()))
            }
        }
        val report = JSONObject().put("topicId", 3308524).put("title", topic.getString("title"))
            .put("media", media)
        File(context.getExternalFilesDir(null), "post-video-3308524.json").writeText(report.toString(2), Charsets.UTF_8)
        assertTrue("用户话题应包含媒体元素", media.length() > 0)
    }
}

/** Real network and native decoder; muted, no post visits or timing writes. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ArticleVideoLivePlaybackTest {
    @get:org.junit.Rule val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun reportedVideoPlaysSeeksAndReturnsFromFullscreen() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("articleVideoLive") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = (context.applicationContext as KudoApplication).container
        val raw = runBlocking { withTimeout(45000) { app.client.get("/t/3308524.json") } }
        val html = raw.getJSONObject("post_stream").getJSONArray("posts").getJSONObject(0).getString("cooked")
        val video = com.kudo.android.ui.topic.parseArticle(html).filterIsInstance<com.kudo.android.ui.topic.ArticleBlock.Video>().single()
        var player: androidx.media3.exoplayer.ExoPlayer? = null
        var frames = 0
        val report = JSONObject()
        compose.setContent { com.kudo.android.ui.theme.KudoTheme(com.kudo.android.data.DisplaySettings()) {
            com.kudo.android.ui.topic.ArticleVideo(video, {}, playerFactory = { ctx ->
                com.kudo.android.ui.topic.createArticlePlayer(ctx).also {
                    it.volume = 0f
                    it.addListener(object : androidx.media3.common.Player.Listener {
                        override fun onRenderedFirstFrame() { frames++ }
                    })
                    player = it
                }
            })
        } }
        compose.onNodeWithContentDescription("播放视频").assertIsDisplayed().performClick()
        fun awaitPlayer(condition: (androidx.media3.exoplayer.ExoPlayer) -> Boolean) {
            try { compose.waitUntil(45000) {
                var ready = false
                compose.runOnIdle {
                    player?.playerError?.let { throw AssertionError("真实视频播放失败", it) }
                    player?.let { report.put("state", it.playbackState).put("positionMs", it.currentPosition)
                        .put("bufferedMs", it.bufferedPosition).put("isLoading", it.isLoading)
                        .put("playWhenReady", it.playWhenReady) }
                    ready = player?.let(condition) == true
                }
                ready
            } } catch (failure: Throwable) {
                File(context.getExternalFilesDir(null), "post-video-playback.json").writeText(report.toString(2), Charsets.UTF_8)
                throw failure
            }
        }
        awaitPlayer { it.isPlaying && it.duration > 0 && it.videoSize.width > 0 && frames > 0 }
        fun capture(name: String) {
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            try { File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            } } finally { bitmap.recycle() }
        }
        capture("post-video-live-inline.png")
        compose.runOnIdle {
            val current = player!!
            report.put("durationMs", current.duration).put("width", current.videoSize.width)
                .put("height", current.videoSize.height).put("renderedFirstFrames", frames)
            current.pause()
            current.seekTo(minOf(5000, current.duration / 2))
        }
        awaitPlayer { it.playbackState == androidx.media3.common.Player.STATE_READY && it.currentPosition >= minOf(5000, it.duration / 2) }
        fun findPlayer(view: android.view.View): androidx.media3.ui.PlayerView? {
            if (view is androidx.media3.ui.PlayerView) return view
            return (view as? android.view.ViewGroup)?.let { group ->
                (0 until group.childCount).firstNotNullOfOrNull { findPlayer(group.getChildAt(it)) }
            }
        }
        compose.runOnIdle {
            findPlayer(compose.activity.window.decorView)!!.findViewById<android.view.View>(androidx.media3.ui.R.id.exo_fullscreen).performClick()
        }
        compose.onNodeWithTag("article-video-fullscreen").assertIsDisplayed()
        capture("post-video-live-fullscreen.png")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("article-video-fullscreen").assertDoesNotExist()
        compose.onNodeWithTag("article-video-player").assertIsDisplayed()
        compose.runOnIdle { report.put("positionAfterFullscreenMs", player!!.currentPosition) }
        File(context.getExternalFilesDir(null), "post-video-playback.json").writeText(report.toString(2), Charsets.UTF_8)
    }
}
