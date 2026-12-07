# Agent Note: 官网会话、账号页面与持久草稿

Status: implemented

## Problem

社区的读写权限和登录状态需要一致，且网页验证、会话过期、网络超时不应导致假登录、假成功或草稿丢失。

从帖子发私信需要保留来源标题与具体楼层，同时不能覆盖发给同一作者的其他未发送私信。

## Decision

[访问历史修复](../bug-fix/2026-10-14-topic-visit-history.md)补全 track_visit 与返回历史刷新；本篇 /read.json 读取、其他列表和账号边界继续有效。

编辑器的页面呈现与回复承载由[酷安式表单](2026-10-10-coolapk-forms.md)部分替代，以下登录、上传与草稿契约继续成立。

AccountViewModel 通过 /session/current.json 确认用户，LoginScreen 提供 HTTPS 官网 WebView，关闭文件和内容访问，并使用[有界视口](../bug-fix/2026-10-10-webview-viewport.md)避免验证 iframe 被零高度限制隐藏。通知和收藏按需分页，成功标记已读后更新界面。退出登录清除本机 Cookie 和账号草稿，账号代次阻止过期通知请求重新写回。

[可选本机登录记忆](2026-12-06-local-login-credentials.md)扩展账号密码输入：设置中的“记住账号密码”默认开启，可随时关闭；开启时官网密码认证成功且原生会话身份一致后才加密保存，仅填充原官网表单，不自动提交。此独立记录退出登录仍保留，可选择或显式删除；原有官网认证、Cookie 会话、账号代次及草稿清理契约保持有效。

会话验证也绑定账号代次：退出后较早的 current_user 响应不能恢复旧用户；清理期间禁止新的会话验证。AccountViewModelTest 先复现延迟响应导致退出后重新登录的问题，再验证修复。

原生 Cookie 写入同时采用[请求与存储代次](../architecture/2026-10-07-discourse-data-contract.md)：接受不同账号、退出登录以及网页登录进入、完成与离开时使旧请求失效。退出在远端清理之前推进 Cookie 代次，不等待网络完成才保护本地状态。会话接口必须包含明确的 `current_user`；仅显式 null 表示访客，缺字段、错误类型或无有效身份按服务端异常保留已有账号，不能误当成登出。

冷启动首次确认账号属于会话发现，不推进 Cookie 代次，避免把并行加载的首页、图片与站点资料当作旧账号请求中断。只有已有会话结论后的身份变化才推进；显式退出和网页登录边界始终推进。

`/session/current.json` 的未登录结论只在同代次已出现不同且非空的 `_t` 时，用当前凭据只读复核一次；不恢复旧 token，不重放写入，不为无凭据或服务端已删除的当前 token 尝试自动登录。该会话端点的 404 表示无用户，其他端点的 404 保持原分类。网络、过盾和格式异常保留已确认账号及错误状态，第二次仍未登录则正常失效。

