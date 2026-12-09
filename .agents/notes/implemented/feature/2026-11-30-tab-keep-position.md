# Agent Note: 底部导航切换保留浏览位置与再次点击刷新

Status: implemented

## Problem

四个底部页面由 root destination 内的 `when(selected)` 直接切换，离开的页面被移出 composition，内部的 LazyListState、PagerState 与折叠状态随之丢失，切回时从顶部开始。同时存在多处切页即刷新的链路：消息页在 selected 变化时重载第一页，社区目录超过 60 秒 TTL 会重载，个人页每次进入重新拉资料。用户希望切换只换页面并保留目标页浏览位置，只有再次点击当前页对应按钮才回顶并刷新。

## Decision

以 `remember(account.user?.id)` 在 NavHost 之外持有 TabNavigationStore，经 CompositionLocal 提供给四个页面（2026-12-03 上提生命周期，使进入二级页面再返回时 Store 不被 dispose，详见 [tab-and-directory-transition-regressions](../../implemented/bug-fix/2026-12-03-tab-and-directory-transition-regressions.md)）。Store 按字符串键保存首页、社区目录、消息与个人页的列表首项索引/偏移、Pager 页码以及每个 tab 的 reselect 序号；账号切换即重建 Store，位置不跨账号复用。四个页面创建列表状态时以保存值作为初始 index/offset，并在数据就绪后显式 scrollToItem 恢复，避免异步加载导致初始偏移失效。dispose 时回写当前位置。

底栏点击回调改为：点击不同页只赋值 selected；点击当前页调用 `reselect(tab)` 递增序号。各页面以挂载时的序号为基线，只在序号增大时回顶并刷新，避免切回页面重建时重放上一次刷新。首页还重置折叠页头并同步筛选页；社区目录与消息页滚动到顶部后刷新；个人页回顶、收起折叠头并重新拉资料。首页 categories 子页复用社区目录组件但用 `inHome` 区分作用域键，且不响应 tab 1 的 reselect。

切页链路的自动刷新收敛：消息页只在账号变化时加载一次，社区目录账号同步与加载解耦，仅在无数据时首次加载而非按 60 秒 TTL 重载，ON_RESUME 只同步账号；手动下拉刷新保持可用。首页新内容提示不再因切回 tab 0 自动刷新，用户再次点击当前 tab 才触发。

个人页统计资料随后按同一原则补齐：原先 `member` / `summary` / `loading` 是 `MemberProfileScreen` 内的局部 `remember`，切回即销毁并重新发起 `repository.user` 与 `repository.userSummary`，同时「正在读取统计…」文字出现又消失、撑高页头造成内容跳变。现在以 `profile:<id>:<username>:stats` 为键把 `ProfileStatsSnapshot(member, summary)` 存入 TabNavigationStore：冷启动首次进入（无快照）加载一次；切回有快照时 `LaunchedEffect` 直接返回并沿用快照；只有再次点击当前 tab（`revision(4)` → `refresh++`）或点击错误重试才重新获取。请求完成后回写快照，失败保留上一次统计值。提示文案、显示位置与页头组件保持原样，未改动。

## Existing note audit

检索 refreshFromNavigation、loadNotices、切 tab 与回顶：[首页新数据提示](../../implemented/feature/2026-10-08-home-live-refresh.md)的“底栏点击刷新先回首页和顶部”被本篇部分取代，保留 MessageBus 提示、差异检查与主动刷新本身；[返回列表保持阅读现场](../../implemented/bug-fix/2026-10-11-feed-return-stability.md)的显式回顶请求继续保留，本篇只改变底栏触发时机；[快速回顶](../../implemented/feature/2026-10-11-quick-scroll-to-top.md)与[社区目录](../../implemented/feature/2026-10-15-community-directory.md)的状态机制被复用，不改变其行为。

## Alternatives considered

- 四页常驻 composition 只切换可见性：滚动状态天然保留，但液态玻璃 backdrop 会采样隐藏页，启动即同时触发四个页面的加载，且回顶按钮的 target 会竞争；不采用。
- 把位置写入各 ViewModel：贴合既有 SearchViewModel 模式，但四个页面分属三个 ViewModel 且个人页数据为局部状态，需要穿透大量参数；改用 root 作用域的集中 Store。
- 只去掉自动刷新、不保存位置：改动最小，但切回仍从顶部开始，不满足主要诉求。
- 把「正在读取统计…」改成顶部从上往下滑出的刷新图标，或给个人页加下拉刷新：复用首页 `PullToRefreshDefaults.IndicatorBox` 视觉最自然，也能消除文字提示的突兀；但切回页面仍会重新加载并清空统计，跳变根因未除，且需要改动页头契约与嵌套滚动手势链。本次只收敛加载时机，不采用。

## Consequences

切回其他 tab 不再自动拉取最新数据，页面显示的是离开时的内容与位置；首页有更新提示时需再次点击当前 tab 才刷新。位置以 item index 加 offset 保存，内容增删或账号数据变化时是近似恢复。个人页折叠头以像素整数保存，配置变更后按可用高度夹紧。

个人页统计快照与 Store 同生命周期（账号切换即重建），进程被杀后首次进入会重新加载一次；快照只存 `member` 与 `summary`，错误态不缓存，切回时不显示重试提示，仅刷新失败时短暂显示。刷新期间保留已有统计值，不再出现「—」到数值的闪变。

Store 的 `page` / `savePage` 与 `position` / `savePosition` 一律以**字符串作用域键**寻址（首页 `home`、消息 `notifications`、社区 `directory-tab:*` / `directory-home:*`、个人 `profile:*`），只有 `reselect` / `revision` 使用 Int tab 下标。首版误把 `page` 的 map 与签名写成 Int，四个页面却传字符串键，导致 `compileDebugKotlin` 报 6 处 Argument type mismatch；已统一为字符串键修复。本机缺少 JDK 17 与 Android SDK，编译由云端 Actions 验证；真机回归仍未执行。

## Testing

待执行：四个 tab 各自滚动后切走切回保持位置、首页分页与折叠头恢复、社区类别/标签双页与展开列表恢复、消息三分组与分页恢复、个人页折叠头恢复、再次点击当前 tab 回顶并刷新、切回不触发重复刷新、账号切换位置隔离、配置变更与横竖屏、浅深色及三种材质。

个人页统计专项：冷启动首次进入只加载一次且统计正常出现；「我的」→「首页」→「我的」保留已有统计、不出现「正在读取统计…」、无页头高度跳变；在「我的」再次点击「我的」才回顶并重新获取；刷新失败保留旧统计并可点击重试；账号切换后快照隔离；提示文字与显示位置保持原样。
