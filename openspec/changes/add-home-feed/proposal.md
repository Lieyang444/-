# Proposal: add-home-feed（首页/发现，MVP §1）

## Why

首页是全站流量入口与分发枢纽：一屏把"该看什么（编辑推荐+热度榜）、别人正在问什么（热帖）、
卡住了去哪（AI CTA+场景卡）"讲完，并承担 AI 助手拉新（北极星流量的上游）。它是不被任何
模块依赖的聚合读模块（MVP §7），可最后联调，但其缓存与降级策略必须先在契约上定死，
否则首页一次依赖抖动就会放大成全站白屏。

## What Changes

- **公开聚合读**（游客可匿名）：`GET /api/v1/home/sections` 单端点返回四区块
  （editorPicks / hotAttractions / hotPosts / sceneEntries），为 SSR 一次往返设计；
  **分区块独立缓存 + 故障隔离**（单区块数据故障 → 该区块 `null`，不 500 整页）。
- **热门景点榜**：`page_view_stats`（guides 建表，本 change 只读）近 7 天 SUM(pv) Top10，
  应用层缓存 3600s + single-flight serve-stale（F2"每小时刷新，不实时查"落地）。
- **编辑推荐位**：`recommend_slots` 建表归本 change；admin 端 `PATCH /admin/recommend-slots`
  **整组替换**（单资源 upsert，遵守禁 PUT 公约），≤6、目标必须 published、operator 门。
- **热帖流 + 只读详情**：`posts` 最小建表 + 运营种子 Q&A；`GET /posts/{id}` 只读详情
  （P1 前静态详情页数据源）。
- **前端**：`/` Next SSR + ISR 60s、PWA 首屏；CTA（`/ask`，未登录先登录浮层）与 6 场景卡
  入口（`/cards/{slug}`）路由契约；埋点 `home_section_view`/`home_cta_click`。

## 影响面

- **`posts` 建表提前（偏差声明二）**：MVP §7 图中 posts 建表属"社区占位"工作，但热帖流
  （P0 F3）没有它不成立——与 `page_view_stats`（guides 先例）同法提前到本 change，
  只建读路径最小列集；社区 P1 change 接管扩展（评论/UGC 写路径/authorType=user 启用）。
  `replyCount` 本期为种子导入静态值（评论数是 P1 的事），口径在此声明。
- `recommend_slots`、`posts` 迁移 `V5__home.sql`（号位顺延裁决：V4 已被
  `db/seed/V4__seed_content.sql` 占用——main profile `locations: db/migration,db/seed` 共享
  Flyway 版本空间；与 guides V2→V3 同判例）；种子热帖另置 `db/seed/V6__seed_posts.sql`
  （dev 库专属通道，test profile 钉回仅 migration，接口测试自种）；
  `page_view_stats`/`scene_cards`/`attractions` 只读不建。
- 错误码新增：`POST_NOT_FOUND`（防探测同形状 404）；复用 `RATE_LIMITED/VALIDATION_FAILED/
  UNKNOWN_FIELD/FORBIDDEN`。
- A5 埋点新增：`home_section_view`（区块曝光，每页每区块一次）、`home_cta_click`
  （`{ctaType: hero|scene, scenarioTag?, targetSlug?}`）。
- 性能契约：移动端 4G LCP ≤ 2.5s（Lighthouse 预设实测）；`/home/sections` P95 ≤ 300ms
  （MVP 全局行）且底层聚合 SQL 执行频率 ≤1 次/小时/区块（查询计数器断言）。

## 非目标

个性化推荐/协同过滤、搜索联想与全局搜索、信息流无限下拉与分页（固定 Top N）、
Push/邮件推送、多语言内容版本、帖子评论与 UGC 写路径（社区 P1）、A/B 实验框架。

## 批准

- [x] 用户已批准进入实施（2026-12-24）
