package com.kudo.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import com.kudo.android.data.DisplaySettings
import com.kudo.android.data.GlassMode
import com.kudo.android.data.Member
import com.kudo.android.data.Post
import com.kudo.android.data.TopicDetail
import com.kudo.android.ui.theme.KudoTheme
import com.kudo.android.ui.topic.ThreadPreviewPost
import com.kudo.android.ui.topic.TopicBottomBar
import com.kudo.android.ui.topic.TopicPost
import com.kudo.android.ui.topic.TopicState
import com.kudo.android.ui.topic.TopicTopBar
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

/** PR #13 review 意见的 UI 回归：操作图标按自身业务态显示，弹窗冻结只拦交互不改亮度。 */
class PrReviewTopicIconsRegressionUiTest {
    @get:Rule val compose = createComposeRule()

    // 13-1: Boost 图标按自身权限变淡，不被弹窗冻结态叠加压暗。
    @Test fun boostIconFollowsItsOwnBusinessState() {
        val author = Member(8, "author", "作者", "", avatarDetailsLoaded = true)
        val post = Post(42, 2, author, "<p>楼层内容</p>", "2026-10-18T01:00:00Z", 0, false, null, null, true)
        val detail = TopicDetail(1, "测试话题", 1, listOf(post), listOf(post.id), false)
        var canBoost by mutableStateOf(false)
        compose.setContent { KudoTheme(DisplaySettings()) {
            TopicPost(post.copy(canBoost = canBoost), detail, TopicState(detail, false, viewerId = 99), true,
                {}, {}, {}, {}, {}, {}, {}, visuallyEnabled = true)
        } }
        val icon = compose.onNodeWithContentDescription("Boost 此帖子", useUnmergedTree = true)
        val withoutPermission = icon.inkScore()
        compose.runOnIdle { canBoost = true }
        val withPermission = icon.inkScore()
        assertTrue("无权 Boost 应更淡：$withoutPermission < $withPermission", withoutPermission < withPermission)
    }

    @Test fun bottomBoostIconDimsWhileOriginalPostRequestIsRunning() {
        val author = Member(8, "author", "作者", "", avatarDetailsLoaded = true)
        val post = Post(42, 1, author, "<p>主帖</p>", "2026-10-18T01:00:00Z", 0, false, null, null, true,
            canBoost = true)
        val detail = TopicDetail(1, "测试话题", 1, listOf(post), listOf(post.id), false)
        var busy by mutableStateOf(false)
        compose.setContent { KudoTheme(DisplaySettings()) {
            val state = TopicState(detail, false, viewerId = 99, busy = if (busy) setOf(post.id) else emptySet())
            TopicBottomBar(state, rememberLayerBackdrop(), GlassMode.TRANSLUCENT, true, {}, {}, {}, {}, {},
                visuallyEnabled = true)
        } }
        val icon = compose.onNodeWithContentDescription("Boost 主帖", useUnmergedTree = true)
        val whenIdle = icon.inkScore()
        compose.runOnIdle { busy = true }
        val whileBusy = icon.inkScore()
        assertTrue("主帖请求进行中应变淡：$whileBusy < $whenIdle", whileBusy < whenIdle)
    }

    // 13-2: 加载中返回键仍能点，亮度不应随全页 loading 调暗。
    @Test fun backIconKeepsBrightnessWhileLoading() {
        val detail = TopicDetail(1, "测试话题", 1, emptyList(), emptyList(), false)
        var loading by mutableStateOf(true)
        compose.setContent { KudoTheme(DisplaySettings()) {
            TopicTopBar(TopicState(detail, loading), true, {}, {}, {}, {})
        } }
        val icon = compose.onNodeWithContentDescription("返回", useUnmergedTree = true)
        val whileLoading = icon.inkScore()
        compose.runOnIdle { loading = false }
        val whenIdle = icon.inkScore()
        assertTrue("加载中返回键亮度应一致：$whileLoading vs $whenIdle", abs(whileLoading - whenIdle) < maxOf(1.0, whenIdle * 0.05))
    }

    // 13-3: 楼中楼点赞 / 回复图标只随业务态变淡，弹窗冻结只拦交互。
    @Test fun threadIconsFollowBusinessStateNotOverlayFreeze() {
        val author = Member(2, "root", "原评论作者", "", avatarDetailsLoaded = true)
        val root = Post(20, 2, author, "<p>原评论</p>", "2026-10-04T00:00:00Z", 2, false, null, 1, true)
        val nested = root.copy(id = 40, number = 4, replyTo = 3)
        val detail = TopicDetail(5, "楼中楼操作", 1, listOf(nested), listOf(nested.id), false)
        val state = TopicState(detail, false, viewerId = null)
        var frozen by mutableStateOf(true)
        compose.setContent { KudoTheme(DisplaySettings()) {
            ThreadPreviewPost(nested, !frozen, {}, {}, {}, "丙 回复 乙", state, {}, {}, {},
                visuallyEnabled = true)
        } }
        val like = compose.onNodeWithTag("thread-like-4")
        val reply = compose.onNodeWithTag("thread-reply-4")
        val frozenLike = like.inkScore()
        val frozenReply = reply.inkScore()
        compose.runOnIdle { frozen = false }
        assertTrue("冻结时点赞亮度应一致：$frozenLike vs ${like.inkScore()}",
            abs(frozenLike - like.inkScore()) < maxOf(1.0, frozenLike * 0.05))
        assertTrue("冻结时回复亮度应一致：$frozenReply vs ${reply.inkScore()}",
            abs(frozenReply - reply.inkScore()) < maxOf(1.0, frozenReply * 0.05))
    }

    /** 统计图标 ink 得分：把 alpha 计入，避免透明背景与浅色主题下的误判。 */
    private fun SemanticsNodeInteraction.inkScore(): Double {
        val bitmap = captureToImage().asAndroidBitmap()
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        var score = 0.0
        for (color in pixels) {
            val alpha = android.graphics.Color.alpha(color) / 255.0
            score += (255 - android.graphics.Color.red(color)) * alpha
        }
        return score
    }
}
