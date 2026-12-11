package com.kudo.android

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import com.kudo.android.data.Category
import com.kudo.android.data.CommunityDirectory
import com.kudo.android.data.CommunityRepository
import com.kudo.android.data.DiscourseClient
import com.kudo.android.data.DirectoryTag
import com.kudo.android.data.DisplaySettings
import com.kudo.android.data.Member
import com.kudo.android.data.Topic
import com.kudo.android.data.TopicListStyle
import com.kudo.android.data.TopicTag
import com.kudo.android.ui.account.CommunityDirectoryScreen
import com.kudo.android.ui.account.CommunityDirectoryState
import com.kudo.android.ui.account.ProfileScreen
import com.kudo.android.ui.components.LocalTabNavigationStore
import com.kudo.android.ui.components.TabNavigationStore
import com.kudo.android.ui.feed.FeedPage
import com.kudo.android.ui.feed.FeedState
import com.kudo.android.ui.theme.KudoTheme
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** PR #12 review 意见的 UI 回归：位置缓存范围/回顶保存、统计缓存、内嵌目录回顶、独立目录状态栏避让。 */
class PrReviewNavRegressionUiTest {
    @get:Rule val compose = createComposeRule()

    private fun page(): FeedState = FeedState(filter = "latest", loading = false, accountId = 7,
        topics = (1..30).map {
            Topic(it, "latest 话题 $it", "位置缓存回归内容", null, 1, emptyList(), 0, 0, 0, "", "")
        })

    private fun directoryState() = CommunityDirectoryState(accountId = 7,
        directory = CommunityDirectory(7, "fixture",
            (0 until 40).map { Category(100 + it, "类别$it", "category-$it", "32c3c3", "", 1, "code") }.take(2),
            (0 until 40).map { Category(100 + it, "类别$it", "category-$it", "32c3c3", "", 1, "code") },
            listOf("公告", "原创").map { DirectoryTag(TopicTag(it)) }, true))

    // 12-1: 首页 / 分类 / 标签的「最新」共用 FeedPage，缓存键必须带页面范围，互不串位。
    @Test fun feedPositionCacheIsScopedPerPage() {
        val store = TabNavigationStore()
        var scope by mutableStateOf("home")
        compose.setContent { KudoTheme(DisplaySettings()) {
            CompositionLocalProvider(LocalTabNavigationStore provides store) {
                key(scope) {
                    FeedPage(page(), true, {}, {}, {}, {}, {}, {}, TopicListStyle.FEED, scrollScope = scope)
                }
            }
        } }
        compose.onNodeWithTag("feed-list-latest").performScrollToIndex(10)
        compose.waitForIdle()
        compose.runOnIdle { scope = "category:4" }
        compose.waitUntil(5000) { store.position("home:7:latest").first > 0 }
        compose.onNodeWithText("latest 话题 1").assertIsDisplayed()
        compose.onNodeWithTag("feed-list-latest").performScrollToIndex(4)
        compose.waitForIdle()
        compose.runOnIdle { scope = "home" }
        compose.waitUntil(5000) { store.position("category:4:7:latest").first > 0 }
        assertEquals(10, store.position("home:7:latest").first)
        assertEquals(4, store.position("category:4:7:latest").first)
        compose.onNodeWithText("latest 话题 11").assertIsDisplayed()
    }

    // 12-2: 回顶后离开必须写入 (0,0)，不能留下旧位置。
    @Test fun feedSavesTopPositionWhenLeavingAfterScrollingBack() {
        val store = TabNavigationStore()
        store.savePosition("home:7:latest", 10, 0)
        var scope by mutableStateOf("home")
        compose.setContent { KudoTheme(DisplaySettings()) {
            CompositionLocalProvider(LocalTabNavigationStore provides store) {
                key(scope) {
                    FeedPage(page(), true, {}, {}, {}, {}, {}, {}, TopicListStyle.FEED, scrollScope = scope)
                }
            }
        } }
        compose.onNodeWithText("latest 话题 11").assertIsDisplayed()
        compose.onNodeWithTag("feed-list-latest").performScrollToIndex(0)
        compose.waitForIdle()
        compose.runOnIdle { scope = "away" }
        compose.waitUntil(5000) { store.position("home:7:latest") == (0 to 0) }
        assertEquals(0 to 0, store.position("home:7:latest"))
    }

