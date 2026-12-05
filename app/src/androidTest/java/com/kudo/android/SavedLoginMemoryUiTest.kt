package com.kudo.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.kudo.android.data.*
import com.kudo.android.ui.account.AccountViewModel
import com.kudo.android.ui.account.LoginScreen
import com.kudo.android.ui.theme.KudoTheme
import kotlinx.coroutines.cancel
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Isolated fake credentials and intercepted web traffic; never logs out the real account. */
class SavedLoginMemoryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test_saved_login_${UUID.randomUUID()}"
    private val alias = "test.saved-login.${UUID.randomUUID()}"
    private lateinit var store: SavedLoginStore
    private lateinit var vm: AccountViewModel
    private lateinit var web: FixtureWebView
    private val response = AtomicReference("""{"user":{"id":7,"username":"fixture"}}""")
    private val nativeUser = AtomicReference(7 to "fixture")
    private var completed = 0
    private var display by mutableStateOf(DisplaySettings())
    private var loginVisible by mutableStateOf(true)

    @Before fun setup() {
        store = SavedLoginStore(target, name, alias)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val user = nativeUser.get()
            val body = JSONObject().put("current_user", JSONObject().put("id", user.first).put("username", user.second))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toString().toResponseBody("application/json".toMediaType())).build()
        }.build()
        vm = AccountViewModel(CommunityRepository(DiscourseClient(object : SessionCookies {
            override fun get(url: String) = ""
            override fun set(url: String, cookie: String) = Unit
        }, http = http)), {}, {})
    }

    @After fun cleanup() {
        // Dispose the tested page before the test Activity tears down its window.
        compose.runOnIdle { loginVisible = false }
        compose.waitForIdle()
        vm.viewModelScope.cancel()
        target.deleteSharedPreferences(name)
        check(alias.startsWith("test.saved-login."))
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    private fun screen(settings: DisplaySettings = DisplaySettings()) {
        display = settings
        compose.setContent { KudoTheme(display) {
            if (loginVisible) LoginScreen(vm, {}, { completed++ }, { FixtureWebView(it).also { created -> web = created } }, { store })
        } }
        compose.waitUntil(10000) { js("document.getElementById('login-account-name') !== null") == "true" }
        try { compose.waitUntil(10000) {
            js("window.__kudoLoginMemory?.isEnabled() === ${settings.rememberLoginCredentials}") == "true" &&
                !compose.onNodeWithText("完成登录").fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
        } }
        catch (failure: Throwable) {
            val data = JSONObject().put("script", js("JSON.stringify({href:location.href,origin:location.origin,bridge:typeof KudoSavedLogin,installed:!!window.__kudoLoginMemory,random:typeof crypto.randomUUID})"))
            compose.runOnIdle { data.put("nativeUrl", web.url).put("console", JSONArray(web.errors)) }
            File(target.getExternalFilesDir(null), "login-memory-handshake-diagnostic.json").writeText(data.toString(2), Charsets.UTF_8)
            throw failure
        }
        compose.waitForIdle()
    }

    private fun js(code: String): String {
        val latch = CountDownLatch(1)
        var result = ""
        compose.runOnUiThread { web.evaluateJavascript(code) { result = it; latch.countDown() } }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return result
    }

    private fun type(login: String = "fixture", password: String = "fake-fixture-password") {
        js("document.getElementById('login-account-name').value=${JSONObject.quote(login)}; document.getElementById('login-account-password').value=${JSONObject.quote(password)}")
    }

    private fun authenticate(method: String = "fetch") {
        js("window.fixtureLogin(${JSONObject.quote(method)}); 'started'")
        compose.waitUntil(10000) { web.finishedLogin }
        compose.waitForIdle()
    }

    private fun complete() {
        compose.onNodeWithText("完成登录").performClick()
        try { compose.waitUntil(10000) { completed == 1 } }
        catch (failure: Throwable) {
            val report = JSONObject()
            compose.runOnIdle { report.put("nativeUserId", vm.user?.id).put("checking", vm.checkingSession)
                .put("sessionError", vm.sessionError?.message) }
            val text = compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().flatMap {
                it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            }.map { it.text }
            report.put("nativeText", JSONArray(text))
            File(target.getExternalFilesDir(null), "login-memory-completion-diagnostic.json").writeText(report.toString(2), Charsets.UTF_8)
            throw failure
        }
    }

    @Test fun loginPageHasNoMemoryToggle() {
        screen()
        compose.onNodeWithTag("remember-login").assertDoesNotExist()
        compose.onNodeWithText("记住账号密码").assertDoesNotExist()
    }

    @Test fun removingLoginScreenDetachesWebViewBeforeDestroyingItExactlyOnce() {
        screen()
        compose.runOnIdle { loginVisible = false }
        compose.waitUntil(5000) { web.destructions == 1 }
        assertFalse("销毁 WebView 前必须先从窗口移除", web.destroyedWhileAttached)
    }

    @Test fun anExistingSessionCannotSaveTypedPasswordsEvenWhenMemoryIsOn() {
        screen()
        compose.runOnIdle {
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, web.importantForAutofill)
            assertFalse(web.isSaveEnabled)
        }
        type(password = "not-authenticated")
        complete()
        assertTrue(store.accounts().isEmpty())
    }

    @Test fun successfulFetchAndNativeSessionSaveByDefaultAfterCompletion() {
        screen()
        type("fixture@example.test", "fake-fixture-password")
        authenticate()
        assertTrue("尚未点击完成登录不能持久化", store.accounts().isEmpty())
        complete()
        assertEquals("fake-fixture-password", store.read(7)!!.password)
        assertEquals("fixture@example.test", store.read(7)!!.login)
        val raw = target.getSharedPreferences(name, Context.MODE_PRIVATE).getString("vault", "")!!
        assertFalse(raw.contains("fake-fixture-password"))
        assertFalse(raw.contains("fixture@example.test"))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null)
        assertNull("Keystore 密钥不能导出", key.encoded)
    }

    @Test fun successfulLoginWithMemoryDisabledDoesNotStoreAnyPassword() {
        screen(DisplaySettings(rememberLoginCredentials = false)); type(); authenticate(); complete()
        assertTrue(store.accounts().isEmpty())
    }

    @Test fun successfulXhrUsesTheOriginalFormSubmissionOnce() {
        screen()
        type()
        authenticate("xhr")
        complete()
        assertEquals("fake-fixture-password", store.read(7)!!.password)
        assertEquals(1, web.sessionPosts)
        assertEquals(1, web.loginPosts)
    }

    @Test fun failedPasswordAndUnfinishedTwoFactorCannotOverwriteSavedPassword() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "old-fixture-password"))
        screen()
        compose.waitUntil(10000) { js("document.getElementById('login-account-password').value === 'old-fixture-password'") == "true" }
        type(password = "wrong-fixture-password")
        response.set("""{"error":"fixture invalid password"}""")
        js("window.fixtureLogin('fetch')")
        compose.waitUntil(10000) { js("window.fixtureResult === 'failed'") == "true" }
        response.set("""{"error":"fixture second factor required","reason":"invalid_second_factor"}""")
        js("window.fixtureLogin('xhr')")
        compose.waitUntil(10000) { web.sessionPosts == 2 }
        complete()
        assertEquals("old-fixture-password", store.read(7)!!.password)
    }

    @Test fun authenticatedWebsiteIdentityMustMatchTheNativeSession() {
        screen()
        type()
        authenticate()
        nativeUser.set(8 to "another")
        complete()
        assertTrue(store.accounts().isEmpty())
    }

    @Test fun repeatingTheSameDocumentHandshakeDoesNotLoseAnInFlightLogin() {
        screen(); type()
        js("window.fixtureLogin('fetch'); window.__kudoLoginMemory.refresh(); 'started'")
        compose.waitUntil(10000) { web.finishedLogin }
        complete()
        assertNotNull(store.read(7))
    }

    @Test fun savedAccountFillsOriginalInputsAndDispatchesInputEventsWithoutSubmitting() {
        store.save(SavedLoginCredential(7, "fixture", "fixture@example.test", "a'\"\\fixture-password"))
        screen()
        compose.waitUntil(10000) { js("document.getElementById('login-account-name').value === 'fixture@example.test'") == "true" }
        assertEquals("a'\"\\fixture-password", JSONArray(js("[document.getElementById('login-account-password').value]")).getString(0))
        assertTrue(js("window.fixtureInputEvents >= 2") == "true")
        assertEquals(0, web.sessionPosts)
        assertEquals(0, web.loginPosts)
        assertEquals("true", js("window.__kudoLoginMemory.isEnabled()"))
    }

    @Test fun accountSelectionAndDeletingTheCurrentAccountClearOnlyItsAutofilledValues() {
        store.save(SavedLoginCredential(8, "another", "another", "second-fixture-password"))
        store.save(SavedLoginCredential(7, "fixture", "fixture", "first-fixture-password"))
        screen()
        compose.waitUntil(10000) { js("document.getElementById('login-account-name').value === 'fixture'") == "true" }
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithText("another").performClick()
        compose.waitUntil(10000) { js("document.getElementById('login-account-name').value === 'another'") == "true" }
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithContentDescription("删除已保存账号 another").performClick()
        compose.onNodeWithText("删除已保存账号？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertNotNull(store.read(8))
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithContentDescription("删除已保存账号 another").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(10000) { store.read(8) == null }
        compose.waitUntil(10000) { js("document.getElementById('login-account-password').value === ''") == "true" }
        assertNotNull(store.read(7))
        compose.waitUntil(5000) { js("window.__kudoLoginMemory.isEnabled()") == "true" }
    }

    @Test fun disabledMemoryDoesNotFillOrOverwriteExistingRecordsButStillAllowsDeletion() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "old-fixture-password"))
        screen(DisplaySettings(rememberLoginCredentials = false))
        assertEquals("\"\"", js("document.getElementById('login-account-password').value"))
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNode(hasText("fixture") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithContentDescription("删除已保存账号 fixture").performClick()
        compose.onNodeWithText("取消").performClick()
        type(password = "new-fixture-password"); authenticate(); complete()
        assertEquals("old-fixture-password", store.read(7)!!.password)
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithContentDescription("删除已保存账号 fixture").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(5000) { store.accounts().isEmpty() }
    }

    @Test fun turningMemoryOffClearsAutofilledValuesWithoutDeletingRecords() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "old-fixture-password"))
        screen()
        compose.waitUntil(5000) { js("document.getElementById('login-account-password').value !== ''") == "true" }
        compose.runOnIdle { display = display.copy(rememberLoginCredentials = false) }
        compose.waitUntil(5000) { js("window.__kudoLoginMemory.isEnabled() === false && document.getElementById('login-account-password').value === ''") == "true" }
        assertEquals("old-fixture-password", store.read(7)!!.password)
    }

    @Test fun turningMemoryOffDiscardsAnAuthenticatedCandidateBeforeCompletion() {
        screen(); type(); authenticate()
        compose.runOnIdle { display = display.copy(rememberLoginCredentials = false) }
        compose.waitUntil(5000) { js("window.__kudoLoginMemory.isEnabled()") == "false" }
        complete()
        assertTrue(store.accounts().isEmpty())
    }

    @Test fun outsideOriginsAndChildFramesNeverReceiveSavedCredentials() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "first-fixture-password"))
        screen()
        compose.waitUntil(10000) { js("document.getElementById('login-account-password').value !== ''") == "true" }
        val child = """<script>window.answer=null;window.settled=false;if(window.KudoSavedLogin){KudoSavedLogin.onmessage=e=>window.answer=e.data;KudoSavedLogin.postMessage(JSON.stringify({type:'ready',doc:'child',url:'https://linux.do/login'}));}setTimeout(()=>window.settled=true,250);</script>"""
        js("var frame=document.createElement('iframe');frame.id='hostile-frame';frame.srcdoc=${JSONObject.quote(child)};document.body.appendChild(frame)")
        compose.waitUntil(10000) { js("document.getElementById('hostile-frame').contentWindow.settled === true") == "true" }
        assertEquals("true", js("document.getElementById('hostile-frame').contentWindow.answer === null"))
        compose.runOnUiThread { web.loadOutside() }
        compose.waitUntil(10000) { js("location.origin === 'https://outside-fixture.test'") == "true" }
        assertEquals("\"undefined\"", js("typeof window.KudoSavedLogin"))
        assertEquals("\"\"", js("document.getElementById('login-account-password').value"))
    }

    @Test fun unreadableVaultShowsTheErrorInTheDialogAndRequiresExplicitClear() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "first-fixture-password"))
        screen()
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithContentDescription("删除已保存账号 fixture").performClick()
        target.getSharedPreferences(name, Context.MODE_PRIVATE).edit().putString("vault", "damaged-fixture").commit()
        compose.onNodeWithText("删除").performClick()
        val error = "无法读取已保存账号，请删除后重新保存"
        compose.waitUntil(5000) { compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(error).assertIsDisplayed()
        assertEquals("damaged-fixture", target.getSharedPreferences(name, Context.MODE_PRIVATE).getString("vault", null))
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("已保存账号").performClick()
        compose.onNodeWithText("清除已保存账号").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(5000) { store.accounts().isEmpty() }
    }

    @Test fun accountDialogsFollowAllMaterialsAndBothThemes() {
        store.save(SavedLoginCredential(7, "fixture", "fixture", "first-fixture-password"))
        var settings by mutableStateOf(DisplaySettings())
        compose.setContent { KudoTheme(settings) {
            if (loginVisible) LoginScreen(vm, {}, {}, { FixtureWebView(it).also { created -> web = created } }, { store })
        } }
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("已保存账号").fetchSemanticsNodes().isNotEmpty() }
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) for (mode in GlassMode.entries) {
            compose.runOnIdle { settings = settings.copy(theme = theme, glass = mode) }
            compose.onNodeWithContentDescription("已保存账号").performClick()
            compose.onNodeWithText("fixture").assertIsDisplayed()
            compose.onNodeWithContentDescription("删除已保存账号 fixture").performClick()
            compose.onNodeWithText("删除已保存账号？").assertIsDisplayed()
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try { File(target.getExternalFilesDir(null), "login-memory-$theme-$mode.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            } } finally { bitmap.recycle() }
            compose.onNodeWithText("取消").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("删除已保存账号？").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test fun privacyExplainsOptionalLocalPasswordStorageAndDeletion() {
        compose.setContent { KudoTheme(DisplaySettings(theme = ThemeMode.LIGHT)) {
            com.kudo.android.ui.account.AboutScreen(back = {})
        } }
        compose.onNodeWithTag("about-content").performScrollToNode(hasText("隐私说明"))
        compose.onNodeWithText("隐私说明").performClick()
        compose.onNodeWithText("记住账号密码", substring = true).assertIsDisplayed()
        compose.onNodeWithText("默认开启", substring = true).assertIsDisplayed()
        compose.onNodeWithText("设置 → 隐私", substring = true).assertIsDisplayed()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try { File(target.getExternalFilesDir(null), "login-memory-privacy.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        } } finally { bitmap.recycle() }
    }

    private inner class FixtureWebView(context: Context) : WebView(context) {
        val errors = mutableListOf<String>()
        @Volatile var sessionPosts = 0
        @Volatile var loginPosts = 0
        @Volatile var finishedLogin = false
        @Volatile var destructions = 0
        @Volatile var destroyedWhileAttached = false
        override fun destroy() {
            destructions++
            destroyedWhileAttached = isAttachedToWindow
            super.destroy()
        }
        fun loadOutside() = loadUrl("https://outside-fixture.test/login")
        override fun setWebChromeClient(client: WebChromeClient?) {
            super.setWebChromeClient(object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    errors += message.message().take(500)
                    return true
                }
            })
        }
        override fun setWebViewClient(client: WebViewClient) {
            super.setWebViewClient(object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = client.onPageStarted(view, url, favicon)
                override fun onPageFinished(view: WebView, url: String) {
                    client.onPageFinished(view, url)
                    if (loginPosts > 0) finishedLogin = true
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = client.shouldOverrideUrlLoading(view, request)
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val path = request.url.path
                    val body = if (path == "/session") { sessionPosts++; response.get() }
                        else if (path == "/login" && request.method == "POST") { loginPosts++; "<html><body id='fixture-signed-in'>fixture success</body></html>" }
                        else if (path == "/login") HTML
                        else "<html></html>"
                    return WebResourceResponse(if (path == "/session") "application/json" else "text/html", "UTF-8", ByteArrayInputStream(body.toByteArray()))
                }
            })
        }
    }

    private companion object {
        val HTML = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body>
          <label for="login-account-name">fixture account</label><input id="login-account-name" autocomplete="off">
          <label for="login-account-password">fixture password</label><input id="login-account-password" type="password" autocomplete="off">
          <form id="hidden-login-form" method="post" action="https://linux.do/login" style="display:none"><input name="username"><input name="password" type="password"></form>
          <script>
          window.fixtureInputEvents=0;document.addEventListener('input',()=>window.fixtureInputEvents++);
          window.fixtureLogin=async function(kind){
            const payload = kind==='xhr' ? await new Promise(resolve=>{const x=new XMLHttpRequest();x.open('POST','/session');x.onload=()=>resolve(JSON.parse(x.responseText));x.send('fixture=only');})
              : await fetch('/session',{method:'POST',body:'fixture=only'}).then(r=>r.json());
            if(payload.error){window.fixtureResult='failed';return;}
            const f=document.getElementById('hidden-login-form');
            f.querySelector('[name=username]').value=document.getElementById('login-account-name').value;
            f.querySelector('[name=password]').value=document.getElementById('login-account-password').value;
            f.submit();
          };
          </script></body></html>"""
    }
}
