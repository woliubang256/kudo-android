# Agent Note: 已登录个人中心与网站消息分组

Status: implemented

## Problem

已登录的个人中心仍使用大标题、独立卡片背景和大尺寸 Material 菜单，缺少社区摘要与常用个人功能。消息只有混合列表，不能按网站分组访问。

## Decision

[个人标签折叠](2026-10-30-personal-tabs-collapse.md)让私信和话题/回复的标题随上滑收起，仅保留 Tab 吸顶；下滑与快速回顶展开标题，分页缓存及每页阅读位置不变。

话题/回复与私信收件箱/已发送/归档均使用 HorizontalPager，点击和横滑共享当前页；每页单独保存列表位置。PersonalTopicsViewModel按页键保存内容、游标、加载和错误，离开时取消在途请求并保留已成功数据，回到未完成首载的页才重新读取；预组合不请求，只有 settled 当前页允许刷新和上拉分页。账号仍由ViewModel身份隔离，历史前台刷新规则保持。

[访问历史修复](../bug-fix/2026-10-14-topic-visit-history.md)补全原生看帖的服务端访问参数，并让历史列表返回前台时刷新；首屏不重复请求，其他个人列表与分页规则保持。

功能以 FluxDO e1bd839 的个人中心为参照，独立实现 Kotlin 界面与接口，不复制 GPL Flutter 源码。用户确认本期不包含 AI、LDC/CDK、导出管理；“我的”标题及其右侧设置按钮均移除。保留已完成的访客界面。

顶部来源与布局由[方形个人中心顶部](2026-10-10-member-square-header.md)部分替代：优先 profile_background_upload_url，空值或加载失败使用头像和白底；展开与吸顶显示同一图片底部。头像及独立右箭头进入个人主页，没有额外“查看个人主页”菜单行。状态栏颜色通过主题单一入口管理，离开页面恢复。摘要来自 /u/{username}/summary.json，默认访问天数、已读帖子、获赞、发帖数，失败不冒充零。账号身份和取消作用域隔离辅助读取。

主快捷入口是话题、收藏、点赞、历史；“我的点赞”使用青绿色赞图标并进入原生送出赞列表，对应当前账号网站的 likes-given 页面，账号用户名来自会话，ViewModel key 包含账号 id。下方包含私信、聊天、待审核、徽章、等级条件、权限允许的邀请，以及界面显示、关于。菜单使用酷安式小图标、紧凑网格和扁平行。Connect 独立限定来源读取真实等级条件，认证或结构变化提供应用内网页恢复，绝不向其他域转发主站 Cookie。

“我的话题”顶栏在刷新按钮旁提供“我的草稿”图标，进入现有草稿页，返回保留话题列表位置。草稿仍按账号隔离，保留本机/云端草稿、回复/私信恢复和删除确认，不借入口迁移改动存储或提交行为。历史和私信顶栏不显示此入口。

通知按全部、回复、赞、私信分组。保留服务器类型和导航信息，完整分页后过滤，不能过滤当前一页就宣称没有更多结果。消息页不再显示独立标题行，Tab 与刷新、全部已读图标合并为一行；操作栏在 Backdrop 层中按用户选择的 GlassMode 呈现。账号变化取消旧请求和缓存，标记已读仅由明确点击触发。真实账号验收只读，写操作使用离线夹具。

[解决通知](../bug-fix/2026-10-10-solved-notifications.md)通过custom类型的专用message识别，显示真实主题标题和蓝色勾选；未读黄点仍独立显示，其他custom事件不误判为解决通知。

关注通知按discourse-follow的following类型800识别，主行显示关注者用户名，说明为“已开始关注你”，头像旁以关注标识区别普通动态。账号来自data.display_username，缺失时仅接受顶层acting_user_username；不使用original_username、通知URL或当前会话账号猜测关注者。点击仍标读，但优先通过独立回调进入该账号的既有原生个人主页；缺少账号或目标等于当前用户时不跳转，也不回退自己的网页主页。801/802是关注用户发帖/回复事件，不套用新关注语义；其他通知、徽章入口、分页及分组不变。

字段依据为discourse/discourse-follow的plugin.rb、lib/follow/updater.rb与assets/javascripts/discourse/initializers/follow-initializer.js：800的display_username是follower，网页适配器同样以该字段构建userPath。只改应用内消息点击，不拦截WebView内链接，不扩大系统通知点击载荷。

