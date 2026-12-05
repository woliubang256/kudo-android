# Agent Note: 本机登录凭据加密存储

Status: implemented

## Problem

用户选择 App 自己记住账号密码，需要独立于 Cookie 的本机存储，并且不能将密码、登录名或可解密密钥作为明文偏好持久化。

## Decision

SavedLoginStore 由应用容器单例持有，保存最多 32 个账号及其最后成功使用顺序。账号身份按官网用户 ID 隔离；用户名、登录标识和密码都在同一 AES-256-GCM 密文内，不将账号名称作为明文索引。密钥由 Android Keystore 生成和保管，使用每次随机 IV、128 位认证标签及固定版本 AAD。偏好值格式为 `1.<base64 IV>.<base64 ciphertext>`，被加密 JSON 自身也有版本号。

读取已有数据只查询现有密钥，不生成替代密钥；篡改、异常格式、重复身份或密钥丢失均报通用错误且不修改旧数据。读取异常通过 SavedLoginFailure.unreadable 通知界面提供显式清除入口，普通写入失败不能被当作损坏而自动清除。更新先完整解密旧数据，再原子提交新密文；写入失败保留旧记录。显式清除允许在无法解密时丢弃密文，普通退出登录不调用此操作。应用原有禁用备份与私有目录策略继续有效，不增加导出或同步。

凭据对象的 toString 固定脱敏，不携带原始异常和密文内容到错误提示；编解码临时字节数组使用后清零，JVM 字符串和官网输入框仍只作为运行时数据。具体网页采集与填充由[官网登录记忆](2026-12-06-local-login-credentials.md)约束，本存储不验证密码、不创建 Cookie，也不自动登录。

## Existing note audit

- [官网登录记忆](2026-12-06-local-login-credentials.md)：部分重叠，负责设置开关、官网桥、认证成功核对及材质界面，本篇只拥有加密与落盘格式。
- [官网会话](2026-10-07-account-and-composer.md)：部分重叠，Cookie 和草稿的退出清理保持原契约，密码是受设置开关控制的独立存储。
- [错误上报](2026-11-08-opt-in-sentry-reporting.md)：部分重叠，不将凭据对象或密码加入事件。

## Alternatives considered

- 系统密码管理器可复用成熟的密码管理和同步，但用户明确要求由 App 保存及填充，因此只使用 Keystore 加密能力，不使用系统自动填充服务。
- 一个账号一个密文便于独立损坏恢复，但会额外产生明文索引与删除事务；账号数量有限，采用完整认证密文，单次提交保持索引与密码一致。
- 明文偏好能减少代码，却不能满足可选密码记忆的本机保护边界；不提供明文回退。

## Verification

SavedLoginStoreTest 的 6 项用例使用 JVM 真实 AES-GCM 与隔离内存存储，验证密文不含字段、重开恢复、随机 IV、多账号更新删除与顺序、密文篡改、不同密钥、密钥丢失不重建、异常格式、读取异常标志及写入失败保留旧记录。初始运行记录为 artifacts/saved-login-store-tests.txt，最终定向回归为 artifacts/login-memory-settings-build.txt。Android Keystore 真机保存、重开读取与显式清除已随[官网登录记忆](2026-12-06-local-login-credentials.md)在隔离夹具中通过。

## Consequences

卸载应用、清除应用数据或丢失 Keystore 密钥后不能恢复密码。整个密文损坏时需要用户显式清除并重新记忆；不静默覆盖损坏数据。存储与网页登录分离，身份认证是否成功由关联笔记中的官网桥和原生会话复核负责。
