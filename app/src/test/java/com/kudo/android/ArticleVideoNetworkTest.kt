package com.kudo.android

import com.kudo.android.data.CookieStorage
import com.kudo.android.data.SessionCookieStore
import com.kudo.android.media.articleVideoCalls
import com.kudo.android.media.createDownloadHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ArticleVideoNetworkTest {
    private class Storage : CookieStorage {
        var header = "_t=first"
        override fun get(url: String) = header
        override fun set(url: String, cookie: String) { header = cookie.substringBefore(';') }
        override fun flush() = Unit
        override fun clear() { header = "" }
    }

    @Test fun rangeRequestsKeepHeadersAndAcceptRenewalWithinTheSameAccount() {
        MockWebServer().use { server ->
            val storage = Storage()
            val cookies = SessionCookieStore(storage)
            val calls = articleVideoCalls(createDownloadHttpClient(cookies, "VideoFixture", server.url("/")), cookies)
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 3-5/6")
                .addHeader("Set-Cookie", "_t=renewed; Path=/; HttpOnly").setBody("def"))
            server.enqueue(MockResponse().setBody("abcdef"))
            val request = Request.Builder().url(server.url("/v.mp4")).header("Range", "bytes=3-5").build()
            calls.newCall(request).execute().use { assertEquals("def", it.body!!.string()) }
            calls.newCall(request).execute().use { assertEquals("abcdef", it.body!!.string()) }
            val first = server.takeRequest()
            assertEquals("bytes=3-5", first.getHeader("Range"))
            assertEquals("_t=first", first.getHeader("Cookie"))
            assertEquals("VideoFixture", first.getHeader("User-Agent"))
            assertEquals("_t=renewed", server.takeRequest().getHeader("Cookie"))
        }
    }

    @Test fun accountSwitchRejectsTheOldPlayersNextRangeBeforeSendingNewCredentials() {
        MockWebServer().use { server ->
            val storage = Storage()
            val cookies = SessionCookieStore(storage)
            val calls = articleVideoCalls(createDownloadHttpClient(cookies, "fixture", server.url("/")), cookies)
            server.enqueue(MockResponse().setBody("start"))
            val request = Request.Builder().url(server.url("/v.mp4")).build()
            calls.newCall(request).execute().close()
            cookies.invalidate()
            storage.header = "_t=new-account"
            assertThrows(IOException::class.java) { calls.newCall(request).execute().close() }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun mediaRedirectsStripCookiesAndIgnoreForeignRenewals() {
        MockWebServer().use { server -> MockWebServer().use { cdn ->
            val storage = Storage()
            val cookies = SessionCookieStore(storage)
            val calls = articleVideoCalls(createDownloadHttpClient(cookies, "fixture", server.url("/")), cookies)
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.url("/v.mp4")))
            cdn.enqueue(MockResponse().addHeader("Set-Cookie", "_t=foreign").setBody("video"))
            calls.newCall(Request.Builder().url(server.url("/v.mp4")).header("Cookie", "untrusted").build())
                .execute().use { assertEquals("video", it.body!!.string()) }
            assertEquals("_t=first", server.takeRequest().getHeader("Cookie"))
            assertNull(cdn.takeRequest().getHeader("Cookie"))
            assertEquals("_t=first", storage.header)
        } }
    }
}
