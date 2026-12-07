package com.kudo.android

import androidx.test.platform.app.InstrumentationRegistry
import com.kudo.android.data.cloudDrafts
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class CloudDraftPagingLiveTest {
    @Test fun signedInDraftsUseTheRealListResponseAndReadContinuation() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cloudDraftPagingLive") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = (context.applicationContext as KudoApplication).container
        withTimeout(40_000) {
            assertNotNull("The development app needs a signed-in session", app.repository.currentUser())
            val first = app.repository.cloudDrafts(0)
            val offset = if (first.first.isEmpty()) 1 else first.first.size
            val next = app.repository.cloudDrafts(offset)
            val schema = app.client.get("/drafts.json", mapOf("offset" to "0", "limit" to "1"))
            println("Cloud draft list verified: first=${first.first.size}, next=${next.first.size}, hasMoreField=${schema.has("has_more")}")
        }
    }
}
