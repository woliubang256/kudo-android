package com.kudo.android.ui.account

import android.os.SystemClock
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.kudo.android.data.SavedLoginCredential
import org.json.JSONObject

/** Exact-origin, main-frame only; credentials never pass through a generic JavaScript interface. */
internal class LoginCredentialBridge(private val view: WebView) {
    val supported = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    private var document: String? = null
    private var documentUrl: String? = null
    private class Recent(val doc: String, val url: String, val sequence: Int, val until: Long)
    private var recent: Recent? = null
    private var reply: JavaScriptReplyProxy? = null
    private var sequence = 0
    private var enabled = false
    private var credential: SavedLoginCredential? = null
    private var overwrite = false
    private var candidate: AuthenticatedLogin? = null
    private var capturedAt = 0L
    private var closed = false
    private var script: ScriptHandler? = null
    private val code by lazy { view.context.assets.open("login-credentials.js").bufferedReader(Charsets.UTF_8).use { it.readText() } }

    init {
        if (supported) {
            WebViewCompat.addWebMessageListener(view, "KudoSavedLogin", setOf("https://linux.do")) { _, message, origin, main, proxy ->
                if (closed || !main || origin.toString() != "https://linux.do" || !loginCredentialOrigin(view.url.orEmpty())) return@addWebMessageListener
                val data = message.data?.takeIf { it.length <= 32768 }?.let { runCatching { JSONObject(it) }.getOrNull() }
                    ?: return@addWebMessageListener
                val doc = data.opt("doc") as? String ?: return@addWebMessageListener
                if (doc.length !in 1..80) return@addWebMessageListener
                if (data.optString("type") == "ready") {
                    if (data.optString("url") != view.url) return@addWebMessageListener
                    if (doc != document) { sequence = 0; candidate = null; recent = null }
                    document = doc; documentUrl = view.url; reply = proxy
                    sendConfig(); return@addWebMessageListener
                }
                if (!enabled) return@addWebMessageListener
                val attempt = data.opt("attempt") as? Number ?: return@addWebMessageListener
                val number = attempt.toInt()
                if (number <= 0 || attempt.toDouble() != number.toDouble()) return@addWebMessageListener
                val current = doc == document && data.optString("url") == view.url
                when (data.optString("type")) {
                    "attempt" -> if (current && number > sequence) { sequence = number; candidate = null }
                    "authenticated" -> if ((current && number == sequence) || recent?.let {
                        it.doc == doc && it.url == data.optString("url") && it.sequence == number && SystemClock.elapsedRealtime() <= it.until
                    } == true) {
                        candidate = AuthenticatedLogin.parse(data)
                        capturedAt = SystemClock.elapsedRealtime()
                        recent = null
                    }
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                script = WebViewCompat.addDocumentStartJavaScript(view, code, setOf("https://linux.do"))
        }
    }

    fun navigating(url: String) {
        if (document != null && documentUrl != null) recent = Recent(document!!, documentUrl!!, sequence, SystemClock.elapsedRealtime() + 2000)
        document = null; documentUrl = null; reply = null; sequence = 0
        if (!loginCredentialOrigin(url)) { candidate = null; recent = null }
    }

    fun install() {
        if (supported && !closed && loginCredentialOrigin(view.url.orEmpty()))
            view.evaluateJavascript(code + ";window.__kudoLoginMemory?.refresh()", null)
    }

    fun configure(remember: Boolean, selected: SavedLoginCredential?) {
        enabled = remember && supported
        if (!enabled) candidate = null
        if (credential !== selected) { credential = selected; overwrite = false }
        sendConfig()
    }

    fun fill(selected: SavedLoginCredential) {
        enabled = true; credential = selected; overwrite = true; candidate = null; sendConfig()
    }

    fun forget() {
        candidate = null; credential = null; enabled = false
        send(JSONObject().put("type", "forget"))
    }

    fun approved(accountId: Int, username: String): SavedLoginCredential? {
        if (closed || !enabled || !loginCredentialOrigin(view.url.orEmpty()) || SystemClock.elapsedRealtime() - capturedAt > 600_000) return null
        return candidate?.forAccount(accountId, username)
    }

    private fun sendConfig() {
        val data = JSONObject().put("type", "config").put("enabled", enabled).put("overwrite", overwrite)
        if (enabled) credential?.let { data.put("login", it.login).put("password", it.password) }
        if (send(data)) overwrite = false
    }

    private fun send(data: JSONObject): Boolean {
        val doc = document ?: return false
        if (closed || !loginCredentialOrigin(view.url.orEmpty())) return false
        return runCatching { reply?.postMessage(data.put("doc", doc).toString()) ?: return false; true }.getOrDefault(false)
    }

    fun close() {
        if (closed) return
        closed = true; candidate = null; credential = null; reply = null; document = null; documentUrl = null; recent = null
        runCatching { view.evaluateJavascript("window.__kudoLoginMemory?.close()", null) }
        runCatching { script?.remove() }
        if (supported) runCatching { WebViewCompat.removeWebMessageListener(view, "KudoSavedLogin") }
    }
}
