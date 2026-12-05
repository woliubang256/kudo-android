package com.kudo.android.media

import com.kudo.android.data.SessionCookieSnapshot
import com.kudo.android.data.SessionCookies
import okhttp3.Call

/** One playback keeps its account boundary across range requests, retries and source fallbacks. */
internal fun articleVideoCalls(http: Call.Factory, cookies: SessionCookies): Call.Factory {
    val boundary = cookies.snapshot("https://linux.do/")
    return Call.Factory { request ->
        http.newCall(request.newBuilder().tag(SessionCookieSnapshot::class.java, boundary).build())
    }
}
