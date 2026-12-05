# Agent Note: 帖子正文视频播放

Status: implemented

## Problem

正文解析将 video、audio 和 iframe 一律转换为“打开媒体网页”的 Embed，丢失视频封面、播放源和尺寸。段落或剧透内的 video 还会被普通行内内容吞掉。用户话题 3308524 经已登录真机只读核对，主帖实际使用带 poster 的标准 video，source 是 dl.cometix.dev 上的 MP4；无需解析外站页面或打开小程序。

## Decision

标准 video 使用独立的 ArticleBlock.Video，保留 src、source 候选、poster 和有效宽高比例。只接受无凭据 HTTPS 地址，站点相对地址沿用 LinuxDoLink 解析。src 优先，source 按文档顺序去重，排除明确的非视频 MIME；图片 picture/source 解析与视频分离。段落在原位置切分视频并保留前后格式，引用、列表、折叠和剧透保留所属关系。

直链采用 Media3 原生播放器，封面阶段不创建 ExoPlayer、不请求视频。点击后提供播放、暂停、进度拖动和全屏；实际解码尺寸更新显示比例，容器比例限制在 1:2 至 3:1，极端尺寸由播放器等比容纳，避免异常 HTML 产生无界布局。候选源依次回退，保留用户暂停状态；全部失败后显示重试和“打开原链接”。原链接交回既有导航策略，可能进入下载队列，因此不将该按钮误称为网页打开。

全屏复用同一个播放器和播放位置，单独绑定视图，退出后回到正文。进入后台、视频完全滚出裁切区域或重新隐藏剧透时暂停，不在恢复前台时自动播放；离开组合时释放播放器。剧透揭示只显示封面，另有隐藏按钮，不能把播放控件点击解释成重新隐藏剧透。播放器只在实际播放时保持屏幕常亮，音频焦点和耳机拔出由 Media3 处理。

播放器提供必要控件，移除库自带的默认设置入口，避免新增不跟随应用材质的速度、轨道弹窗。后续需要这些选项时应接入应用材质组件。视频全屏及错误遮罩使用普通黑色媒体画布，不额外建立玻璃采样源。

iframe 和 audio 保留原网页入口，官方小程序仍使用现有卡片及运行容器；不把任意 iframe 当作视频文件。签名继续使用普通媒体链接，不为每个用户签名创建播放器。

## Network boundary

AppContainer 的视频 Call.Factory 复用下载 HTTP 客户端的逐跳 Cookie 与响应续期策略，以及现有 DoH、VPN 和请求调度。视频不占用图片加载器的长连接并发额度，禁止 HTTPS 自动降级重定向。Media3 的 Range 和 MIME 处理交由其数据源与提取器完成，发送现有 User-Agent 和站点根 Referer。

articleVideoCalls 在创建播放器时固定账号代际快照；后续范围请求、重试和后备源共用该边界。同账号 Cookie 续期仍读取最新值，账号切换后旧播放器不能把新账号凭据发给站点。下载客户端在每个网络跳转重新判断精确来源，外站不携带社区 Cookie，外站 Set-Cookie 也不写回社区会话。此处不引入第二份持久 CookieJar。

## Existing note audit

- [外链 onebox 预览](2026-10-10-onebox-preview.md)：部分重叠，保留网页及小程序卡片；标准 video 从普通媒体卡片中分离，未取代其他 Embed 决策。
- [数据契约](../architecture/2026-10-07-discourse-data-contract.md)：部分重叠，使用服务端 cooked，不抓取外站页面猜测播放地址。
- [图片 source](../bug-fix/2026-11-07-picture-source-images.md)：部分重叠，视频 source 单独解析，视频封面不进入图片相册。
- [小程序系统媒体会话](2026-11-08-mini-app-system-media-session.md)：独立能力，帖子视频不进入音乐白名单、浮窗或后台媒体服务。

## Alternatives considered

- 对所有视频嵌入 WebView 能复用浏览器解码及站点播放器，但每个楼层需要网页实例与额外生命周期，且直链本身没有必须保留的网页业务；标准 video 采用点击后才创建的原生播放器，iframe 保留网页兼容路径。
- 继续跳转媒体网页能够减少依赖与兼容成本，但用户无法在正文观看，也会丢失封面和播放位置，因此只将原链接保留为失败后的显式操作。
- 复用图片 HTTP 客户端能直接继承路由与认证边界，但长时间读取视频会占用图片加载并发；复用下载客户端的逐跳策略，另建视频路由入口。

## Verification

- ArticleVideoParserTest 的旧实现复现记录为 artifacts/post-video-parser-repro.txt：标准视频占位、段落内视频丢失、剧透内视频丢失三项均先失败。新增 7 项解析测试覆盖真实话题结构、候选优先级、地址与 MIME、非法来源、封面、比例及嵌套归属。
- sourceFallbackCannotUndoAnExplicitPause 在修正前真机失败，记录为 artifacts/post-video-seek-diagnostic-device.txt；后备源现在保留 playWhenReady，不撤销用户暂停。
- 63 项定向 JVM 测试通过，包含视频、正文、引用、折叠、列表、剧透、小程序和 onebox；构建记录为 artifacts/post-video-final-build.txt。既有 NativeDownloadManagerTest 的 5 项逐跳与文件规则回归另行通过。Debug、AndroidTest、Lint 及本地 Sentry 上传边界检查通过，本地没有应用上传插件或注册上传任务。
- RMX2202 / Android 13 的 23 项真机测试通过，记录为 artifacts/post-video-final-device.txt：7 项播放器与剧透测试、5 项小程序卡片、10 项引用及 1 项真实视频播放。播放器验证实际解码、原生进度条触控、暂停、同实例全屏返回、后台与离屏暂停、释放、候选回退、暂停保持、错误重试及剧透开关。移除默认设置入口后，7 项播放器测试再次通过，记录为 artifacts/post-video-controls-final-device.txt；最后的 Debug、AndroidTest 和 Lint 构建记录为 artifacts/post-video-controls-final-build.txt。
- 用户源的真实 MP4 为 1280×720、时长 1188765ms，跳到 5000ms 后全屏返回仍为 5000ms；记录为 artifacts/post-video-playback.json。初次真实源进度验证因等待超时失败，随后相同断言通过，未为此放宽断言；外网缓冲不视为固定启动耗时保证。
- 已查看 artifacts/post-video-live-inline.png、post-video-live-fullscreen-final.png 和 post-video-error.png，实际视频有画面，错误与操作中文可读。保留原签名，以 0.4.0-dev / 4001 覆盖开发版，首次安装时间保持 2026-10-23，未卸载或清除数据。正式版未改动，未发布版本。

## Consequences

新增 Media3 播放及 HTTP、HLS、DASH 模块会增加随包体积。真实网络验收覆盖用户 MP4；HLS、DASH 尚无真实流验收，编解码与外站可用性仍受设备、服务端和网络影响。播放器随正文生命周期释放，不增加后台播放、画中画或跨 Activity 重建续播；全屏不强制改变屏幕方向。原链接入口沿用应用的下载及网页打开策略。
