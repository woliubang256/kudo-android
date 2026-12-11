package com.kudo.android.ui

import android.content.Intent
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kudo.android.data.*
import com.kudo.android.ui.account.*
import com.kudo.android.ui.apps.*
import com.kudo.android.ui.components.*
import com.kudo.android.ui.editor.*
import com.kudo.android.ui.feed.*
import com.kudo.android.ui.theme.KudoTheme
import com.kudo.android.ui.topic.*
import com.kudo.android.ui.web.WebScreen
import com.kudo.android.ui.web.MiniAppTasks
import com.kudo.android.ui.web.MiniAppFloatingHost
import kotlinx.coroutines.launch

@Composable
private inline fun <reified T : ViewModel> model(key: String, noinline create: () -> T): T = viewModel(key = key, factory = viewModelFactory { initializer { create() } })

@Composable
internal fun RefreshFeedOnResume(feed: FeedViewModel, user: Member?) {
    LaunchedEffect(user?.id, user?.unifiedNew) { feed.setUser(user) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        feed.setUser(user)
    }
}

@Composable
internal fun ObserveHomeUpdates(feed: FeedViewModel, user: Member?, visible: Boolean, homeTabs: List<HomeTab>? = null, ready: Boolean = true) {
    fun configure() { if (homeTabs == null) feed.setUser(user) else feed.configureHomeTabs(homeTabs, user) }
    LaunchedEffect(user?.id, user?.unifiedNew, homeTabs, ready) { if (ready) configure() }
    if (visible && ready) LifecycleResumeEffect(feed, user?.id, user?.unifiedNew, homeTabs) {
        configure()
        feed.setUpdatesActive(true)
        onPauseOrDispose { feed.setUpdatesActive(false) }
    }
}

@Composable
internal fun ObserveTopicUpdates(topic: TopicViewModel) {
    if (!LocalReadingBlocked.current) LifecycleResumeEffect(topic) {
        topic.setUpdatesActive(true)
        onPauseOrDispose { topic.setUpdatesActive(false) }
    }
}