回复包含提及、引用和群组提及；赞包含合并点赞和 reactions；论坛私信不混用聊天通知。[通知游标分页](../bug-fix/2026-12-07-notification-cursor.md)约束首屏、翻页与重试的接口。权限过滤后当前页为空也推进。空组最多自动扫描3页，尚有游标时不显示全量为空。消息标签支持左右滑动，私信组提供原生收件箱入口。

## Related decisions

“我的点赞”的轻量列表复用[公开活动数据协议](../architecture/2026-10-10-public-profile-data.md)：只读取当前账号的 `/user_actions.json?username=…&filter=1&offset=…`，不顺带请求资料、背景和统计。LikedPostsViewModel 按请求代次取消旧结果，刷新保留现有列表直到新结果返回，失败重试保留原请求的刷新/分页语义；合并按活动 key 去重，原始 offset 仍由数据层推进，同一话题的不同楼层不能合并。页面提供刷新、继续加载、空态与错误恢复，点击条目保留原楼层 URL。ViewModel 身份在导航接线时绑定账号 id。

检索个人中心、通知、背景、草稿、FluxDO 和 Connect。[账号与草稿](../../implemented/feature/2026-10-07-account-and-composer.md)、[用户背景](../../implemented/feature/2026-10-10-user-decoration.md)、[访客界面](../../implemented/feature/2026-10-10-guest-account-layout.md)部分重叠并保留其会话、签名和访客边界；标题图替代“我的”资料卡背景的用途，其余背景语义继续成立。[数据契约](../../implemented/architecture/2026-10-07-discourse-data-contract.md)继续约束分页与会话。没有完全吸收或过时的提案。

## Alternatives considered

- 沿用通知URL能避免新增原生回调，但当前故障即表现为进入被关注者自己的网页主页，且URL不保证表达关注者身份；按明确的800类型和关注者字段跳转原生主页。
- 用original_username或当前登录账号兜底可以保证总有可点击目标，但无法证明它们是关注者，可能重现跳自己主页的问题；缺少可确认的关注者时保持消息页，不猜测目标。

- 复用单列表并在每次切换话题类型或信箱时清空重读，状态最少且读取最新，但横滑会反复请求并失去阅读位置；以页键缓存已成功内容与游标，只取消在途读取，刷新仍由当前页显式触发。

- 整个个人中心使用网站 WebView：能最快覆盖全部功能，但用户明确要求酷安式原生密度，核心资料和个人内容使用原生展示，网页仅承载需要网站认证或独立复杂流程的入口。
- 点赞入口直接打开完整公开主页的“赞”标签：能复用整页交互，但还会读取资料、卡片和统计；专用列表只复用活动协议和条目，减少无关请求。
- 按通知类型向普通分页接口传 filter_by_types，可减少空组扫描。本功能立项时上游仅在 recent 分支支持此参数，该模式可能更新 last_seen，也不提供完整历史。普通接口后来支持按类型分页，本客户端仍用一份完整分页结果支持四个分组共享加载和已读状态。
- 用当前一页做分组：实现简单、切换快，但回复或赞可能在后续页，必须保留继续加载能力。

## Testing

- 2026-10-16 PersonalHistoryUiTest的5项真机回归通过（artifacts/personal-emoji-pagers-tests.txt与content-tabs-final-tests.txt）：话题/回复横滑、跨页恢复第16项、私信三信箱与缓存、历史前台刷新不重复首载及原有分页。首次新增定位匹配到回复卡片中的“回复”文字，改为限定Role.Tab后通过，运行时代码未为断言调整。夹具只读，无真实私信写入。

- LikedPostsViewModelTest 4项通过（artifacts/liked-posts-unit.txt）：当前账号 filter=1、原始 offset、同主题不同楼层、刷新替换、分页/刷新失败重试、延迟请求取消、换账号隔离、空页结束。与 UserProfileDataTest、AccountDataTest 合计21项通过（artifacts/liked-posts-build.txt）。
- LikedPostsUiTest 与 MemberAccountUiTest 共8项在 RMX2202 / Android 13 通过（artifacts/liked-posts-device.txt）：送出赞分页重试和原楼层跳转、空态和会话过期、280dp深色130%字号、个人中心快捷入口替换、话题顶栏按钮对齐、进入现有草稿页和返回保留列表位置、历史/私信不显示草稿按钮；读取流程无写请求。草稿测试使用独立偏好文件，不改真实账号草稿。
- 实际登录账号从个人中心进入“我的点赞”读取真实送出赞记录，并从“我的话题”右上角进入现有草稿页。截图 artifacts/live-liked-posts.png、live-topics-draft-entry.png，草稿空态布局 live-drafts-layout.json。分页和楼层跳转的可控断言使用夹具，没有对真实内容点踩、点赞或编辑草稿。
- 同签名 `adb install -r` 覆盖开发版0.2.3 / 2005，首次安装时间保持2026-10-13 04:31:25，实际账号仍已登录；没有卸载或清数据。Lint通过（artifacts/current-features-lint.txt）。此轮连接设备不是一加13，不能推断其专有行为。

