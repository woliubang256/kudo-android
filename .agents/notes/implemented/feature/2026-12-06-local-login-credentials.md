# Agent Note: 本机记住官网登录账号密码

Status: implemented

## Problem

用户要求由酷DO 本身记住账号密码，不依赖系统密码管理器，减少会话失效后重复输入。网页登录、验证码和二步验证仍需遵循官网流程。

## Decision

账号密码由 App 自己管理，使用[本机加密存储](2026-12-06-local-login-vault.md)写入应用私有目录，退出登录保留，可选择和删除。所有账号字段都在密文内，明文不写日志、Sentry 或 savedInstanceState。LoginScreen 禁用该 WebView 的系统自动填充及层级状态保存，不修改手机系统设置；凭据只留在当前页面内存，不使用 rememberSaveable。

“记住账号密码”由设置的隐私分组提供，默认开启，登录页不放重复开关；这是用户对入口与默认值的明确调整。开关随 AppSettings 在本机保存，关闭后不采集、保存或填充，已有密文保留且仍可单独删除。开启时选中最近成功使用的账号并填入原官网表单，保留用户已输入的内容；手动选择账号才允许覆盖输入。不自动点击登录，不处理验证码、二步验证码、OAuth 或通行密钥。损坏或密钥丢失在账号弹窗中显示错误并保留密文，只有显式确认“清除已保存账号”才清除；普通删除失败不能静默重置存储。

选择和删除界面复用 LiquidModal，跟随三种材质与主题，仅采样不包含自身的原生背景层，不将 WebView 加入高级材质采样。隐私说明明确可选本机记忆、删除和不可恢复边界，原有官网认证、Cookie 与账号隔离继续有效。

## Website bridge contract

LoginCredentialBridge 使用 WebViewCompat 限定来源的 WebMessageListener，仅接受精确 `https://linux.do:443`、无 URL 凭据的主框架，排除 `/apps`。不使用通用 addJavascriptInterface；旧 WebView 不支持消息能力时禁用记忆，原网页登录保留。每个文档有随机 nonce 和递增的登录尝试编号，重复 ready 不重置在途尝试。导航解绑回传通道，不能把密码发送到旧文档；仅保留两秒已知旧文档窗口接收紧随官网成功表单提交发生的认证消息，离开允许来源立即丢弃候选。

网页脚本观察原有 `POST /session` 的 Fetch/XHR 认证身份，返回原 Promise、不重发请求、不重复消费响应。仅在启用记忆且存在成功身份时，读取 Discourse 成功分支填入 `#hidden-login-form` 的 username/password，随后仍调用一次原生 submit。错误密码、未完成二步验证及只有旧会话的页面不能产生有效候选。用户点“完成登录”后，原生 checkSession 核对用户 ID、用户名及十分钟时限，匹配后才保存。不把填写过的密码与任意已登录身份拼接保存。

填充只寻找官网原有 login-account-name / login-account-password 输入框，使用原生 value setter 并派发 input/change，不自动提交。网页对外仅公开 refresh、close 及布尔 isEnabled，不公开保存的凭据。所有 WebView 操作运行于 Main，密文读取和写入运行于 IO；记忆行为始终读取当前设置，异步凭据加载不能重新打开用户已关闭的开关。

## Existing note audit

- [本机加密存储](2026-12-06-local-login-vault.md)：部分重叠，存储格式、随机 IV 与密钥丢失边界由该篇拥有。
- [官网会话与草稿](2026-10-07-account-and-composer.md)：部分重叠，保留官网认证、会话检查及账号代次；可选密码记忆单独记载，不能静默改写旧方案理由。
- [数据契约](../../implemented/architecture/2026-10-07-discourse-data-contract.md)：部分重叠，持久会话仍只有 CookieManager；密码存储不自动恢复 Cookie 或重试写操作。
- [Sentry 用户授权](2026-11-08-opt-in-sentry-reporting.md)：部分重叠，凭据必须继续排除在上报之外。

## Alternatives considered

