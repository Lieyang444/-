# Proposal: add-attraction-guides（景点攻略 + 场景卡 + RAG 索引，MVP §2/§6.2）

## Why

攻略与场景卡是 AI 助手 RAG 的**唯一语料来源**（MVP：两者未入库前 F3 验收不成立），
也是首页榜单的内容源与 SEO 主战场；场景卡 20–30 张必须与后端骨架并行生产，数据模型与
admin 管道必须先把住"可发布"的质量闸门（来源链接 + 最后验证日期）。

## What Changes

- **公开读**（游客可匿名，RSC/ISR 渲染）：攻略列表（城市+标签筛选、游标分页）、攻略详情四区块
  （基础信息/正文/Before You Go/实用信息卡）、场景卡详情、`stale`（>90 天未验证）服务端判定。
- **运营写**（operator 角色）：cities/tags/attractions/guides/scene_cards 的 admin CRUD 与
  状态机（draft→published→offline，允许重上架）、**发布闸门**（正文非空 + 来源链接 ≥1 +
  lastVerifiedAt ≤ 今天）、发布快照日志 `guide_revision_log`。
- **RAG 索引管道**：发布/内容更新 → outbox → 异步消费者切块（~800 码点/重叠 100）→ embedding →
  按文档原子换版写入向量表；下线 → 同步移除向量。表 `doc_embeddings` 归 add-ai-assistant 定义。
- **PV 记录**：详情浏览异步写 `page_view_stats`（visitor 日去重）——榜单唯一数据源。
- **前端**：`/attractions/[slug]`、`/attractions`（筛选列表）、`/cards/[slug]`（SSR+ISR 60s）、
  极简 `/admin` 表单页（operator 门内）。

## 影响面

- **operator 判定（裁决记录）**：MVP 单人运营，不引入 users.role 迁移——admin 端点校验
  JWT `sub ∈ ADMIN_USER_IDS`（env 白名单）；正式 admin 角色体系出现时再开 change 落 DB。
  非 operator → 403 `FORBIDDEN`（架构 §3.2 允许的唯一 403 场景）。
- `page_view_stats` 建表提前到本 change（首个写入者建表），add-home-feed 只读——
  与 MVP §1.4 归属的偏差在此声明。
- `cities`/`tags` 表在本 change 建（account spec 的 cityCode FK 依赖就此闭环）。
- 错误码新增：`ATTRACTION_NOT_FOUND / CARD_NOT_FOUND / TAG_UNKNOWN / PUBLISH_GATE_FAILED /
  GUIDE_STATE_CONFLICT / SLUG_TAKEN / INVALID_GEO`。
- A4 审核范围声明：内容全部官方生产（operator 即人工审核），本期不接 UGC 审核接口；
  发布闸门承担事实审核职责（sourceLinks 强制）。
- A5 埋点新增：`guide_view`、`card_view`、`guide_filter_search`（MVP §7 对齐）。
- A6：lat/lng `DECIMAL(9,6)` WGS84，仅存储与传参；地图入口=复制地址 + 高德网页版外链。

## 非目标

UGC 投稿、内嵌地图、评分/评论、攻略版本回滚 UI（仅日志表）、POI 爬虫/自动同步、
场景卡多语言版本、过期自动下架（仅 stale 提示条）、admin 富文本编辑器（textarea + Markdown 即可）。

## 批准

- [x] 用户已批准进入实施（2026-12-24）
