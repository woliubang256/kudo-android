# Agent Note: 通知列表改用服务端分页游标

Status: implemented

## Problem

酷DO 0.4.1 的通知首屏发送 `/notifications?offset=0&limit=30`。Discourse 在 2026-12-04 改成游标分页后拒绝 `offset`，导致已登录用户的消息页也无法加载。[上游变更](https://github.com/discourse/discourse/commit/60dd0764641edc3646362540da8752d797da8d80)

## Decision

首屏和刷新请求 `GET /notifications?limit=30`。继续加载和系统通知的目标查找使用响应中的 `load_more_notifications`。读取新接口时以该链接为准，允许空页继续，满页也可以结束。只接受社区同源通知端点，丢弃跳回首屏、重复当前页及 `recent` 链接。兼容旧接口明确返回的 `offset` 链接，按旧响应提供的总数结束，客户端不生成页码。失败时重试原先的请求类型，既有通知分组共享同一分页结果。

## Related decisions

[个人中心与消息分组](../feature/2026-10-10-member-account-dashboard.md)保留现有类别和显示逻辑。[通知传输](../architecture/2026-10-10-notification-stream.md)仍负责实时消息和未读状态，列表读取继续采用普通通知接口。

## Alternatives considered

- 只去掉首屏的 `offset` 可以先恢复加载。旧页长判断仍会漏掉带下一页链接的短页，也可能在末页合成非法请求，因此一同移除。
- 由最后一条通知推算时间和 ID 可以减少对响应链接字段的依赖。服务端可能隐藏当前页部分记录，采用它提供的位置才能翻过不可见内容。

## Verification

旧版两项回归分别复现带 `offset` 的首屏返回 HTTP 400、空页丢失服务端游标。修复后 30 项 JVM 定向测试通过，覆盖空页继续、满页结束、旧链接兼容、无效链接、按原请求重试及账号切换。Debug、AndroidTest 构建和 Lint 通过，消息与访客界面的 11 项真机回归通过。

RMX2202 上以同签名的 `0.4.0-dev / 4001` 覆盖安装，保留原会话。启用 `notificationCursorLive` 后，NotificationCursorLiveProbeTest 使用已登录会话验证首屏 30 条、点击刷新及翻页后 60 条，只记录数量且不触发标读。

## Consequences

消息列表恢复适配新接口。未来接口如改变下一页链接形态，需以实际协议和测试更新解析，不能从可见记录数推导是否还有历史通知。
