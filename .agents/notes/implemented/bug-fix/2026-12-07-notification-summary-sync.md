# Agent Note: 实时通知使用摘要触发列表同步

Status: implemented

## Problem

新版 Discourse 的 `/notification/{userId}` 推送仅带通知摘要，移除了用于本地插入和逐条标读的 `last_notification` 与 `recent`。酷DO 能更新计数，但已加载列表不能跟进通知和网页端已读状态。[上游变更](https://github.com/discourse/discourse/commit/eed278d39017b50871d1b307cfb6c57a8796d774)

## Decision

保留旧版含 `last_notification` 或 `recent` 的推送。新版通知摘要以未见数、最后已见 ID、各类型真实未读数比较变化。读取普通通知页也会触发推送，通过摘要去重避免请求回环。不同摘要、独立的新论坛提醒或非首次重连在 350 毫秒窗口内合并，随后沿服务端游标重查已加载的页数。没有打开过通知列表时只处理角标和提醒。分页和同步共用同一个请求入口，只有当前账号的完整结果才能更新列表，失败时保留已显示的数据，已读版本保护也继续生效。

新版角标是未见数，网站打开菜单后可能为零而单条仍未读。只有分组明确表明真实未读数为零才清空全部系统论坛提醒，普通列表读取只清除页内确认已读的项。重新读取列表不构造新系统提醒，独立提醒频道继续负责投递。

## Related decisions

[通知传输](../architecture/2026-10-10-notification-stream.md)和[运行通知](../feature/2026-10-10-runtime-local-notifications.md)保留长轮询、提醒去重和账号作用域。[通知游标](2026-12-07-notification-cursor.md)保留普通接口路径与分页约定。

## Alternatives considered

- 每一条推送都读列表可覆盖最多事件，但服务器在普通列表读取后也推送摘要，会反复触发同一请求。
- 仅比较角标数字实现最简单，但网站打开通知菜单后，角标为零时仍可能有未读项。加入已见 ID 和真实未读分组才能识别这类变化。

## Verification

`summaryOnlyPushSyncsLoadedPagesAndIgnoresIdenticalReadEchoes` 在旧代码复现只更新计数。修复后的夹具验证原生页未加载时没有额外列表读取、两页更新、第二页网页标读同步、角标清零不误清提醒、同摘要回包不重复请求，以及读取不投递新提醒。

RMX2202 真机用已登录开发版确认收到新版摘要，包含已见 ID 与未读分组。消息首屏 30 条，刷新成功，沿游标翻页后累计 60 条。线上探针只读列表与推送，网页端标读状态变更使用夹具触发。

## Consequences

同步成本随用户已加载的页数增加。摘要无法描述从各字段看来完全相同的变化，这类变化可由独立提醒、重连或手动刷新补齐。