参考 [FluxDO 的会话复核实现](https://github.com/Lingyan000/fluxdo/blob/bc5a04b0fc09bde915415e2ab345bc24c8c8146c/lib/services/discourse/_auth.dart)区分认证信号与服务器确认、隔离会话代次并先验证候选凭据；本项目继续使用共享 CookieManager，不照搬其原生 CookieJar 与 WebView 双存储协调，也不加入旧 `_t` 回填。其网络异常复核在累计信号达到阈值时仍可能升级登出，本项目保持网络、过盾和格式异常不清除已确认账号的边界。

[FluxDO 的 User API Key 服务](https://github.com/Lingyan000/fluxdo/blob/bc5a04b0fc09bde915415e2ab345bc24c8c8146c/lib/services/user_api_key_service.dart)记录 linux.do 不允许申请 `write`，当前常量只申请 `one_time_password`；[登录流程](https://github.com/Lingyan000/fluxdo/blob/bc5a04b0fc09bde915415e2ab345bc24c8c8146c/lib/services/user_api_key_login_flow.dart)在登录收口后撤销并清除这种 Key。Discourse 的标准 scope 映射中 `one_time_password` 没有路由权限，只能使初次授权随附一次性 OTP，不能单凭该 Key 调用 `POST /user-api-key/otp` 长期恢复 Cookie。保留通用 `selfHeal` 代码不证明 linux.do 上实际启用了这条恢复路径；本项目不为此引入独立授权体系。站点权限限制来自该固定版本的 FluxDO 记录，未用真实授权独立验证 linux.do 当前生产配置。

网页登录切换账号或会话过期也推进账号代次，取消通知与收藏任务，清空旧数据、错误和分页游标；已读失败事件也核验代次。changingAccountDiscardsOldNotificationResponses 先在延迟通知返回后复现跨账号写回（artifacts/account-switch-repro.txt），再验证新账号不接收旧通知。

设置页持久化主题、材质和字号，并解释兼容材质。个人主页显示实际账号资料。

已登录个人中心的“我的话题”使用 /topics/created-by/{username}.json，仅列出自己创建的话题，不混用 /posted 的参与记录；浏览历史使用 /read.json。私信独立提供收件箱、已发送、归档，分别使用 private-messages、private-messages-sent、private-messages-archive。原生列表遵循服务端 more_topics_url，复用用户选择的信息流或标题样式；账号参与 ViewModel 身份，切换信箱取消旧请求并核验请求代次。完整入口与消息分组见[个人中心功能](2026-10-10-member-account-dashboard.md)。

等级徽标与菜单打开原生 Connect 页面，[Connect 普通链接](2026-10-29-native-connect-links.md)也复用该页面；显式官网入口绕过原生分流，避免认证和错误恢复回到同一原生页。ConnectRepository 只请求固定 connect.linux.do 来源，从共享 CookieManager 按该 URL 读取会话，拒绝自动跳转；认证跳转交给应用内 WebView。Jsoup 读取服务器标题、周期、环形/条形进度、限制与否决条件，不硬编码阈值；低等级 empty-state 保留网站说明，不虚构评估。页面结构变化明确报错并提供网页恢复，主站 DiscourseClient 的同源限制不放宽。

未登录“我的”的页面层级由[酷安式未登录个人中心](2026-10-10-guest-account-layout.md)接管：白色登录区和两条菜单行，关于入口使用独立页面；登录后的资料和会话契约继续成立。

EditorViewModel 按用户 id、话题和回复楼层隔离持久草稿。上传限制 10 MB 和明确图片 MIME 类型，成功后插入 Markdown。发送期间禁止再次发送；未知网络结果不重试，草稿保留，返回待审核则明确提示。只有服务端确认接收才删除草稿。

[分类内发帖入口](2026-10-10-category-publish.md)扩展新帖草稿的分类上下文隔离，通用新帖旧键与回复楼层隔离保持兼容；从分类打开的新草稿预选当前分类，从草稿列表恢复仍定位原上下文。

普通回复发送前读取并校验[网站和分类字数规则](../bug-fix/2026-10-10-reply-length.md)，规则未就绪或不足时不能提交，重试保留草稿。

草稿页合并按用户 ID 过滤的本机草稿和 /drafts.json 云端分页；本机回复保留目标楼层。云端编辑使用 /drafts/{key}.json，编辑同步保存本机恢复副本，显式保存携带 sequence，冲突或未知结果保留副本。修改正文保留原 JSON 的 tags、recipients 和插件字段，发布传 draft_key 由服务器清理对应草稿；未确认接收不清除本机副本。云端副本在本机列表可达，退出账号按既有策略清除。删除使用确认面板和原 sequence，写操作不重试。

`/drafts.json` 接受 `offset` 和 `limit`，上游列表响应提供 `drafts` 而无需提供 `has_more`。每页请求 20 条，非空页有显式布尔 `has_more` 时沿用该值，否则满页允许继续请求，短页终止。空页总是终止。偏移按实际读取条数推进，与本机草稿和界面去重独立。满页刚好是最后一页时允许一次空请求，以免遗漏真实的下一页。

本机恢复副本单独保存 backupKey：它的编辑目标仍是云端草稿，但删除只能清理本机副本，不能发送 DELETE 云端请求。DraftBackupUiTest 先复现恢复副本误用云端删除路径（artifacts/draft-backup-repro.txt），随后验证零写请求与本机清理。

徽章呈现由[徽章宫格](2026-10-10-badge-gallery.md)接管：完整目录与个人user_badges关联，已获得与未获得分明；不把徽章目录误当作本人已获徽章。待审核内容只读取 /posts/{username}/pending.json；撤回使用 DELETE /review/{id}，重新编辑前保留本机副本且检查现有草稿冲突。服务器不返回原回复目标时明确提示直接回复话题。邀请列表兼容顶层数组与对象包装，点击仅复制，不访问或消耗邀请；创建固定一次使用，由用户选择有效期和邮箱限制，成功以返回链接为准。聊天频道独立读取 /chat/api/me/channels，不能与论坛私信混用。

原生私信编辑器使用带 recipients 的账号草稿，发送 /posts.json 的 private_message 原型，收件人与正文只在明确发送时提交。聊天使用独立 /chat/{id} 发送，确认 message_id 后清除本机输入；原生频道支持创建单聊/群聊、正文、图片、历史分页，前台每20秒刷新，离开或后台停止。线程、附件管理等完整网站功能保留应用内聊天网页入口；不把轮询声称为 MessageBus 实时推送。

公开主页私信入口预填目标用户名，并使用 {accountId}_message_{username} 独立本机草稿，普通写私信仍保留 message_0，不能覆盖另一收件人的未发送内容。本机草稿索引支持用户名段，主题回复仍要求数值楼层；私信草稿不声明回复楼层。从草稿列表恢复时传入原始key并核对账户前缀，不重新推导收件人key。UserProfileDataTest 先复现新草稿在旧数值索引中消失（artifacts/profile-message-draft-repro.txt）。

帖子来源私信沿用同一编辑器，首次预填作者用户名、`回复：原标题` 和 `https://linux.do/t/topic/{topicId}/{postNumber}`，不插入全文引用、不自动发送。草稿键使用 `{accountId}_message_{username}~{topicId}~{postNumber}`；波浪号不属于用户名段，避免与公开主页草稿键冲突。草稿索引接受这一后缀，恢复时继续使用原键，不将来源楼层误认为论坛回复目标。预填内容立即保存到本机；已存在的标题、正文和收件人整体优先，不在重新进入时重新拼接或覆盖。菜单的权限与上下文读取由[主题操作](2026-10-09-topic-actions.md)负责。

私信正文消费[统一 Markdown 工具栏、预览与图片上传](2026-10-15-editor-markdown-toolbar.md)，保持原有私信长度规则、草稿隔离及仅确认接收后清理的契约。工具栏操作只修改本机正文，不能复用普通发帖流程触发论坛发布或分类规则查询。

## Alternatives considered

- 在原生表单收集密码：交互可以统一，但需要自行处理 MFA、OAuth 和站点验证变化；采用官网流程。
- 仅凭本地 Cookie 判定登录：速度快，但不能区分服务器已撤销的会话；以 current_user 响应为准。
- 每次未登录都盲目重试或恢复旧 token：可以掩盖短时竞态，但也会重试真实撤销、放大网络请求或重新带回失效凭据；只验证并发到达的新凭据一次，保留真实退出语义。
- 接入 User API Key 作为会话恢复凭据：在站点允许相应权限时，可以在 Cookie 真正失效后换取 OTP，无需重新输入密码；但 FluxDO 记录的 linux.do 权限不支持长期换发，初次授权登录不能替代持续恢复，因此本次不增加 RSA、授权回调和第二类持久凭据。
- 所有发给同一作者的私信共用既有草稿键，可以少一个来源维度，但预填帖子会覆盖或混入未发送的普通私信；帖子来源使用独立键，同一来源重开则恢复已有草稿。

## Consequences

密码输入由官网承载。网络验证仍依赖站点当前规则。网页登录成功后的接口可用性需要真实账号和网络环境验收。

帖子来源草稿比按收件人共用草稿增加本机条目和索引后缀，但可以独立恢复各次讨论的未发送内容；用户仍可从草稿列表删除。只预填链接，发送时的网站权限和长度限制仍以服务端为准。

## Verification

AccountDataTest 在旧版复现缺少 `has_more` 时满 20 条无法继续，修复后读取第 21 条，并验证短页、显式结束和空页。CloudDraftPagingLiveTest 在登录真机只读核对实际接口接受首屏与后续偏移且没有 `has_more`。验收会话无云端草稿，超过 20 条的行为由夹具验证。

单元测试验证 CSRF、失败不重发与响应解析；真机检查登录入口、设置持久化和未登录时的功能引导。测试不向真实社区发帖、点赞或发送私信。

PrivateMessageDraftTest 先复现来源后缀草稿无法进入本机索引（artifacts/post-message-draft-repro.txt），再验证账号、作者、话题和楼层隔离、普通私信兼容、已有编辑优先以及索引恢复，共 6 项通过；UserProfileDataTest 的 11 项兼容回归通过。PostPrivateMessageUiTest 验证首次预填即保存、主帖与回复作者区分、重新进入与按原键恢复、普通私信不被覆盖；夹具拦截器只接受 GET，未点击真实发送。主帖与回复截图为 artifacts/post-private-message-main.png、artifacts/post-private-message-reply.png，中文和楼层链接已检查。

PrivateMessageToolbarUiTest 的 4 项真机用例验证统一工具栏、选区与草稿保存、预览不发送、键盘可达、上传中重定位及失败恢复；PostPrivateMessageUiTest 的 5 项、PrivateMessageReplyUiTest 的 3 项同时回归通过，来源隔离和独立字数规则保持不变。上传请求使用本地拦截器夹具，没有真实发送私信或上传图片；完整证据与限制见[统一工具栏](2026-10-15-editor-markdown-toolbar.md)。