    // 12-3: 统计只在两项请求都成功时写缓存；失败下次进入仍会重试。
    @Test fun profileStatsAreCachedOnlyWhenBothRequestsSucceed() {
        val store = TabNavigationStore()
        val summaryOk = java.util.concurrent.atomic.AtomicBoolean(false)
        val summaryHits = AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/u/fixture.json" -> """{"user":{"id":42,"username":"fixture","name":"夹具","avatar_template":"","trust_level":1}}"""
                "/u/fixture/summary.json" -> {
                    summaryHits.incrementAndGet()
                    if (summaryOk.get()) """{"user_summary":{"days_visited":1,"posts_read_count":2,"likes_received":3,"post_count":4}}""" else ""
                }
                else -> error("Unexpected fixture request: ${request.url.encodedPath}")
            }
            val code = if (request.url.encodedPath.endsWith("summary.json") && !summaryOk.get()) 500 else 200
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message(if (code == 200) "OK" else "failure")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = CommunityRepository(DiscourseClient(object : com.kudo.android.data.SessionCookies {
            override fun get(url: String) = ""
            override fun set(url: String, cookie: String) = Unit
        }, baseUrl = "https://profile-review.test/".toHttpUrl(), http = http))
        var visible by mutableStateOf(true)
        compose.setContent { KudoTheme(DisplaySettings()) {
            CompositionLocalProvider(LocalTabNavigationStore provides store) {
                if (visible) ProfileScreen(Member(42, "fixture", "夹具", ""), {}, {}, {}, {}, repository = repository)
            }
        } }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("统计暂不可用 · 点击重试").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("统计暂不可用 · 点击重试").assertIsDisplayed()
        compose.runOnIdle { assertEquals(null, store.stats("profile:42:fixture:stats")) }
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        summaryOk.set(true)
        compose.runOnIdle { visible = true }
        compose.waitUntil(5000) { store.stats("profile:42:fixture:stats") != null }
        assertEquals(42, store.stats("profile:42:fixture:stats")!!.member.id)
        assertEquals(2, summaryHits.get())
        http.dispatcher.executorService.shutdown()
    }

    // 12-4a: 停在首页内嵌目录时再次点击底栏「首页」，目录应回顶并刷新。
    @Test fun embeddedDirectoryReturnsToTopOnHomeTabReselect() {
        val store = TabNavigationStore()
        var active by mutableStateOf(false)
        var refreshes = 0
        compose.setContent { KudoTheme(DisplaySettings()) {
            CompositionLocalProvider(LocalTabNavigationStore provides store) {
                CommunityDirectoryScreen(directoryState(), { refreshes++ }, {}, {}, {}, {}, {},
                    inHome = true, parentActive = active, initialExpanded = "categories")
            }
        } }
        compose.onNodeWithTag("category-directory-list").performScrollToIndex(18)
        compose.waitForIdle()
        compose.runOnIdle { store.reselect(0) }
        compose.onNodeWithText("类别18").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, refreshes)
            active = true
        }
        compose.waitForIdle()
        compose.onNodeWithText("类别18").assertIsDisplayed()
        compose.runOnIdle { store.reselect(0) }
        compose.waitUntil(5000) { refreshes > 0 && store.revision(0) > 0 }
        compose.onNodeWithText("类别0").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, refreshes) }
    }
}

/** 12-4b: 独立目录页工具栏需要状态栏避让，首页内嵌目录不需要。 */
class PrReviewNavDirectoryInsetUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun standaloneDirectoryToolbarRespectsStatusBarInset() {
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
        var routeMode by mutableStateOf(true)
        var statusInset = 0
        compose.setContent { KudoTheme(DisplaySettings()) {
            statusInset = WindowInsets.statusBars.getTop(LocalDensity.current)
            Box(Modifier.fillMaxSize()) {
                CommunityDirectoryScreen(
                    CommunityDirectoryState(accountId = 7, directory = CommunityDirectory(7, "fixture",
                        emptyList(), emptyList(), emptyList(), true)),
                    {}, {}, {}, {}, {}, {}, inHome = true, routeMode = routeMode)
            }
        } }
        compose.waitUntil(5000) { statusInset > 0 }
        val toolbar = compose.onNodeWithTag("directory-toolbar-material")
        val standaloneTop = toolbar.fetchSemanticsNode().boundsInRoot.top
        assertTrue("独立页工具栏应避开状态栏 inset=$statusInset，实际 top=$standaloneTop", standaloneTop >= statusInset - 1f)
        compose.runOnIdle { routeMode = false }
        compose.waitForIdle()
        val embeddedTop = toolbar.fetchSemanticsNode().boundsInRoot.top
        assertTrue("首页内嵌目录不应重复避让状态栏，实际 top=$embeddedTop", embeddedTop < statusInset - 1f)
    }
}
