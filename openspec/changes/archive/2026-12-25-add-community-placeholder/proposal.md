# Proposal: add-community-placeholder

> 旅游社区 P1 —— 本期占位页 + 数据表预留，不实现核心逻辑（CRUD/评论/筛选/关系/通知均下期）。

## Why（为什么现在做）

首页的**热帖流**（home spec R4 `hotPosts`）与**只读详情页**（home spec R5 `GET /api/v1/posts/{id}`）已在 `add-home-feed` 就位：`posts` 表（V5）与 12 条 editor Q&A 种子（`db/seed/V6__seed_posts.sql`）已建好。home R5/S5.3 明确写着本端点是"社区 P1 前的临时静态详情页"，并把 `'post'` 类型在 `page_view_stats` 里预留给了社区。

但社区整块仍是空的，三处"不上不下"：

1. **无处承接流量**：AI 问答命中 `off_topic`/解决帖时，`AskPanel` 已渲染一个**置灰**的「Ask a traveler in the community」CTA + "Coming soon" 提示（已打桩），但既没有 `/community` 落地页，也没有 waitlist 可导流——这个占位 CTA 目前是断头提示。
2. **下期会踩线上 ALTER**：草案 §3.4 的 `comments` / `post_tags` 现在不存在。若等下期社区 CRUD 启动再补，就要在已有数据/索引的库上做 `ALTER`（home R4 的 `idx_hot`、`posts` 已上线）。本期一次建好即把下期迁移成本清零（草案 F3 验收点）。
3. **数据表命名/归属易踩坑**：社区帖表就是 home 建的 `posts`，**不是** `articles`（V12 是另一套 admin 文章，V12 注释已论证两者不共表）。提案必须把这层归属钉死，防止下期重复建 `posts` 或错改 `articles`。

因此本期以最小代价收口"占位层"：交付 `/community` 落地页 + waitlist 收集，把 `comments`/`post_tags` 建好，并把已存在的热帖流/详情页/转帖按钮接成一条完整只读链路。

## What Changes（改什么）

- **新增 `/community` 落地页**：Coming soon 说明 + waitlist 邮箱收集表单（移动优先，en/zh 双语）。
- **新增 `community_waitlist` 表 + 公开端点 `POST /api/v1/community/waitlist`**：`email` 唯一索引去重；重复提交幂等返回，不报错。
- **新建 `comments`、`post_tags` 两张表**（本期无读写方，仅建结构）：使下期 CRUD/评论直接可用，`posts` 无需 `ALTER`（对应草案 F3）。
- **接线既有只读链路（无新逻辑，仅打通）**：首页热帖榜 → `/posts/{id}` 只读详情（两者已由 home 交付）；`AskPanel` 置灰 CTA 的提示口径指向 `/community`。
- **埋点新增** `community_waitlist_join`（A5，`域_动作` 命名）。

## 非目标（本期刻意不做）

- 帖子发布/编辑/删除（CRUD 全套）、评论与回复、城市标签筛选交互、私信/关注/举报、推荐算法与排序调优、通知（站内信/邮件/推送）。
- **不接管也不下线 home R5**：本期把 `GET /api/v1/posts/{id}` 当作种子帖只读详情的既有数据源**复用**。R5/S5.3 期望"社区接管后下线本端点"——本期是占位、不含帖子接口，R5 下线延后至下期"社区 CRUD" change（届时以 MODIFIED/REMOVED 处理）。
- **不提供 `/community/{post_id}` 路由**：种子帖只读详情复用现有 `frontend/src/app/posts/[id]/`（同义双详情页会二义且重复防探测逻辑）。草案 F2 写的 `/community/{post_id}` 落地为 `/posts/{id}`。
- **不接内容审核链路**：本期无"公开展示或 AI 生成"的 UGC 写入——waitlist 仅收私有邮箱、`comments`/`post_tags` 本期无写入方。按 A4 规则在此显式声明：审核随下期真正写入公开 UGC 的 change 落地。

## 影响面

- **受影响 specs/capability**：全新 capability `specs/community`（本 delta 全为 ADDED）。`specs/home` **不改**——R4/R5 保持现状，社区仅引用其端点与 `posts` 表。`error-codes.md` 无新增码（邮箱格式失败复用 `VALIDATION_FAILED`；详情复用 `POST_NOT_FOUND`）。
- **受影响代码/系统**：
  - 迁移 `V13__community.sql`：建 `community_waitlist` + `comments` + `post_tags`（复用既有 `posts`/`tags`/`users`，不动老表）。
  - 后端新模块 `community/`：Controller + Service + `WaitlistEntity`（`ddl-auto=update` 下实体须与 V13 逐列 `columnDefinition` 对齐，沿用 `PostEntity` 教训）；`SecurityConfig` 放行 `POST /api/v1/community/waitlist` 为公开。
  - 前端：`/community` 页 + `app/api/bff/community/waitlist/` BFF 转发路由（写请求挂 `x-bff-client`）；`AskPanel` 文案接线；`TRACK_EVENTS` 白名单加 `community_waitlist_join`；`copy/{en,zh}` 加 `community.*`。
  - 登记：`docs/tracking-events.md`（若尚未建则随本 change 建）。
- **风险与回滚**：纯增量——V13 三表无被外部反向依赖，回滚即 `DROP` 三表 + 删迁移文件（dev 走 Flyway clean 重跑，test profile 钉 `ddl-auto=none` 由迁移确定性重建）。waitlist 去重靠 DB 唯一索引兜并发（应用层"先查后插"仅作快路径）。公开 POST 需限流防灌（沿用 guides/home 公开写桶量级）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-25 指令「提交并实现，已实现的功能无需重复实现」——复用面不重建即本次范围裁决）