@Composable
fun KudoApp(app: AppContainer, incomingUrl: String? = null, linkSequence: Long = 0L, consumeLink: () -> Unit = {},
    incomingNotification: NotificationTarget? = null, consumeNotification: () -> Unit = {},
    incomingDownloads: Boolean = false, consumeDownloads: () -> Unit = {},
    reporting: com.kudo.android.reporting.ReportingController? = null) {
    val display by app.settings.display.collectAsStateWithLifecycle()
    var darkStatusIcons by remember { mutableStateOf<Boolean?>(null) }
    KudoTheme(display, darkStatusIcons) {
        ReportingConsentPrompt(reporting)
        EditorToolBackdropHost {
        VerificationHost(app.client, app.userAgent) {
        ArticleFootnoteHost {
        QuickScrollToTopHost {
        val account = model("account") { AccountViewModel(app) }
        // 分类目录与「所有类别/所有标签」二级页共享同一实例，避免展开页重新加载
        val directory = model("community-directory") { CommunityDirectoryViewModel(app.repository) }
        val homeTabsRevision by app.homeTabs.revision.collectAsStateWithLifecycle()
        val configuredHomeTabs = remember(homeTabsRevision, account.user?.id) { app.homeTabs.load(account.user?.id) }
        val sessionStable = account.sessionReady && !account.checkingSession
        SideEffect { if (sessionStable) MiniAppTasks.account(account.user?.id) }
        val homeUpdate = model("home-update") { HomeUpdateViewModel(GitHubUpdates()::latest) }
        val nav = rememberNavController()
        // 与账号同生命周期：进入二级页面再返回时 root destination 会重建，Store 必须存活以保留各页位置、顶部状态和统计快照
        val tabNavigation = remember(account.user?.id) { TabNavigationStore() }
        val topicTransitions = remember(nav, account.user?.id) { TopicTransitions(nav) }
        val avatarTransitions = remember(nav, account.user?.id) { AvatarTransitions(nav) }
        LaunchedEffect(incomingDownloads, linkSequence) {
            if (incomingDownloads) { nav.navigate("downloads") { launchSingleTop = true }; consumeDownloads() }
        }
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        val appLinks = remember(context) { ExternalAppLinkLauncher(context) }
        fun showMessage(text: String) { showKudoToast(context, text) }
        var refreshEpoch by rememberSaveable { mutableIntStateOf(0) }
        var postEditResult by remember(account.user?.id) { mutableStateOf<PostEditResult?>(null) }
        var readingEpoch by rememberSaveable { mutableIntStateOf(0) }
        val readingSync = remember(app.repository, scope) {
            TopicReadingSync(scope, app.repository) { readingEpoch++ }
        }
        SideEffect { readingSync.setAccount(account.user?.id) }
        DisposableEffect(readingSync) { onDispose { readingSync.close() } }
        var selected by rememberSaveable { mutableIntStateOf(0) }
        fun openBrowser(url: String) {
            if (Uri.parse(url).scheme !in listOf("https", "http")) return
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                val browser = context.packageManager.resolveActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")), PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo?.packageName?.takeUnless { it == "android" || it == context.packageName }
                if (browser != null) context.startActivity(intent.setPackage(browser))
                else context.startActivity(Intent.createChooser(intent, "浏览器打开").putExtra(
                    Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, com.kudo.android.MainActivity::class.java))))
            }
            catch (_: Exception) { showMessage("没有可打开此链接的浏览器") }
        }
        fun login() { nav.navigate("login") { launchSingleTop = true } }
        LaunchedEffect(MiniAppTasks.loginRequested) {
            if (MiniAppTasks.loginRequested) { login(); MiniAppTasks.consumeLogin() }
        }
        fun authenticated(action: () -> Unit) { if (account.user == null) login() else action() }
        fun topic(id: Int, number: Int? = null) { topicTransitions.openTopic(id, number) }
        fun user(username: String) { avatarTransitions.openUser(username) }
        fun openTag(tag: TopicTag) {
            val slug = tag.slug.ifBlank { tag.name }
            if (slug.isNotBlank()) nav.navigate("tag/${Uri.encode(slug)}?id=${tag.id ?: 0}&name=${Uri.encode(tag.name)}") { launchSingleTop = true }
        }
        fun invalidLink() { showMessage("无法打开此链接") }
        fun openMiniApp(url: String) {
            if (sessionStable) MiniAppTasks.open(context, url, account.user?.id)
            else showMessage("正在确认登录状态，请稍后重试")
        }
        fun openWebPage(url: String) { nav.openWebPage(url, ::invalidLink, miniApp = ::openMiniApp) }
        fun openLink(url: String) {
            if (app.downloads.isLikelyDownload(url)) {
                app.downloads.enqueue(url)?.let { showMessage("已加入下载队列") }
                return
            }
            if (appLinks.open(url, display.externalLinkMode)) return
            val fallback = ExternalAppLinkPolicy.fallbackUrl(url) ?: return invalidLink()
            val target = LinuxDoLink.parseContent(fallback)
            if (target is LinuxDoDestination.Topic) topic(target.id, target.number)
            else if (target is LinuxDoDestination.User) user(target.username)
            else nav.openContentLink(fallback, { selected = 0 }, ::invalidLink, ::openMiniApp)
        }
        fun editor(id: Int? = null, number: Int? = null, categoryId: Int? = null) { authenticated { nav.navigate("compose?topic=${id ?: 0}&reply=${number ?: 0}&category=${categoryId ?: 0}") } }
        ApkInstallHost {
        UpdateDownloadEnvironment(app.downloads, ::openBrowser) {
        LaunchedEffect(account) { account.events.collect { showMessage(it) } }
        val downloadLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(app.downloads, downloadLifecycle) {
            downloadLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.downloads.events.collect { event ->
                    showMessage(when (event) {
                        is com.kudo.android.media.DownloadEvent.Completed -> "${event.fileName} 下载完成"
                        is com.kudo.android.media.DownloadEvent.Failed -> "${event.fileName} 下载失败"
                    })
                }
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { account.checkSession() } }
        IncomingLinuxDoLink(nav, incomingUrl, linkSequence, { selected = 0 },
            ready = sessionStable, miniApp = ::openMiniApp, consume = consumeLink)
        com.kudo.android.notifications.NotificationPermission(account.user?.id)
        IncomingNotification(nav, incomingNotification, account.sessionReady, account.user?.id, linkSequence,
            { selected = 3 }, account::readNotificationTarget, { app.notifications.consume(it); consumeNotification() })
        val floatingRoute by nav.currentBackStackEntryAsState()
        MiniAppFloatingHost(account.user?.id, sessionStable, pageKey = floatingRoute?.id) {
        com.kudo.android.ui.library.ImageLibraryEnvironment(app.imageLibrary, account.user?.id, sessionStable) {
        TopicPresentationEnvironment(app.repository, account.user?.id) {
        AvatarEnvironment(app.repository, account.user?.id) {
        MiniAppPreviewEnvironment(app.repository, account.user?.id) {
            ImageGalleryHost(loadAlbum = { id ->
                val detail = app.repository.detail(id, 1)
                val first = detail.originalPost ?: detail.stream.firstOrNull()?.let { firstId ->
                    app.repository.posts(id, listOf(firstId)).firstOrNull { it.number == 1 }
                }
                parseArticle(first?.cooked ?: error("暂时无法读取主帖图片")).articleImages()
            }, openLink = ::openLink, accountKey = account.user?.id) {
            TopicActionsHost(app.repository, account.user, display.glass, ::login,
                ignored = { id, username -> account.recordIgnore(id, username, true); refreshEpoch++ },
                message = { showMessage(it) }, editPost = { id, post ->
                    authenticated { nav.navigate("edit-post/${post.id}?topic=$id") }
                }, openHistory = { _, post -> nav.navigate("post-history/${post.id}") }, composeMessage = { recipient, source ->
                    authenticated { nav.navigate("new-message?recipient=${Uri.encode(recipient)}&topic=${source.topicId}&post=${source.postNumber}&title=${Uri.encode(source.topicTitle)}") }
                }, changed = {
                    refreshEpoch++
                    nav.currentBackStackEntry?.savedStateHandle?.set("refresh", System.nanoTime())
                }) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
                TopicTransitionHost(topicTransitions, avatarTransitions) {
                CompositionLocalProvider(LocalTabNavigationStore provides tabNavigation) {
                NavHost(nav, "root", Modifier.widthIn(max = 840.dp).fillMaxSize(),
                    enterTransition = { slideInHorizontally(tween(200, easing = LinearEasing)) { it } },
                    exitTransition = { slideOutHorizontally(tween(200, easing = LinearEasing)) { -it / 4 } + fadeOut(tween(200, easing = LinearEasing)) },
                    popEnterTransition = { slideInHorizontally(tween(200, easing = LinearEasing)) { -it / 4 } + fadeIn(tween(200, easing = LinearEasing)) },
                    popExitTransition = { slideOutHorizontally(tween(200, easing = LinearEasing)) { it } }) {
                    topicListComposable("root") {
                        val feed = model("feed") { FeedViewModel(app.repository, initialUser = account.user, updates = DiscourseMessageBus(app.client, userAgent = app.userAgent, route = app.network::client), initialHomeTabs = configuredHomeTabs, autoLoad = sessionStable) }
                        val state by feed.state.collectAsStateWithLifecycle()
                        val pages by feed.pages.collectAsStateWithLifecycle()
                        val backdrop = rememberLayerBackdrop()
                        ObserveHomeUpdates(feed, account.user, selected == 0, configuredHomeTabs, sessionStable)
                        LaunchedEffect(feed) {
                            feed.refreshEvents.collect { count ->
                                if (count > 0) showMessage("已为你加载${count}条新内容")
                            }
                        }
                        LaunchedEffect(refreshEpoch) { feed.refreshIfRequested(refreshEpoch) }
                        LaunchedEffect(readingEpoch, account.user?.id) {
                            feed.refreshReadListsIfRequested(readingEpoch, account.user?.id)
                        }
                        LaunchedEffect(account.user?.id) {
                            if (selected == 3 && account.user != null) account.loadNotices()
                        }
                        CompositionLocalProvider(LocalQuickScrollBottomPadding provides
                            (WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 88.dp)) {
                        HomeUpdateHost(homeUpdate, selected == 0 && !com.kudo.android.BuildConfig.DEBUG, ::openBrowser) {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().layerBackdrop(backdrop).background(MaterialTheme.colorScheme.background)) {
                                when (selected) {
                                    0 -> FeedScreen(state.forUser(account.user), account.user, { if (sessionStable) feed.select(it) }, { if (sessionStable) feed.refresh() }, { if (sessionStable) feed.more() }, { topic(it) }, ::user, { nav.navigate("search") }, { if (account.user == null) login() else user(account.user!!.username) }, { directory.useAccount(account.user?.id); if (sessionStable) directory.loadIfStale() }, listStyle = display.topicListStyle, pages = pages,
                                        categoryContent = { active -> CommunityDirectoryHost(directory, account.user?.id, sessionStable, ::login,
                                            { nav.navigate("category/${it.id}") }, ::openTag, ::openWebPage, inHome = true, active = active,
                                            openAll = { nav.navigate("directory-all/$it?scope=home") }) },
                                        homeTabs = configuredHomeTabs, editTabs = if (sessionStable) ({ nav.navigate("home-tabs?account=${account.user?.id ?: 0}") }) else null)
                                    1 -> CommunityDirectoryHost(directory, account.user?.id, account.sessionReady, ::login,
                                        { nav.navigate("category/${it.id}") }, ::openTag, ::openWebPage,
                                        openAll = { nav.navigate("directory-all/$it?scope=tab") })
                                    3 -> NotificationsScreen(account, ::login, ::topic, ::openWebPage,
                                        { nav.navigate("personal/${AccountDestination.MESSAGES.name}") },
                                        badges = { badgeId -> nav.navigate("account-records/${AccountDestination.BADGES.name}?badge=${badgeId ?: 0}") }, profile = ::user)
                                    4 -> ProfileScreen(account.user, ::login, { nav.navigate("settings") }, { nav.navigate("bookmarks") }, { account.user?.username?.let(::user) }, repository = app.repository, about = { nav.navigate("about") }, downloads = { nav.navigate("downloads") }, imageLibrary = { nav.navigate("image-library") }, apps = { nav.navigate("apps") { launchSingleTop = true } },
                                        destination = { destination ->
                                            when (destination) {
                                                AccountDestination.BOOKMARKS -> nav.navigate("bookmarks")
                                                AccountDestination.TRUST -> nav.navigate("trust")
                                                AccountDestination.TOPICS, AccountDestination.HISTORY, AccountDestination.MESSAGES -> nav.navigate("personal/${destination.name}")
                                                AccountDestination.DRAFTS -> nav.navigate("drafts")
                                                AccountDestination.LIKES -> nav.navigate("liked-posts")
                                                AccountDestination.CHAT, AccountDestination.PENDING, AccountDestination.BADGES, AccountDestination.INVITES -> nav.navigate("account-records/${destination.name}")
                                            }
                                        }, statusBarStyle = { darkStatusIcons = it })
                                }
                            }
                            GlassNavigation(selected, {
                                if (it == selected) tabNavigation.reselect(it)
                                else selected = it
                            }, { if (display.navigationAction == NavigationAction.SEARCH) nav.navigate("search") else editor() }, backdrop, display.glass, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp).widthIn(max = 530.dp).fillMaxWidth(), homeHasUpdates = state.forUser(account.user).hasUpdates, action = display.navigationAction, unreadCount = account.unreadCount)
                        }
                        }
                        }
                    }
                    topicListComposable("directory-all/{kind}?scope={scope}", arguments = listOf(
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("scope") { type = NavType.StringType; defaultValue = "tab" }
                    )) { entry ->
                        val kind = entry.arguments?.getString("kind").orEmpty()
                        val scope = entry.arguments?.getString("scope").orEmpty()
                        CommunityDirectoryHost(directory, account.user?.id, account.sessionReady, ::login,
                            { nav.navigate("category/${it.id}") }, ::openTag, ::openWebPage,
                            inHome = scope == "home", active = true, initialExpanded = kind,
                            routeMode = true, back = { nav.popBackStack() })
                    }
                    topicListComposable("home-tabs?account={account}", arguments = listOf(navArgument("account") { type = NavType.IntType; defaultValue = 0 })) { entry ->
                        val owner = entry.arguments!!.getInt("account").takeIf { it > 0 }
                        if (!sessionStable || owner != account.user?.id) {
                            MaterialPagePlaceholder("编辑首页 Tab", { nav.popBackStack() }) { LoadingRow() }
                            LaunchedEffect(owner, account.user?.id, sessionStable) { if (sessionStable && owner != account.user?.id) nav.popBackStack() }
                        } else {
                            val vm = model("home-tabs-editor-$owner") { HomeTabsEditorViewModel(app.repository, owner, app.homeTabs.load(owner)) { app.homeTabs.save(owner, it) } }
                            val state by vm.state.collectAsStateWithLifecycle()
                            HomeTabsEditorScreen(state, vm::move, vm::add, vm::remove, vm::restore, vm::query, vm::source, vm::retry,
                                save = { if (account.sessionReady && !account.checkingSession && owner == account.user?.id) { vm.save(); nav.popBackStack() } },
                                back = { nav.popBackStack() }, login = ::login)
                        }
                    }
                    topicListComposable("category/{id}", arguments = listOf(navArgument("id") { type = NavType.IntType })) { entry ->
                        val id = entry.arguments!!.getInt("id")
                        val vm = model("category-$id") { FeedViewModel(app.repository, id, account.user) }
                        val state by vm.state.collectAsStateWithLifecycle()
                        val pages by vm.pages.collectAsStateWithLifecycle()
                        RefreshFeedOnResume(vm, account.user)
                        val category = account.categories.firstOrNull { it.id == id } ?: state.categories.firstOrNull { it.id == id }
                            ?: Category(id, "社区分类", "", "", "", 0)
                        FeedScreen(state.forUser(account.user, inCategory = true), account.user, vm::select, vm::refresh, vm::more, { topic(it) }, ::user, { nav.navigate("search") }, ::login, {}, category = category, back = { nav.popBackStack() }, listStyle = display.topicListStyle, pages = pages, createTopic = { editor(categoryId = it) }, glass = display.glass)
                    }
                    topicListComposable("tag/{slug}?id={id}&name={name}", arguments = listOf(navArgument("slug") { type = NavType.StringType }, navArgument("id") { type = NavType.IntType; defaultValue = 0 }, navArgument("name") { type = NavType.StringType; defaultValue = "" })) { entry ->
                        val slug = entry.arguments!!.getString("slug").orEmpty()
                        val id = entry.arguments!!.getInt("id").takeIf { it > 0 }
                        val vm = model("tag-$slug-${id ?: 0}") { FeedViewModel(app.repository, initialUser = account.user, tagSlug = slug, tagId = id) }
                        val state by vm.state.collectAsStateWithLifecycle()
                        val pages by vm.pages.collectAsStateWithLifecycle()
                        RefreshFeedOnResume(vm, account.user)
                        TagFeedScreen(slug, state.forUser(account.user, inCategory = true), account.user, vm::select, vm::refresh, vm::more,
                            { topic(it) }, ::user, { nav.navigate("search") }, ::login, { nav.popBackStack() }, display.topicListStyle, pages, name = entry.arguments!!.getString("name").orEmpty())
                    }
                    topicListComposable("search") {
                        val vm = model("search") { SearchViewModel(app.repository, account.user?.id) }
                        val state by vm.state.collectAsStateWithLifecycle()
                        LaunchedEffect(vm, account.user?.id) { vm.useAccount(account.user?.id) }
                        SearchScreen(state.forAccount(account.user?.id), vm::search, { nav.popBackStack() }, ::topic, ::user, ::login, listStyle = display.topicListStyle,
                            openCategory = { nav.navigate("category/$it") }, openTag = ::openTag,
                            changeKind = vm::changeKind, changeSort = vm::changeSort, clear = vm::clear, refreshHistory = vm::refreshHistory,
                            loadMetadata = vm::loadMetadata, suggestTags = vm::suggestTags, applyFilters = vm::applyFilters, clearHistory = vm::clearHistory,
                            initialScrollIndex = vm.scrollIndex, initialScrollOffset = vm.scrollOffset, saveScrollPosition = vm::saveScrollPosition)
                    }
                    topicListComposable("personal/{destination}") { entry ->
                        val member = account.user
                        val destination = AccountDestination.entries.firstOrNull { it.name == entry.arguments?.getString("destination") }
                        if (member != null && destination != null) {
                            val vm = model("personal-${member.id}-$destination") { PersonalTopicsViewModel(app.repository, member.username, destination) }
                            PersonalTopicsScreen(vm, account.categories, display.topicListStyle, { nav.popBackStack() }, ::login, ::topic, ::user,
                                { nav.navigate("new-message") }, drafts = { nav.navigate("drafts") })
                        } else MaterialPagePlaceholder("个人内容", { nav.popBackStack() }) { EmptyState("登录后查看", "登录后查看自己的社区内容。", actionLabel = "登录", action = ::login) }
                    }
                    topicListComposable("liked-posts") {
                        val member = account.user
                        if (member != null) {
                            val vm = model("liked-posts-${member.id}") { LikedPostsViewModel(app.repository, member.username) }
                            val state by vm.state.collectAsStateWithLifecycle()
                            LikedPostsScreen(state, { nav.popBackStack() }, ::login, ::openLink,
                                { vm.load() }, { vm.load(true) }, vm::retry)
                        } else MaterialPagePlaceholder("我的点赞", { nav.popBackStack() }) {
                            EmptyState("登录后查看点赞", "你送出的赞会出现在这里。", actionLabel = "登录", action = ::login)
                        }
                    }
                    composable("trust") {
                        account.user?.let { member ->
                            TrustScreen(member, app.connect, { nav.popBackStack() }, {
                                nav.openWebPage("https://connect.linux.do/", ::invalidLink, nativeConnect = false)
                            })
                        } ?: MaterialPagePlaceholder("等级要求", { nav.popBackStack() }) { EmptyState("登录后查看等级", "查看当前账号的等级条件与进度。", actionLabel = "登录", action = ::login) }
                    }
                    composable("account-records/{destination}?badge={badge}", arguments = listOf(
                        navArgument("badge") { type = NavType.IntType; defaultValue = 0 }
                    )) { entry ->
                        val member = account.user
                        val destination = AccountDestination.entries.firstOrNull { it.name == entry.arguments?.getString("destination") }
                        if (member != null && destination != null) key(member.id, destination) {
                            AccountRecordsScreen(destination, member, app.repository, app.settings, { nav.popBackStack() }, ::login,
                                ::openWebPage, ::topic, { id -> nav.navigate("chat/$id") }, ::editor,
                                initialBadgeId = entry.arguments?.getInt("badge")?.takeIf { it > 0 }) { text ->
                                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("邀请链接", text))
                                showMessage("已复制邀请链接")
                            }
                        } else MaterialPagePlaceholder("个人功能", { nav.popBackStack() }) { EmptyState("请先登录", "登录后查看个人内容。", actionLabel = "登录", action = ::login) }
                    }
                    composable("drafts") {
                        val member = account.user
                        if (member != null) DraftsScreen(member, app.repository, app.settings, { nav.popBackStack() }, ::login) { draft ->
                            if (draft.remote) nav.navigate("cloud-draft/${Uri.encode(draft.key)}")
                            else if (draft.privateMessage) nav.navigate("new-message?draft=${Uri.encode(draft.key)}")
                            else editor(draft.topicId, draft.replyTo, draft.categoryContext)
                        } else MaterialPagePlaceholder("我的草稿", { nav.popBackStack() }) { EmptyState("登录后查看草稿", "草稿按账号分别保存。", actionLabel = "登录", action = ::login) }
                    }
                    composable("cloud-draft/{key}") { entry ->
                        account.user?.let { member ->
                            LaunchedEffect(member.id) { if (account.categories.isEmpty()) account.loadCategories() }
                            CloudDraftScreen(entry.arguments!!.getString("key")!!, member, app.repository, app.settings, account.categories,
                                { nav.popBackStack() }, ::login) { result ->
                                nav.popBackStack(); refreshEpoch++
                                if (!result.queued) result.topicId?.let { topic(it) }
                                showMessage(if (result.queued) "已提交审核" else "发布成功")
                            }
                        } ?: MaterialPagePlaceholder("云端草稿", { nav.popBackStack() }) { EmptyState("请先登录", "登录后继续编辑。", actionLabel = "登录", action = ::login) }
                    }
                    composable("new-message?recipient={recipient}&draft={draft}&topic={topic}&post={post}&title={title}", arguments = listOf(navArgument("recipient") { defaultValue = "" },
                        navArgument("draft") { defaultValue = "" }, navArgument("topic") { type = NavType.IntType; defaultValue = 0 },
                        navArgument("post") { type = NavType.IntType; defaultValue = 0 }, navArgument("title") { defaultValue = "" })) { entry ->
                        account.user?.let { member -> key(member.id) {
                            val sourceTopic = entry.arguments?.getInt("topic") ?: 0
                            val sourcePost = entry.arguments?.getInt("post") ?: 0
                            val sourceTitle = entry.arguments?.getString("title").orEmpty()
                            PrivateMessageScreen(member, app.repository, app.settings, { nav.popBackStack() }, published = { result ->
                                nav.popBackStack()
                                if (!result.queued) result.topicId?.let { topic(it) }
                                showMessage(if (result.queued) "私信已提交审核" else "私信已发送")
                            }, recipient = entry.arguments?.getString("recipient").orEmpty(), existingDraftKey = entry.arguments?.getString("draft").orEmpty(),
                                source = if (sourceTopic > 0 && sourcePost > 0 && sourceTitle.isNotBlank()) PostMessageSource(sourceTopic, sourcePost, sourceTitle) else null)
                        } } ?: MaterialPagePlaceholder("写私信", { nav.popBackStack() }) { EmptyState("请先登录", "登录后发送私信。", actionLabel = "登录", action = ::login) }
                    }
                    avatarComposable("chat/{id}?message={message}", arguments = listOf(navArgument("id") { type = NavType.IntType },
                        navArgument("message") { type = NavType.IntType; defaultValue = 0 })) { entry ->
                        account.user?.let { member ->
                            val id = entry.arguments!!.getInt("id")
                            val initialMessage = entry.arguments?.getInt("message")?.takeIf { it > 0 }
                            val vm = model("chat-${member.id}-$id-$initialMessage") { ChatViewModel(app.repository, id, initialMessage) }
                            ChatScreen(vm, member, app.settings, { nav.popBackStack() }, ::login,
                                { openWebPage("https://linux.do/chat/c/-/$id") }, ::openLink, ::user,
                                read = { if (account.user?.id == member.id) account.chatRead(id, it) })
                        } ?: MaterialPagePlaceholder("聊天", { nav.popBackStack() }) { EmptyState("请先登录", "登录后查看聊天。", actionLabel = "登录", action = ::login) }
                    }
                    composable("apps") {
                        val vm = model("app-square-${account.user?.id}") {
                            AppSquareViewModel(loadInfo = app.repository::miniAppDetails, load = app.repository::miniApps)
                        }
                        val state by vm.state.collectAsStateWithLifecycle()
                        key(vm) { AppSquareScreen(state, vm::search, vm::retry, vm::more, { nav.popBackStack() }, ::login,
                            ::openWebPage, initialGrid = app.settings.appSquareGrid(), saveGrid = app.settings::saveAppSquareGrid,
                            sort = vm::sort, showAbout = vm::showAbout, dismissAbout = vm::dismissAbout, retryAbout = vm::retryAbout,
                            loggedIn = account.user != null) }
                    }
                    composable("web?url={url}", arguments = listOf(navArgument("url") { type = NavType.StringType })) { entry ->
                        key(account.user?.id) {
                            WebScreen(entry.arguments!!.getString("url")!!, { nav.popBackStack() }, ::openBrowser,
                                openApp = { appLinks.open(it, display.externalLinkMode) }, externalLinkMode = display.externalLinkMode,
                                preferences = app.miniApps, accountId = account.user?.id, accountReady = sessionStable, login = ::login)
                        }
                    }
                    topicDetailComposable("topic/{id}?post={post}",
                        arguments = listOf(navArgument("id") { type = NavType.IntType }, navArgument("post") { type = NavType.IntType; defaultValue = 0 })) { entry ->
                        val id = entry.arguments!!.getInt("id")
                        val number = entry.arguments!!.getInt("post").takeIf { it > 0 }
                        val vm = model("topic-$id-$number-${account.user?.id}") {
                            TopicViewModel(app.repository, id, number, account.user?.id,
                                updates = DiscourseMessageBus(app.client, userAgent = app.userAgent, route = app.network::client), updateUser = account.user)
                        }
                        val state by vm.state.collectAsStateWithLifecycle()
                        val nonce by entry.savedStateHandle.getStateFlow("refresh", 0L).collectAsStateWithLifecycle()
                        LaunchedEffect(vm, postEditResult) {
                            postEditResult?.takeIf { it.topicId == id }?.let { vm.applyEdit(it); postEditResult = null }
                        }
                        LaunchedEffect(nonce) { if (nonce != 0L) vm.refresh() }
                        LaunchedEffect(vm) { vm.events.collect { showMessage(it) } }
                        TopicReactionHistoryHost(account.user?.id, entry.id, display.glass, app.repository::reactionHistory, ::user,
                            retainedController = vm.reactionHistory) {
                        ObserveTopicUpdates(vm)
                        TopicTransitionBody(state.detail != null || !state.loading) {
                        var replyTarget by rememberSaveable(account.user?.id) { mutableStateOf<Int?>(null) }
                        var replyQuote by rememberSaveable(account.user?.id) { mutableStateOf<String?>(null) }
                        val replyVisibility = remember(account.user?.id) { MutableTransitionState(replyTarget != null) }
                        val keyboard = LocalSoftwareKeyboardController.current
                        val replyShowing = replyVisibility.currentState || replyVisibility.targetState
                        val replyBackdrop = rememberLayerBackdrop()
                        LaunchedEffect(replyVisibility.currentState, replyVisibility.targetState) {
                            if (!replyVisibility.currentState && !replyVisibility.targetState) replyTarget = null
                        }
                        Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().layerBackdrop(replyBackdrop).then(if (replyShowing) Modifier.clearAndSetSemantics {} else Modifier)
                            .focusProperties { onEnter = { if (replyShowing) cancelFocusChange() } }.focusGroup()) {
                        TopicScreen(state, display.glass, { nav.popBackStack() }, vm::refresh, vm::more, ::login, { authenticated { vm.like(it) } }, { authenticated { vm.bookmark(it) } }, { post -> authenticated { replyQuote = null; replyTarget = post?.number ?: 0; replyVisibility.targetState = true } }, ::user, {}, ::openLink,
                            { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${state.detail?.title.orEmpty()}\nhttps://linux.do/t/$id") }, "分享话题")) },
                            follow = { authenticated { vm.follow() } }, react = { post, reaction -> authenticated { vm.react(post, reaction) } }, openBrowser = ::openBrowser, loadReplies = vm::loadReplies, resolveContext = vm::resolveContext,
                            readingEnabled = !replyShowing, onReadingBatch = { readingSync.submit(state.viewerId, it) }, onPostsRead = vm::markRead,
                            loadBoostRules = vm::loadBoostRules, boost = vm::boost, jumpTo = vm::jumpTo, previous = vm::previous,
                            vote = { post, name, options -> authenticated { vm.vote(post, name, options) } },
                            openCategory = { categoryId -> if (categoryId > 0) nav.navigate("category/$categoryId") { launchSingleTop = true } },
                            openTag = ::openTag, quoteReply = { post, markdown -> authenticated {
                                replyQuote = markdown; replyTarget = post.number; replyVisibility.targetState = true
                            } }, solution = { post -> authenticated { vm.toggleSolution(post) } })
                        }
                        val currentUser = account.user
                        val target = replyTarget
                        if (currentUser != null && target != null) {
                            val editorVm = model("reply-${currentUser.id}-$id-$target") { EditorViewModel(app, currentUser.id, id, target.takeIf { it > 0 }, categoryId = state.detail?.categoryId) }
                            LaunchedEffect(editorVm, replyQuote) {
                                replyQuote?.let { editorVm.edit(editorVm.draft.copy(raw = appendPostQuote(editorVm.draft.raw, it))); replyQuote = null }
                            }
                            LaunchedEffect(editorVm) { editorVm.published.collect { result ->
                                keyboard?.hide(); replyVisibility.targetState = false
                                vm.refresh(); refreshEpoch++
                                showMessage(if (result.queued) "内容已提交，等待社区审核" else "发布成功")
                            } }
                            ReplyEditorSheet(replyVisibility, editorVm.sending, { replyVisibility.targetState = false }, backdrop = replyBackdrop) {
                                val replyAuthor = if (target > 0) state.allPosts.firstOrNull { it.number == target }?.author
                                    else state.authorProfile ?: state.detail?.author
                                EditorScreen(editorVm, account.categories, account.categoryError, account::loadCategories,
                                    { keyboard?.hide(); replyVisibility.targetState = false }, replyAuthor = replyAuthor)
                            }
                        }
                        }
                        }
                    }
                    }
                    avatarComposable("post-history/{post}", arguments = listOf(navArgument("post") { type = NavType.IntType })) { entry ->
                        val postId = entry.arguments!!.getInt("post")
                        val vm = model("post-history-${account.user?.id}-$postId") { PostHistoryViewModel(app.repository, postId) }
                        val state by vm.state.collectAsStateWithLifecycle()
                        PostHistoryScreen(postId, state, vm::reload, vm::more, { nav.popBackStack() }, ::login, ::user, ::openLink)
                    }
                    composable("edit-post/{post}?topic={topic}", arguments = listOf(
                        navArgument("post") { type = NavType.IntType }, navArgument("topic") { type = NavType.IntType })) { entry ->
                        val postId = entry.arguments!!.getInt("post")
                        val topicId = entry.arguments!!.getInt("topic")
                        val currentUser = account.user
                        if (currentUser == null) ErrorState(ApiFailure(FailureKind.SIGN_IN, "登录后可编辑自己的内容"), {}, ::login)
                        else {
                            val vm = model("post-edit-${currentUser.id}-$postId") { PostEditViewModel(
                                loadPost = {
                                    app.repository.editablePost(postId, currentUser.id).also { require(it.topicId == topicId) { "编辑话题不匹配" } }
                                }, savePost = { source, draft -> app.repository.editPost(source, currentUser.id, draft.raw, draft.title, draft.reason) },
                                restore = { app.settings.postEditDraft(currentUser.id, postId) },
                                persist = { app.settings.savePostEditDraft(currentUser.id, postId, it) },
                            ) }
                            LaunchedEffect(vm) { vm.saved.collect {
                                postEditResult = it; refreshEpoch++; nav.popBackStack(); showMessage("修改已保存")
                            } }
                            PostEditScreen(vm, display.glass, { uri -> uploadEditorImage(app.repository, context, uri) }, { nav.popBackStack() }, ::login,
                                mentionSearch = { app.repository.composerMentions(it, vm.source?.topicId) })
                        }
                    }
                    composable("login") { LoginScreen(account, { refreshEpoch++; nav.popBackStack() }, { refreshEpoch++; nav.popBackStack(); showMessage("欢迎回来，${account.user?.displayName}") }) }
                    composable("settings") {
                        val network by app.network.state.collectAsStateWithLifecycle()
                        val limits by app.requestSettings.configuration.collectAsStateWithLifecycle()
                        SettingsScreen(display, app.settings::update, account.user, account::logout, { nav.popBackStack() }, ::openWebPage,
                            { nav.navigate("ignored-users") }, "${if (network.enabled) network.summary else "DoH 已关闭"} · ${limits.concurrent} 路并发",
                            { nav.navigate("doh-settings") }, reporting = reporting,
                            restart = { com.kudo.android.reporting.AppRestart.request(context) })
                    }
                    composable("image-library") { com.kudo.android.ui.library.ImageLibraryScreen({ nav.popBackStack() }) { topic(it.topicId, it.postNumber) } }
                    composable("downloads") { DownloadsScreen(app.downloads) { nav.popBackStack() } }
                    composable("doh-settings") { DohSettingsScreen(app.network, app.requestSettings) { nav.popBackStack() } }
                    composable("about") { AboutScreen(openLink = ::openWebPage, openExternal = ::openBrowser) { nav.popBackStack() } }
                    composable("ignored-users") {
                        LaunchedEffect(Unit) { account.checkSession() }
                        key(account.user?.id) { IgnoredUsersScreen(account.user, app.repository, { nav.popBackStack() }, ::login) { id, username ->
                            account.recordIgnore(id, username, false); refreshEpoch++
                        } }
                    }
                    topicListComposable("bookmarks") { LaunchedEffect(account.user?.id) { account.loadSaved() }; BookmarksScreen(account, { nav.popBackStack() }, ::login, ::topic) }
                    composable("unavailable") {
                        MaterialPagePlaceholder("内容不可访问", { nav.popBackStack() }) {
                            ErrorState(ApiFailure(FailureKind.NOT_FOUND, "内容不存在或暂无权限"), {}, ::login, { nav.popBackStack() })
                        }
                    }
                    topicListComposable("user-search/{username}") { entry ->
                        val username = entry.arguments!!.getString("username")!!
                        val vm = model("user-search-$username") { SearchViewModel(app.repository, account.user?.id, "@$username") }
                        val state by vm.state.collectAsStateWithLifecycle()
                        LaunchedEffect(vm, account.user?.id) { vm.useAccount(account.user?.id) }
                        SearchScreen(state.forAccount(account.user?.id), vm::search, { nav.popBackStack() }, ::topic, ::user, ::login, listStyle = display.topicListStyle,
                            openCategory = { nav.navigate("category/$it") }, openTag = ::openTag,
                            changeKind = vm::changeKind, changeSort = vm::changeSort, clear = vm::clear, refreshHistory = vm::refreshHistory,
                            loadMetadata = vm::loadMetadata, suggestTags = vm::suggestTags, applyFilters = vm::applyFilters, clearHistory = vm::clearHistory,
                            initialScrollIndex = vm.scrollIndex, initialScrollOffset = vm.scrollOffset, saveScrollPosition = vm::saveScrollPosition)
                    }
                    topicListComposable("user/{username}") { entry ->
                        val username = entry.arguments!!.getString("username")!!
                        key(username, account.user?.id) {
                            UserScreen(username, app.repository, { nav.popBackStack() }, ::login, ::openLink,
                                viewerId = account.user?.id, statusBarStyle = { darkStatusIcons = it }, initialMember = avatarTransitions.seed(entry)?.member,
                                search = { nav.navigate("user-search/${Uri.encode(username)}") },
                                message = { authenticated { nav.navigate("new-message?recipient=${Uri.encode(username)}") } }, openWeb = ::openWebPage)
                        }
                    }
                    composable("compose?topic={topic}&reply={reply}&category={category}", arguments = listOf(navArgument("topic") { type = NavType.IntType; defaultValue = 0 }, navArgument("reply") { type = NavType.IntType; defaultValue = 0 }, navArgument("category") { type = NavType.IntType; defaultValue = 0 })) { entry ->
                        val topicId = entry.arguments!!.getInt("topic").takeIf { it > 0 }
                        val replyTo = entry.arguments!!.getInt("reply").takeIf { it > 0 }
                        val categoryId = entry.arguments!!.getInt("category").takeIf { it > 0 }
                        val currentUser = account.user
                        if (currentUser == null) {
                            MaterialPagePlaceholder("发布", { nav.popBackStack() }) { EmptyState("登录后发布", "草稿会自动保存在本机。", actionLabel = "登录", action = ::login) }
                        } else {
                            val vm = model("editor-${currentUser.id}-$topicId-$replyTo-$categoryId") { EditorViewModel(app, currentUser.id, topicId, replyTo, categoryId = categoryId) }
                            LaunchedEffect(Unit) { if (account.categories.isEmpty()) account.loadCategories() }
                            LaunchedEffect(vm) { vm.published.collect { result ->
                                nav.previousBackStackEntry?.savedStateHandle?.set("refresh", System.nanoTime())
                                nav.popBackStack(); refreshEpoch++
                                if (!result.queued && topicId == null) result.topicId?.let { topic(it) }
                                showMessage(if (result.queued) "内容已提交，等待社区审核" else "发布成功")
                            } }
                            EditorScreen(vm, account.categories, account.categoryError, account::loadCategories, { nav.popBackStack() })
                        }
                    }
                }
                }
                }
            }
            }
            }
        }
        }
        }
        }
        }
        }
        }
        }
        }
        }
        }
    }
}
