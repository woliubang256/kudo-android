# Agent Note: 修复首页玻璃态切页、目录展开动画与个人页返回重置

Status: implemented

## Problem

四个回归同时出现：首页顶部搜索栏收起呈玻璃态时，切换首页子 tab 会把页头恢复成默认实色并弹出搜索栏；分类页点击「所有类别」「所有标签」直接跳变到完整列表，没有进入动画也没有系统返回手势跟手；从具体类别/标签页返回时，上一屏的局部 BackHandler 与导航预测式返回竞争；「我的」进入任意选项页再返回，统计信息重新获取且列表位置、折叠头高度全部归零。

根因分成两类。首页是 `FeedScreen` 在 `pager.settledPage` 变化时显式把共享 `TopAppBarState` 的 `heightOffset` / `contentOffset` 写成 0，玻璃强度完全由 `collapsedFraction` 驱动，因此被一并清零；这是旧 Decide「只有实际切页才展开页头」与后来「恢复玻璃强度」修复的冲突。目录是两类入口走了两套机制：完整目录只是 `CommunityDirectoryScreen` 内的 `rememberSaveable` 布尔量，重组瞬时完成，NavHost 转场完全不参与；具体类别/标签则走 `navController.navigate`，但上一屏的 `BackHandler(expanded, ::collapse)` 在预测式返回重新组合上一屏时会被注册并争夺返回事件。「我的」是 `TabNavigationStore` 被创建在 `root` destination 的 composable lambda 内部，navigate 到二级页时 root 离开 composition，Store 连同统计快照、位置与高度一起被 dispose，popBackStack 返回后按 `remember(account.user?.id)` 创建的是全新空 Store，防重加载守卫因 `cachedStats == null` 失效。

## Decision

首页子 tab 切换只负责同步筛选与触发 `categories` 入口，不再触碰共享页头 offset；展开页头仍由显式信号负责：再次点击底部首页 tab、列表显式回顶/刷新、快速回顶动画。

「所有类别」「所有标签」提升为真正的 NavHost destination `directory-all/{kind}?scope={scope}`，`kind` 决定初始 pager 页，`scope` 区分首页内嵌与底栏分类。入口传 `openAll` 回调改为 `nav.navigate`，返回由 `nav.popBackStack()` 完成，因此继承全局 200ms `LinearEasing` 水平滑动与 navigation-compose 2.9.7 内建的预测式返回位移。路由展开态两类目录都保持完整列表，切页不退回侧栏；路由态禁用局部 `BackHandler`，工具栏返回按钮直接 pop，返回事件只有单一消费者。`CommunityDirectoryScreen` 保留 `openAll == null` 时的局部模式，既有夹具与 UI 测试无需改动。目录 ViewModel 上提到 KudoApp 顶层，与路由展开页共享同一实例，避免进入展开页重复请求。

**返回跟手回归修复**：`directory-all`、`category/{id}`、`tag/{slug}` 都经 `topicListComposable` 注册，该函数在 NavHost 的同一个 `AnimatedContent.transition` 上挂了 `topic-feed-blur` 的 `transition.animateDp`，原本固定用 `tween(300, FastOutSlowInEasing)`。Compose 的 `SeekableTransitionState.seekTo` 用 `fraction × transition.totalDurationNanos` 求播放时间，而 `totalDurationNanos` 取该 transition 上所有子动画时长的最大值；这个 300ms 非线性子动画把总时长从 200ms 拉长，并把 linear 手势进度二次映射成 FastOutSlowIn 曲线，于是具体类别/标签页返回时页面位移与手指错位（先慢后快）。修复：`blurEnabled`（一镜到底源页面）分支保留原曲线，其余页面改用 `tween(200, LinearEasing)`，与 NavHost 四段转场的时长和 easing 完全对齐，总时长回到 200ms，seek 恢复线性。`topicDetailComposable` 的 `topic-card-progress`（第 272 行）同样用 FastOutSlowIn，但仅 `activeSnapshot != null` 的一镜到底场景启用，分类页不触发，保持不变。本轮未改 NavHost 四段（本就是 200ms LinearEasing）。

`TabNavigationStore` 上提到 NavHost 之外、与账号同生命周期，`CompositionLocalProvider` 覆盖整个 NavHost。root destination 重建时 Store 不再被销毁，四个页面的统计快照、列表位置、Pager 页码、顶部高度与折叠状态都能在二级页返回后直接恢复；账号切换仍重建 Store，隔离不跨账号复用。

