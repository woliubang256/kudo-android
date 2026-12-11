# Agent Note: 二级页面转场改为水平覆盖以适配可预测式返回

Status: implemented

## Problem

NavHost 全局与话题详情的进入/返回转场都是淡入淡出加轻微缩放。系统可预测式返回在手势拖动时期望当前页面跟手右移并露出下层页面，纯淡出没有位移，返回观感与手势不一致。

## Decision

NavHost 四类转场统一为水平滑动叠加轻量淡变：进入时新页从右侧全宽滑入，旧页左移四分之一形成视差；返回时当前页向右全宽滑出，下层页从左侧四分之一归位。动画时长统一 300ms，淡变 180-220ms，由 navigation-compose 2.9.7 把手势进度映射到 slide 位移。

话题详情入口的非一镜到底分支同步改为水平滑动；`hasTopicTransition()` 为真的 enter/popExit 继续返回 `None`，自研一镜到底与 OPPO 无缝动画逻辑不变。话题列表的 SourceEntry 配对判定也不改。

## Existing note audit

检索转场、水平滑动与可预测式返回：[话题容器转场](../../implemented/feature/2026-10-19-topic-container-transition.md)只约束一镜到底的容器与来源注册，本篇改的是无来源时的 NavHost 与详情兜底动画，保留其决定；[话题卡片内容连续性](../../implemented/bug-fix/2026-10-20-topic-card-content-continuity.md)与[图库返回过渡](../../implemented/feature/2026-11-08-library-gallery-transitions.md)涉及共享元素和图库缩放，不受全局转场影响。无过时提案需归档。

## Alternatives considered

- 保留淡入淡出，仅缩短时长：改动最小，但返回手势仍无跟手位移，不能解决核心问题。
- 全面多 Activity 重构以接入厂商无缝动画：改动与回归面过大，用户明确要求一镜到底保持现状。
- 只改返回转场、保留进入淡入：进入与返回方向语言不一致，页面堆叠缺少空间层次。

## Consequences

一镜到底与无来源转场的视觉语言不同，但符合用户保持无缝动画现状的要求。300ms 相比原 220ms 略长，真机手感仍需确认；分屏或宽屏下位移按实际容器宽度计算。本机缺少 JDK 17 与 Android SDK，未执行编译和真机回归。

## Testing

待执行：真机验证普通二级页面进入、系统返回手势跟手、一镜到底话题打开与返回、快速连续跳转、手势中途取消、浅深色与普通/完整液态玻璃、分屏与平板宽度。
