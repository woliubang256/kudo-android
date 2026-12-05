package com.kudo.android.ui.account

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.view.View
import android.webkit.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kudo.android.ui.components.PageTopBar
import com.kudo.android.ui.components.WebPageScaffold
import com.kudo.android.ui.components.TopBarTextButton
import com.kudo.android.ui.web.webViewProviderLabel
import com.kudo.android.KudoApplication
import com.kudo.android.data.SavedLoginAccount
import com.kudo.android.data.SavedLoginCredential
import com.kudo.android.data.SavedLoginFailure
import com.kudo.android.data.SavedLoginStore
import com.kudo.android.ui.components.CommunityIconButton
import com.kudo.android.ui.components.showKudoToast
import com.kudo.android.ui.theme.LocalDisplaySettings
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LoginScreen(vm: AccountViewModel, back: () -> Unit, verified: () -> Unit,
    webViewFactory: (Context) -> WebView = { WebView(it) },
    vaultFactory: (Context) -> SavedLoginStore = { (it.applicationContext as KudoApplication).container.savedLogins }) {
    val context = LocalContext.current
    val vault = remember { vaultFactory(context) }
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    var loading by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var bridge by remember { mutableStateOf<LoginCredentialBridge?>(null) }
    val rememberPassword = LocalDisplaySettings.current.rememberLoginCredentials
    var selected by remember { mutableStateOf<SavedLoginCredential?>(null) }
    var accounts by remember { mutableStateOf<List<SavedLoginAccount>>(emptyList()) }
    var vaultError by remember { mutableStateOf<String?>(null) }
    var operationError by remember { mutableStateOf<String?>(null) }
    var vaultLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SavedLoginAccount?>(null) }
    var clearAll by remember { mutableStateOf(false) }
    val visibility = remember { MutableTransitionState(false) }
    val showing = visibility.currentState || visibility.targetState
    val backdrop = rememberLayerBackdrop()
    fun dismiss() { if (!busy) visibility.targetState = false }
    fun requestDelete(account: SavedLoginAccount?) {
        operationError = null; deleting = account; clearAll = account == null; visibility.targetState = true
    }
    fun failure(error: Exception) {
        val explanation = (error as? SavedLoginFailure)?.message ?: "已保存账号操作失败，请重试"
        if ((error as? SavedLoginFailure)?.unreadable == true) vaultError = explanation
        if (visibility.currentState || visibility.targetState) operationError = explanation else message = explanation
    }
    LaunchedEffect(vault, rememberPassword) {
        vaultLoaded = false
        if (!rememberPassword) {
            selected = null
            withContext(Dispatchers.Main.immediate) { bridge?.forget() }
        }
        try {
            val loaded = withContext(Dispatchers.IO) { vault.accounts() to if (rememberPassword) vault.read() else null }
            accounts = loaded.first; selected = loaded.second; vaultError = null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { vaultError = (error as? SavedLoginFailure)?.message ?: "无法读取已保存账号" }
        finally { vaultLoaded = true }
    }
    LaunchedEffect(bridge, rememberPassword, selected, vaultLoaded) {
        withContext(Dispatchers.Main.immediate) { bridge?.configure(rememberPassword && vaultLoaded, selected) }
    }
    DisposableEffect(Unit) {
        vm.webSessionBoundary()
        onDispose { vm.webSessionBoundary(); bridge?.close(); selected = null; webView?.stopLoading(); webView?.destroy(); webView = null }
    }
    Box(Modifier.fillMaxSize()) {
    WebPageScaffold(header = {
        Column {
        PageTopBar("登录与网页验证", back) {
            if (accounts.isNotEmpty() || vaultError != null) CommunityIconButton(Icons.Rounded.ManageAccounts, "已保存账号", {
                operationError = null; deleting = null; clearAll = false; visibility.targetState = true
                webView?.clearFocus()
            }, enabled = !busy && !showing)
            TopBarTextButton(if (vm.checkingSession) "检查中…" else "完成登录", {
                scope.launch {
                    if (busy || vm.checkingSession) return@launch
                    busy = true
                    try {
                    CookieManager.getInstance().flush()
                    vm.webSessionBoundary()
                    if (vm.checkSession()) {
                        val current = vm.user
                        val pending = if (rememberPassword && current != null) bridge?.approved(current.id, current.username) else null
                        if (pending != null) withContext(Dispatchers.IO) { vault.save(pending) }
                        else if (rememberPassword && selected == null) showKudoToast(context, "本次登录未记住密码")
                        verified()
                    }
                    else message = vm.sessionError?.message ?: "尚未检测到登录；若已完成验证，可以返回浏览话题。"
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { failure(error) }
                    finally { busy = false }
                }
            }, enabled = !vm.checkingSession && !busy && !showing && vaultLoaded)
        }
        message?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (rememberPassword && bridge?.supported == false) Text("当前 WebView 不支持账号密码记忆", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }, modifier = if (showing) Modifier.clearAndSetSemantics {} else Modifier) { _ ->
        // Sample the native underlay only. WebView rendering never enters a glass sampling layer.
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MaterialTheme.colorScheme.surface))
            AndroidView(factory = { context ->
                webViewFactory(context).apply {
                    // WRAP_CONTENT makes Chromium's CSS viewport units resolve to zero in AndroidView.
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    isSaveEnabled = false
                    isSaveFromParentEnabled = false
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    bridge = LoginCredentialBridge(this).also { it.configure(rememberPassword && vaultLoaded, selected) }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.scheme != "https"
                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { loading = true; bridge?.navigating(url) }
                        override fun onPageFinished(view: WebView, url: String) { loading = false; CookieManager.getInstance().flush(); bridge?.install() }
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            if (webView === view) webView = null
                            bridge?.close(); bridge = null
                            loading = false
                            message = "WebView renderer exited (" + webViewProviderLabel(view.context) + "), please update Android System WebView or Chrome and retry."
                            return true
                        }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) { loading = false; message = "网页加载失败，请检查网络后重新进入。" } }
                    }
                    webChromeClient = WebChromeClient()
                    webView = this
                    loadUrl("https://linux.do/login")
                }
            }, modifier = Modifier.fillMaxSize(), update = {
                it.importantForAccessibility = if (showing) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            })
    }
    SavedLoginDialogs(visibility, backdrop, accounts, selected?.accountId, vaultError, operationError, deleting, clearAll, busy, rememberPassword && vaultLoaded, ::dismiss,
        select = { id -> scope.launch {
            if (busy || !rememberPassword) return@launch
            busy = true
            try {
                val value = withContext(Dispatchers.IO) { vault.read(id) }
                if (value != null) { selected = value; bridge?.fill(value) }
                visibility.targetState = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(error) }
            finally { busy = false }
        } }, requestDelete = ::requestDelete, remove = { scope.launch {
            if (busy) return@launch
            busy = true
            try {
                val id = deleting?.id
                withContext(Dispatchers.IO) { if (clearAll) vault.clear() else if (id != null) vault.remove(id) }
                if (clearAll || selected?.accountId == id) { bridge?.forget(); selected = null }
                accounts = withContext(Dispatchers.IO) { vault.accounts() }; vaultError = null
                visibility.targetState = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure(error) }
            finally { busy = false }
        } })
    }
}
