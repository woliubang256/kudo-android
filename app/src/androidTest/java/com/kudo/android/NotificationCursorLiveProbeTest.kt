package com.kudo.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.kudo.android.data.ApiFailure
import com.kudo.android.data.DisplaySettings
import com.kudo.android.data.DiscourseMessageBus
import com.kudo.android.data.noticePage
import com.kudo.android.ui.account.AccountViewModel
import com.kudo.android.ui.account.NotificationsScreen
import com.kudo.android.ui.theme.KudoTheme
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in check using the installed account. Reports counts only and never marks notices read. */
class NotificationCursorLiveProbeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun signedInNotificationScreenLoadsRefreshesAndFollowsTheServerCursor() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationCursorLive") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = (context.applicationContext as KudoApplication).container
        val vm = compose.runOnUiThread { AccountViewModel(app.repository, app.client::resetSession, {}) }
        try {
            compose.setContent { KudoTheme(DisplaySettings()) { NotificationsScreen(vm, {}, { _, _ -> }) } }
            compose.waitUntil(35_000) { vm.sessionReady }
            assertNotNull("The development app needs a signed-in session", vm.user)
            compose.waitUntil(35_000) { vm.noticesLoaded || vm.noticesError != null }
            assertLoaded(vm)
            compose.onNodeWithTag("notice-group-ALL").assertIsDisplayed()
            val firstIds = vm.notices.map { it.id }.toSet()

            compose.onNodeWithTag("refresh-notices").performClick()
            compose.waitUntil(35_000) { !vm.noticesLoading }
            assertLoaded(vm)
            val refreshedIds = vm.notices.map { it.id }.toSet()
            assertTrue("The first page should contain the account's notifications", refreshedIds.isNotEmpty())

            if (vm.hasMoreNotices) {
                compose.runOnIdle { vm.loadNotices(more = true) }
                compose.waitUntil(35_000) { !vm.noticesLoading }
                assertLoaded(vm)
                assertTrue("The next page should add older notifications", vm.notices.size > refreshedIds.size)
                assertTrue(vm.notices.map { it.id }.containsAll(refreshedIds))
                println("Notification cursor verified: initial=${firstIds.size}, refreshed=${refreshedIds.size}, combined=${vm.notices.size}")
            } else {
                println("Notification first page and refresh verified: initial=${firstIds.size}, refreshed=${refreshedIds.size}; no live continuation returned")
            }
        } finally { compose.runOnUiThread { vm.viewModelScope.cancel() } }
    }

    private fun assertLoaded(vm: AccountViewModel) {
        val error = vm.noticesError
        val failure = (error as? ApiFailure)?.kind ?: error?.javaClass?.simpleName
        assertTrue("Notification load failed: $failure", vm.noticesLoaded && error == null)
    }

    @Test fun signedInMessageBusReceivesTheNewNotificationSummary() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationSummaryLive") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = (context.applicationContext as KudoApplication).container
        withTimeout(40_000) {
            val member = app.repository.currentUser() ?: error("The development app needs a signed-in session")
            val bus = DiscourseMessageBus(app.client, userAgent = app.userAgent, route = app.network::client)
            val summary = async {
                bus.notifications(member).first { batch -> batch.snapshots.any { it.listState != null } }
            }
            // Ordinary list reads publish the current summary without marking any notification read.
            delay(2_000)
            app.repository.noticePage()
            if (!summary.isCompleted) {
                delay(3_000)
                app.repository.noticePage()
            }
            val state = summary.await().snapshots.firstNotNullOf { it.listState }
            assertNotNull(state.unseen)
            println("Notification summary verified: hasSeenId=${state.seenId != null}, hasGroupedUnread=${state.unreadByType != null}")
        }
    }
}
