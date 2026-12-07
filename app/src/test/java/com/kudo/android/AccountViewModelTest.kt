package com.kudo.android

import androidx.lifecycle.viewModelScope
import com.kudo.android.data.*
import com.kudo.android.ui.account.AccountViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    @Test fun acceptingAnotherAccountAndLoggingOutInvalidatePendingCookieWrites() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        MockWebServer().use { server ->
            server.start()
            val cookies = SessionCookieStore(object : CookieStorage {
                override fun get(url: String) = "_t=fixture"
                override fun set(url: String, cookie: String) {}
                override fun flush() {}
                override fun clear() {}
            })
            val startup = cookies.snapshot(server.url("/").toString())
            server.enqueue(MockResponse().setBody("""{"current_user":{"id":7,"username":"former"}}"""))
            val vm = AccountViewModel(CommunityRepository(DiscourseClient(cookies, server.url("/"))), {}, {})
            try {
                runCurrent(); vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
                assertTrue("Initial session discovery must keep parallel startup requests valid", cookies.isCurrent(startup))
                val first = cookies.snapshot(server.url("/").toString())
                server.enqueue(MockResponse().setBody("""{"current_user":{"id":8,"username":"current"}}"""))
                assertTrue(vm.checkSession())
                assertFalse("Changing the accepted account must reject earlier native writes", cookies.isCurrent(first))
                val second = cookies.snapshot(server.url("/").toString())
                vm.logout()
                assertFalse("Logout must invalidate responses before remote cleanup begins", cookies.isCurrent(second))
            } finally { vm.viewModelScope.cancel(); Dispatchers.resetMain() }
        }
    }

    @Test fun malformedSessionResponseDoesNotDiscardTheAcceptedAccount() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"current_user":{"id":7,"username":"current"}}"""))
            val vm = AccountViewModel(CommunityRepository(DiscourseClient(NoCookies, server.url("/"))), {}, {})
            try {
                runCurrent(); vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
                server.enqueue(MockResponse().setBody("{}"))
                assertFalse(vm.checkSession())
                assertEquals(7, vm.user?.id)
                assertEquals(FailureKind.SERVER, (vm.sessionError as ApiFailure).kind)
            } finally { vm.viewModelScope.cancel(); Dispatchers.resetMain() }
        }
    }
    @Test fun changingAccountDiscardsOldNotificationResponses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse().setBody("""{"current_user":{"id":7,"username":"former"}}"""))
        val vm = AccountViewModel(CommunityRepository(DiscourseClient(NoCookies, server.url("/"))), {}, {})
        try {
            runCurrent(); vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
            server.takeRequest()
            server.enqueue(MockResponse().setBody("""{"notifications":[{"id":1,"notification_type":2,"data":{"title":"former-account"}}]}""").setBodyDelay(300, TimeUnit.MILLISECONDS))
            vm.loadNotices(); runCurrent()
            withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            server.enqueue(MockResponse().setBody("""{"current_user":{"id":8,"username":"current"}}"""))
            assertTrue(vm.checkSession())
            vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
            assertEquals(8, vm.user?.id)
            assertTrue("切换账号后旧通知响应必须丢弃", vm.notices.isEmpty())
        } finally { vm.viewModelScope.cancel(); server.shutdown(); Dispatchers.resetMain() }
    }
    @Test fun lateSessionResponseCannotRestoreAccountAfterLogout() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse().setBody("""{"current_user":{"id":7,"username":"former-user"}}""").setBodyDelay(300, TimeUnit.MILLISECONDS))
        var cleared = false
        val vm = AccountViewModel(CommunityRepository(DiscourseClient(NoCookies, server.url("/"))), {}, { cleared = true })
        try {
            runCurrent()
            withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(3, TimeUnit.SECONDS)) }
            vm.logout()
            vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
            assertTrue(cleared)
            assertNull("退出登录后，较早的会话检查不得重新写回用户", vm.user)
        } finally { vm.viewModelScope.cancel(); server.shutdown(); Dispatchers.resetMain() }
    }

    @Test fun notificationRetryKeepsTheFailedRequestInsteadOfGuessingFromVisibleRows() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        MockWebServer().use { server ->
            server.start()
            val first = "/notifications?limit=30"
            val next = "/notifications?before_id=7&before_created_at=2026-12-05T00%3A00%3A00Z"
            server.enqueue(MockResponse().setBody("""{"current_user":{"id":7,"username":"fixture"}}"""))
            val vm = AccountViewModel(CommunityRepository(DiscourseClient(NoCookies, server.url("/"))), {}, {})
            suspend fun finishRequest() = vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
            try {
                finishRequest()
                assertEquals("/session/current.json", server.takeRequest().path)
                server.enqueue(MockResponse().setBody("""{"notifications":[],"load_more_notifications":"$next"}"""))
                vm.loadNotices(); finishRequest()
                assertEquals(first, server.takeRequest().path)
                assertTrue(vm.notices.isEmpty())

                server.enqueue(MockResponse().setResponseCode(500))
                vm.loadNotices(more = true); finishRequest()
                assertEquals(next, server.takeRequest().path)
                assertNotNull(vm.noticesError)
                server.enqueue(MockResponse().setBody("""{"notifications":[{"id":6,"data":{}}]}"""))
                vm.retryNotices(); finishRequest()
                assertEquals(next, server.takeRequest().path)
                assertEquals(6, vm.notices.single().id)

                server.enqueue(MockResponse().setResponseCode(500))
                vm.loadNotices(); finishRequest()
                assertEquals(first, server.takeRequest().path)
                assertNotNull(vm.noticesError)
                server.enqueue(MockResponse().setBody("""{"notifications":[{"id":8,"data":{}}]}"""))
                vm.retryNotices(); finishRequest()
                assertEquals(first, server.takeRequest().path)
                assertEquals(8, vm.notices.single().id)
                assertFalse(vm.hasMoreNotices)
            } finally { vm.viewModelScope.cancel(); Dispatchers.resetMain() }
        }
    }
}