- 151项JVM测试通过，覆盖个人接口、通知分类和分页、草稿版本保护、私信与聊天提交契约、账号代次；最终日志 artifacts/member-account-final-checks.txt。
- 21项真机用例通过（artifacts/member-account-final-device.txt），包括访客页面、标题图、滚动状态栏、窄屏大字号、通知跨页筛选、表单及删除本机恢复副本不触发云端删除。所有写操作使用离线夹具。
- GuestNotificationsUiTest 与 MemberAccountUiTest 更新覆盖：消息标题消失、通知标签改为“全部”、刷新和全部已读图标与 Tab 同行，并检查消息操作栏材质容器。
- Lint无错误，30项既有警告和1项提示。verify-notes与差异空白检查通过。
- 真实已登录账号确认沉浸式标题、四项统计、紧凑入口和删除重复顶部动作，截图 artifacts/member-account-live-profile.png。同签名覆盖安装保留登录。
- Connect首次需要独立会话：应用内网页自动认证后，返回原生页面刷新能读取与网页一致的真实条件和进度，截图 artifacts/member-account-live-trust-authenticated.png。没有向外部来源转发主站凭据。
- 真实消息接口验收遇到站点429限流，正确展示重试状态；未点击通知或全部已读。四组交互和跨页结果使用离线夹具验证，不能据此声称真实通知端到端验收完成。

## Consequences

关注通知先由AccountNoticesTest的2项新增用例复现通用文案与错误账号回退，再由MemberAccountUiTest的2项新增真机用例复现走网页而非原生主页、缺失账号误走自己的URL。修复后22项相关JVM测试（AccountNoticesTest、NotificationProtocolTest、UserProfileDataTest）与17项RMX2202 / Android13真机测试（MemberAccountUiTest、NotificationUiTest、BadgeGalleryUiTest）通过，日志为artifacts/follow-notice-green-build.txt和artifacts/follow-notice-green-device.txt。覆盖关注者用户名和标识、进入真实UserScreen组件、工具栏返回、重复点击仅标读一次、缺失/同账号不跳转，以及801/802、解决通知和徽章通知回归。已查看following-notice-corrected.png与following-notice-native-profile.png；网络与写操作使用离线夹具，没有标读真实通知。同签名、原版本2021 / 0.2.10-dev覆盖安装，保留真机数据。

关注者缺失或目标为当前账号时仍可标读，但不生成跳转，避免错误打开自己的资料；这也意味着异常通知不能保证有可打开的个人主页。后续插件改变类型或账号字段时必须重新核对角色，不能靠URL或会话补出关注者。该修复不额外请求关注关系或改变网页浏览规则。

个人内容和通知具有紧凑原生入口，资料加载失败不冒充零，账号切换不混用。代价是维护多种Discourse接口与Connect HTML契约；页面或认证变化需要网页恢复入口。聊天内容前台每20秒刷新，离开或后台停止；消息提醒与读取同步由[运行通知](2026-10-10-runtime-local-notifications.md)接管，聊天按实际可见位置上报已读。线程和附件管理等完整功能保留应用内网页。聊天和邀请权限由服务器决定，站点限流时必须等待后重试。发帖、私信、聊天发送、邀请和真实草稿删除均未对真实账号执行，这些使用夹具验证。

个人中心入口后续将“我的话题”拆分为“话题/回复”两个原生 Tab；回复读取 /user_actions.json 的 filter=5，并保持楼层跳转。该页面采用下拉刷新与接近底部自动分页，移除手动加载按钮。
收藏与点赞列表也已改为下拉刷新、接近底部自动加载下一页，保留刷新、空态和失败重试；服务端分页不再显示手动“加载更多”按钮。
通知和聊天历史同样取消手动分页按钮：通知分组在滚动到底部时自动请求更早通知，聊天在向上滚动接近顶部时自动加载历史；两者均提供下拉刷新并保留失败重试。
云端草稿与公开主页分页也已统一为下拉刷新和滚动到底部自动加载，保留本机草稿、主页摘要、错误重试及楼层列表状态；服务端分页入口改为非交互提示，避免重复点击。
Tab 切换会递增请求代次，主页分页下拉刷新使用 refresh=true，避免旧响应覆盖新列表或被“已加载”保护短路。