再次点击底栏「首页」时，回顶和刷新只由当前可见的首页子页处理。Pager 可能同时保留相邻的列表或内嵌目录，隐藏页的滚动位置需要保留，才能在下一次切页时恢复。

## Existing note audit

检索预测式返回、所有类别、TabNavigationStore：[预测式返回水平转场](../../implemented/feature/2026-11-30-predictive-back-horizontal-transition.md)定义的全局 200ms 线性滑动与库级手势映射保持不变，本篇只是让目录展开页也进入这套机制；[类别与标签目录](../../implemented/feature/2026-10-15-community-directory.md)中「所有类别和所有标签作为独立模式、返回键先退出完整目录模式」被本篇部分取代：两种完整目录仍是独立列表状态，但状态承载从局部布尔量改为 NavHost destination；[底部导航保留浏览位置](../../implemented/feature/2026-11-30-tab-keep-position.md)的 Store 作用域从 root destination 扩大到 NavHost 之外，其余键约定、reselect 语义与个人页统计快照规则不变；[返回话题列表保持阅读现场](../../implemented/bug-fix/2026-10-11-feed-return-stability.md)中「只有实际切页才展开页头」被本篇取代，显式回顶与刷新行为保留。没有完全吸收或过时的提案。

## Alternatives considered

- 保留目录局部布尔模式，用 `AnimatedContent` 加 `PredictiveBackHandler` 自己把手势进度映射到位移：可以不新增 route，但需要与目录自身的 `HorizontalPager`、首页外层 Pager 的手势边界重新协商，且返回事件仍需处理与局部 BackHandler 的竞争，改动面比复用 NavHost 更大。
- 在二级页返回时重新给 Store 灌入缓存、或把四个页面常驻 composition：前者要为每个页面单独补一套跨 destination 快照，后者会让液态玻璃 backdrop 采样隐藏页并触发并发加载，两者都不如提升 Store 生命周期干净。
- 只把 `member` / `summary` 改为 `rememberSaveable`：能保住统计数据，但列表位置与折叠高度仍依赖 Store，且需要为 `Member` / `UserSummary` 提供 Saver，不能一次解决三个字段的复位。
- 仅删掉首页子 tab 的 offset 清零、保留玻璃态，但保留目录局部模式：能修好第 1 项，第 2、3 项仍无动画，不满足一致性诉求。

## Consequences

首页子 tab 之间现在共享同一玻璃强度与搜索栏收起状态，用户必须显式回顶或再次点击底部首页 tab 才恢复默认页头。目录完整列表进入二级页面后，返回落点是展开态页面而不是侧栏；以程序化 `nav.popBackStack()` 触发的既有测试继续通过，真实手势路径由云端构建与后续真机回归覆盖。全局转场时长仍是 200ms，路由展开页与具体类别/标签页的进入返回方向一致。

Store 提升后其存活期长于单个 destination，但短于进程；进程被杀后首次进入仍会加载一次统计。目录 ViewModel 改为 Activity 作用域，按账号代次取消请求的逻辑保持不变。本机缺少 JDK 17 与 Android SDK，编译与打包由 GitHub Actions 验证。

## Testing

云端构建 Debug 和 AndroidTest APK，63 项相关 JVM 单测通过。UI 回归覆盖目录隐藏时保留位置、显示时再次点击回顶和刷新，以及个人统计失败后重新进入再加载。云端没有连接 Android 设备，UI 用例已编译，真机结果待验证。

待执行：首页玻璃态下切换全部子 tab 保持搜索栏隐藏与玻璃采样；首页显式回顶、下拉刷新、再次点击底部 tab 仍能展开页头；底栏分类与首页内嵌分类的「所有类别」「所有标签」均从右滑入、手势返回全程线性跟手（无先慢后快）、返回后保留展开态与滚动位置；展开态切换类别/标签页不回侧栏；具体类别/标签页返回手势线性跟手且落回原展开态；一镜到底卡片展开返回仍是柔和曲线、无回归；「我的」进入设置、帖子、收藏、应用广场等选项页返回后统计不重新请求、位置与折叠高度不变；再次点击「我的」仍刷新；账号切换隔离位置与快照；浅深色及三种材质下目录展开页顶部材质正常。