- 系统自动填充能将密码保存交给成熟密码管理器，但用户明确选择 App 自己管理，因此不接入系统保存提示。
- 仅依靠长久 Cookie 不需要保存密码，但已撤销的会话仍需重新认证，无法满足记忆输入要求。
- 明文偏好存储实现简单，但无法满足本机凭据保护，使用 Keystore 与认证加密，不设明文回退。
- 登录页逐次勾选能在每次认证前提供独立选择，但用户明确要求入口位于设置且默认开启，因此用持久设置控制采集与填充，登录页只保留账号管理。

## Verification

19 项定向 JVM 测试通过：SavedLoginStoreTest 6 项、LoginCredentialPolicyTest 3 项、AccountViewModelTest 4 项、ReportingPrivacyTest 6 项。覆盖认证密文、随机 IV、多账号更新删除、重开恢复、篡改、密钥丢失不重建、写入失败、精确来源与身份策略及原有会话和上报边界。

RMX2202 / Android 13 真机的 25 项定向用例全部通过，记录为 `artifacts/login-memory-settings-final-device.txt`：SavedLoginMemoryUiTest 18 项、LoginWebViewUiTest 4 项、SavedLoginSettingsUiTest 1 项及原有 ReportingUiTest 的 2 项设置回归。覆盖设置默认开启与持久化、登录页无重复开关、关闭后不填充/保存/覆盖旧记录但可删除、关闭时丢弃在途候选、Fetch/XHR 与原请求/表单各执行一次、保存后填充及输入事件、错误认证和未完成二步验证不覆盖、账号身份不匹配、重复握手、多账号选择删除、外站与子框架隔离、显式清除错误恢复、两主题三材质及隐私中文显示。界面截图已检查 `artifacts/login-memory-settings.png`、`artifacts/login-memory-settings-LIGHT-LIQUID.png`、`artifacts/login-memory-DARK-BLUR.png`、`artifacts/login-memory-settings-privacy.png`；隐私截图另在独立用例中重拍，避免前一用例的 Toast 遮挡。

WebView 工作线程访问和损坏记录错误被弹窗遮挡均先复现，再以主线程调度及弹窗内错误展示修复，证据为 `artifacts/login-memory-webview-thread-repro.txt`、`artifacts/login-memory-dialog-error-repro-device.txt`。所有测试使用虚构账号、完整拦截的 HTTPS 夹具、独立偏好与 Keystore alias，不读取真实凭据，不退出真实账号。来源测试采用真实 HTTPS 导航，不能因 loadDataWithBaseURL 的 about:blank 放宽来源守卫。

设置入口调整先以两项真机用例复现旧 UI 不符要求（`artifacts/login-memory-settings-repro-device.txt`），再改为设置默认开启。连续回归的一次运行在测试宿主销毁窗口时遇到 Compose AndroidViewHolder 异常（`artifacts/login-memory-settings-device.txt`）；新增显式移除测试确认原实现已在 WebView 脱离窗口后只销毁一次（`artifacts/login-memory-release-repro-device.txt`），没有据此更改产品销毁逻辑。夹具现先在 @After 移除受测页面、等待释放，再关闭宿主及清除隔离存储，随后整组 25 项通过。

Debug 与 AndroidTest 构建、19 项 JVM 定向回归、lintDebug、verifySentryBuild 通过，日志为 `artifacts/login-memory-settings-build.txt`；最终夹具构建为 `artifacts/login-memory-settings-final-test-build.txt`。构建显式使用 0.4.0-dev / 4001，核对签名后仅覆盖安装，不卸载、不清数据，原首次安装时间保持 2026-10-23；本地未启用 Sentry 上传插件或任务。

## Consequences

会话真正失效后可减少重复输入，认证与验证码仍由官网承载。系统密钥丢失或应用卸载后无法恢复本机密码；损坏记录需要用户显式清除。官网表单、登录响应或成功跳转流程变化可能使记忆失效，需要更新桥与夹具，原网页登录仍可使用。

自动验收使用上游 Discourse 流程及隔离夹具。用户在调整开关入口前，已在开发版使用真实账号登录、完成登录并重新进入登录页，反馈保存和填充正常；未采集、读取或截图其真实密码。设置入口和默认值调整后通过上述夹具验证。二步验证完整成功流程仍需有对应账号的用户手动验收，现有自动测试只验证未完成验证不能覆盖记录。本次验证和安装仅针对开发版，不改变正式发布版本。
