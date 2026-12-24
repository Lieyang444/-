# WanderChina MVP 模块规格说明（Dev Spec）

**文档日期：** 2026-12-13
**上游依据：** 《外国游客来华旅游平台调研报告》→《产品大纲-MVP》
**技术栈：** Next.js（前端，SSR + PWA）+ Spring Boot（API）+ MySQL（存储）+ Spring AI（RAG 问答）
**资源约束：** 3 周 / 1 人 + AI 协作
**本期 P0 模块：** ① 首页/发现 ② 景点攻略 ③ AI 助手 ④ 账户与档案（横切地基）
**P1/P2 占位模块：** ⑤ 旅游社区（P1）⑥ 行程规划（P2）——仅占位页面 +  waitlist 邮箱收集，不实现核心逻辑

> **与上一版大纲的差异说明（必读）：** 本版按最新决议将产品形态从"纯应急工具"调整为"内容 + AI 的 tourism 平台"，模块重排为 6 个。上一版中的"行前开通向导"降级并入**景点攻略**（每个景点详情页的 Before You Go 区块）与**AI 助手**（开通类问答场景卡），不再独立成模块；"人工兜底"本期不做。原"30 秒可执行答案"仍是 AI 助手的输出标准，予以保留。

---

## 0. 全局约定（所有模块共用）

| 约定 | 内容 |
|---|---|
| 语言 | UI 与内容默认英文；用户可见辅助文案 zh 双语；接口不做 i18n 框架，前端字典文件即可 |
| 端形态 | 移动优先响应式 Web（PWA），不做原生 App |
| 鉴权 | 邮箱 + 密码注册登录（Spring Security + JWT）；游客可浏览内容，**提问/发帖需登录** |
| 内容审核 | UGC（帖子/评论）与 AI 输出统一过内容安全接口（阿里云/腾讯云天盾类），命中即拦并提示——上线前一票否决项 |
| 埋点 | 全站事件统一走 `track(event, props)`，核心事件在 §7 定义 |
| 坐标 | 经纬度仅存储与前端传参，地图渲染用 iframe 嵌入高德/腾讯网页版（规避自建地图资质），**本期不自绘地图** |

---

## 1. 模块一：首页/发现（P0）

**一句话定位：** 把"该看什么景点、别人正在问什么"用编辑推荐 + 热度榜一屏呈现，替代外国游客在小红书上翻 200 条中文笔记的搜索成本。

### 1.1 模块边界

**In Scope（4 项）：**
1. **编辑推荐位**（Editor's Picks）：运营在后台勾选 3–6 个攻略置顶，首页 Banner 展示（无算法，纯人工排序）。
2. **热门景点榜**：按近 7 天攻略浏览量倒序，取 Top 10 列表。
3. **热门问题/帖子流**：社区热帖（本期为运营预置 Q&A 内容）按回复数倒序，Top 10。
4. **AI 助手入口 + 场景卡快捷入口**：首屏固定 CTA（"Stuck in China? Ask now"）跳 AI 对话页；下方 6 个高频场景入口（支付/地铁/预约/医院/退税/点餐）跳对应场景卡。

**Out of Scope：**
- 个性化推荐算法（无用户画像、无协同过滤）
- 搜索联想 / 自动补全（全局搜索框只支持精确关键词 LIKE 查询）
- 信息流无限下拉与分页排序策略（每榜固定 Top N）
- Push / 邮件推送
- 多语言内容版本切换

### 1.2 核心用户故事

1. As a **首次来华的自由行游客**, I want to see a curated list of must-see attractions with honest English guides, so that I can decide where to go without reading Chinese posts.
2. As a **刚落地卡住的游客**, I want a one-tap AI assistant entry on the first screen, so that I don't have to navigate menus while standing in a queue.
3. As a **行前做功课的游客**, I want to browse what other travelers are currently asking, so that I can anticipate problems before they happen.

### 1.3 验收标准

| # | 对应功能 | 验收 |
|---|---|---|
| F1 | 编辑推荐 | WHEN 运营在 admin 接口设置 `recommended=1` 的攻略 THEN 首页 Banner 区按运营指定顺序展示 ≤6 张卡 AND 无推荐位数据时该区块整体隐藏（不显示空态） |
| F2 | 热门景点榜 | WHEN 用户打开首页 THEN 展示近 7 天 PV 倒序 Top10 景点 AND 榜单数据每小时缓存刷新（Redis/本地缓存），不每次实时查 |
| F3 | 热门帖子流 | WHEN 首页加载 THEN 按 `回复数 DESC, 发布时间 DESC` 取 ≤10 条帖子 AND 点击跳帖子详情（P1 前为静态详情页） |
| F4 | AI 入口 | WHEN 用户点击首屏 CTA 或任一场景卡入口 THEN 分别跳 `/ask` 对话页（未登录先走登录浮层）与 `/cards/{slug}` AND CTA 曝光与点击事件上报 |
| 全局 | 性能 | WHEN 移动端 4G 网络打开首页 THEN 首屏 LCP ≤ 2.5s，榜单接口 P95 ≤ 300ms |

### 1.4 数据模型概要

本模块**无自有核心实体**，为聚合读模块：

- 读 `attractions`（join `attraction_guides` 取缩略信息）、`posts`、`scene_cards`
- 新增统计表：
  - `page_view_stats`：`id, target_type(attraction|guide|post), target_id, date, pv`——按天聚合，榜单唯一数据源
  - `recommend_slots`：`id, target_type(guide|card), target_id, sort_order, active`——编辑推荐位

关系：`recommend_slots → attractions/posts` 多态引用（type + id）。

### 1.5 依赖

- **只读依赖**：景点攻略（榜单内容）、旅游社区（帖子流，本期为运营预置数据）、AI 助手（仅路由跳转）。
- 数据流：各模块写 `page_view_stats` → 首页定时聚合读取。**首页不被任何模块依赖**，可最后联调。

---

## 2. 模块二：景点攻略（P0）

**一句话定位：** 每篇攻略 =「一个外国游客视角的、带最后验证日期的可执行说明书」，含预约/购票/证件要求（Before You Go），是 AI 助手 RAG 的核心语料来源。

### 2.1 模块边界

**In Scope（5 项）：**
1. **景点详情页**：基础信息（英文名/地址/坐标/开放时间/票价）+ 图文攻略正文（Markdown 渲染）。
2. **Before You Go 区块**：结构化字段——是否需要线上预约、外国护照可否直接刷证、所需证件、支付方式提示、AI 生成的行前 checklist（运营确认后可发布）。
3. **城市与标签浏览**：按城市（预置 8–10 个：北京/上海/西安/成都/重庆/杭州/广州/深圳…）+ 标签（历史/自然/美食/亲子…）筛选攻略列表。
4. **实用信息卡**：交通到达方式（地铁线/站名英文）、开放时间表格、票价表——纯结构化文本，不接外部 API。
5. **内容管理**：运营后台新建/编辑/发布/下线攻略；每篇强制带 `last_verified_at` 字段与来源链接。

**Out of Scope：**
- UGC 投稿攻略（本期内容全部官方生产，约 30–50 篇种子内容）
- 攻略内嵌地图（仅"复制地址 + 打开高德网页版"外链）
- 评分、评论（评论归社区模块，本期占位）
- 攻略版本历史与协同编辑
- POI 数据自动同步/爬虫抓取（种子内容人工整理入库）

### 2.2 核心用户故事

1. As a **计划参观故宫的游客**, I want to know in one page whether my passport works for entry booking and exactly how to book the foreigner channel, so that I don't waste the queue.
2. As a **做三日行程功课的游客**, I want to filter guides by city and interest, so that I can shortlist attractions matching my days.
3. As a **运营者（本人）**, I want to publish a guide with a "last verified" date and source links, so that content staleness is visible and fixable.

### 2.3 验收标准

| # | 对应功能 | 验收 |
|---|---|---|
| F1 | 详情页 | WHEN 访问 `/attractions/{slug}` THEN 返回 200 且渲染基础信息 + 正文 + Before You Go + 实用信息四区块 AND slug 不存在返回 404 页 AND PV 事件写入 `page_view_stats` |
| F2 | Before You Go | WHEN 攻略 `requires_booking=1` THEN 区块显著展示预约渠道（官网/小程序名 + 英文步骤）AND `last_verified_at` 距今 >90 天时详情页展示 "This info may be outdated" 提示条 |
| F3 | 城市/标签浏览 | WHEN 访问 `/attractions?city=beijing&tag=history` THEN 返回该城市该标签下 `status=published` 攻略的分页列表（默认 20/页）AND 空结果展示引导去 AI 提问的空态 |
| F4 | 实用信息卡 | WHEN 详情页渲染 THEN 交通/时间/票价按结构化表格展示 AND 数据来自攻略表结构化字段而非正文解析 |
| F5 | 内容管理 | WHEN 运营在 admin 保存草稿并点击发布 THEN 状态 `draft→published` 且前台 ≤1 分钟内可见 AND 发布时 `last_verified_at` 默认置为当天 AND 缺失来源链接时发布按钮禁用 |
| 全局 | RAG 一致性 | WHEN 攻略发布/更新 THEN 触发该攻略文本重新向量化入库 AND 攻略下线 THEN 对应向量记录同步移除 |

### 2.4 数据模型概要

核心实体：

- `attractions`：`id, name_en, name_zh, city_code, slug, address_en, lat, lng, open_hours(json), ticket_price_note, cover_url, status, created_at`
- `attraction_guides`：`id, attraction_id(FK), body_md, requires_booking(bool), passport_channel_note(text), docs_required(json), payment_note, checklist(json), source_links(json), last_verified_at, status(draft|published|offline), published_at`
- `tags`：`id, name, slug`；`attraction_tags`：`attraction_id, tag_id`
- `cities`：`code(如 CN-BJ), name_en, name_zh, active`

关系：`cities 1─N attractions 1─1 guides`；`attractions N─M tags`。一个景点本期只保留一份生效攻略（1:1），历史版本进 `guide_revision_log`（仅日志表，不做回滚 UI）。

### 2.5 依赖

- **被依赖（上游）**：AI 助手（RAG 语料）、首页（榜单/推荐）。
- **依赖（下游）**：无运行时依赖；向量化管道单向写向量库（向量表与 MySQL 同库或 Milvus/pgvector 二选一，3 周工期建议 **MySQL 8.4 原生 VECTOR + Spring AI VectorStore 适配**，不引新中间件）。
- 数据流：admin 发布 → 正文切块 embedding → 向量记录（`source_type=guide, source_id`）→ AI 助手检索引用。

---

## 3. 模块三：旅游社区（P1——本期占位页，不实现核心逻辑）

**一句话定位：** 城市标签化的 Q&A 帖子流；本期仅交付占位页与数据表设计，为下期留出结构，同时支撑首页热帖榜的运营预置内容。

### 3.1 模块边界（按本期实际交付口径）

**In Scope（本期实际做，3 项）：**
1. **占位页** `/community`：展示"Coming soon" + waitlist 邮箱收集表单（落库即可）。
2. **数据表建表**：`posts / comments / post_tags` 按 §3.4 设计一次建好（避免下期迁移）。
3. **运营预置帖**：后台 SQL/脚本导入 10–20 条 Q&A 种子帖，供首页热帖榜渲染（只读展示详情页）。

**Out of Scope（下期核心逻辑，明确本期不做）：**
- 用户端发帖/编辑/删除帖（CRUD 全套）
- 评论与回复
- 城市标签筛选交互
- 私信、关注关系、举报体系
- 推荐算法、排序策略调优
- 通知（站内信/邮件/推送）

### 3.2 核心用户故事（下期口径，供验收对齐）

1. As a **遇到冷门问题的游客**, I want to post my question tagged with city and scenario, so that travelers who solved it can answer me.
2. As a **热心老游客**, I want to answer questions with a "verified" flag, so that my answer gets trust metadata others can rely on.

### 3.3 验收标准（本期仅占位部分）

| # | 验收 |
|---|---|
| F1 | WHEN 访问 `/community` THEN 渲染占位页与邮箱表单 AND 提交邮箱写入 `community_waitlist` 且去重（唯一索引） |
| F2 | WHEN 首页读取热帖接口 THEN 返回种子帖数据（结构即 §3.4 posts 表）AND 访问 `/community/{post_id}` 可查看种子帖只读详情 |
| F3 | WHEN 下期开发启动 THEN posts/comments 表结构无需 ALTER 即可支撑 CRUD+评论（以 §3.4 为准） |

### 3.4 数据模型概要（本期建表，下期使用）

- `posts`：`id, user_id(FK), title, body_md, city_code, card_id(FK nullable,关联场景卡), author_type(user|editor), status(open|resolved|offline), created_at`
- `comments`：`id, post_id(FK), user_id(FK), body, verified(bool 标记"此答案已被楼主确认"), created_at`
- `post_tags`：`post_id, tag_id`
- `community_waitlist`：`id, email(unique), created_at`

关系：`users 1─N posts 1─N comments`；`posts N─M tags`；`posts N─1 scene_cards（可空）`。

### 3.5 依赖

- **被依赖**：首页（读热帖榜）。
- **依赖**：账户模块（user_id 外键）、景点模块（cities/tags 复用）。
- 数据流（下期）：AI 解决帖 →「一键转帖」→ posts（带 card_id 回链），本期仅在 AI 助手侧预留该跳转按钮（置灰 + waitlist 提示）。

---

## 4. 模块四：AI 助手（P0）

**一句话定位：** 基于自有攻略/场景卡语料的 RAG 问答——只回答"中国旅行怎么办"，答案必须带规则依据、分步操作和出处引用；**不是通用聊天机器人，不调用任何外部实时 API**。

### 4.1 模块边界

**In Scope（5 项）：**
1. **多轮英文对话**：文字输入，会话内上下文记忆（会话窗口截断策略见 §4.5），流式输出（SSE）。
2. **拍照理解**：上传 1 张图片（菜单/报错页/预约页），多模态模型转文字描述后走同一问答链路。
3. **RAG 检索问答**：对 `attraction_guides` + `scene_cards` 语料检索（Top-K=5，相似度阈值 0.5），命中则答案末尾附引用卡（可点击跳原文）；**答案格式强制三段：定性 → 依据（含出处）→ 分步操作**。
4. **离线兜底策略**：检索无命中或低置信时，明确告知"I'm not sure"，禁止编造，并给出最近似场景卡 + 引导去社区提问（跳占位页）。
5. **反馈闭环**：每条答案带 [Solved] / [Not solved]；点 Not solved 需选原因（信息错/看不懂/没解决），落库供 Prompt/补卡迭代。

**Out of Scope：**
- 通用闲聊、写作、翻译等越界请求（Prompt 层拒答 + 引导回旅行话题）
- 外部 API 调用（实时天气/车次/余票/汇率/地图路径一律不做，模型知识过期即承认不知道）
- 语音输入 / TTS 播报
- 对话历史跨会话长期记忆与用户画像（本期仅会话级 context）
- 多模态输出（AI 不生成图片）

### 4.2 核心用户故事

1. As a **支付宝绑卡被拒的游客**, I want to upload a screenshot of the error and get step-by-step English instructions, so that I can fix it in minutes.
2. As a **站在博物馆预约页面前的游客**, I want to ask "can I book with my passport" and get the answer with a link to your guide, so that I trust it's current and China-specific.
3. As a **产品负责人**, I want every unanswered question logged and tagged, so that I know which scene cards to write next.

### 4.3 验收标准

| # | 对应功能 | 验收 |
|---|---|---|
| F1 | 多轮对话 | WHEN 已登录用户发送消息 THEN SSE 流式返回答案，首 token ≤ 3s、完整答案 ≤ 15s AND 同会话内后续提问可正确引用前文（如 "that museum"） |
| F2 | 拍照理解 | WHEN 上传 jpg/png ≤10MB 图片 + 一句文字 THEN 模型正确提取图中关键文字（OCR 准确率以菜单/报错页实测集 ≥90% 为准）并按问答链路返回 AND >10MB 或非图片格式返回 400 |
| F3 | RAG 引用 | WHEN 提问命中语料（如"Forbidden City ticket passport"）THEN 答案含 [1][2] 式引用且点击可达对应攻略/场景卡原文 AND 每条答案展示出处卡 ≥1 个（除非走离线兜底） |
| F4 | 离线兜底 | WHEN 语料无命中（如"今天北京天气"）THEN 答案明确声明不确定 AND **不输出编造的具体事实**（抽检 50 条越界问题，编造率 = 0）AND 附最近似场景卡或社区引导 |
| F5 | 反馈闭环 | WHEN 点击 Solved/Not solved THEN 状态写库并禁止重复提交 AND Not solved 必须完成原因单选后方可提交 AND 事件进北极星统计（首答解决率 = 首条答案即 Solved 的会话 / 有反馈会话） |
| 横切 | 安全 | WHEN AI 输出或用户输入命中内容安全接口 THEN 输出替换为安全提示且记录日志 AND 越界请求（政治/医疗处方等）走 Prompt 预设拒答话术 |

### 4.4 数据模型概要

- `chat_sessions`：`id, user_id(FK), title, status(active|archived), created_at`
- `chat_messages`：`id, session_id(FK), role(user|assistant), content, image_url(nullable), citations(json: [{source_type, source_id, score}]), solved_status(null|solved|unsolved), unsolved_reason, created_at`
- `ai_query_log`：`id, session_id, query_text, hit(bool), top_score, latency_ms, created_at`——无命中问题的记录即"补卡需求池"
- 向量语料表 `doc_embeddings`：`id, source_type(guide|card), source_id, chunk_text, embedding(vector), updated_at`（Spring AI VectorStore 管理，MySQL 8.4 VECTOR）

关系：`users 1─N chat_sessions 1─N chat_messages`；`chat_messages.citations` 以 JSON 软引用 guide/card（不建外键，允许语料下线后历史答案保留）。

### 4.5 依赖

- **强依赖**：景点攻略（guide 语料）+ 场景卡（card 语料，见 §6.5）——两者未入库前 AI 只能裸模型回答，验收 F3 不成立。
- **依赖**：账户模块（登录态）。
- **被依赖**：首页（CTA 流量入口）。
- 数据流：guide/card 发布 → embedding 管道 → `doc_embeddings` → 提问时向量检索 → 拼装 Prompt（系统角色 + 会话窗口 + Top-5 chunks + 输出格式约束）→ LLM → 内容安全 → SSE 返回。
- 上下文策略：每会话取最近 10 条消息进 Prompt，超出丢弃早期轮次（3 周内不做摘要压缩）。

---

## 5. 模块五：行程规划（P2——仅占位，不实现）

**In Scope（本期）：** `/trips` 占位页 + waitlist 邮箱收集（复用 `community_waitlist`，`source` 字段区分）+ 导航入口展示"Coming soon"角标。
**Out of Scope：** 行程 CRUD、路线算法、酒店/机票衔接、分享外链——全部不做。
**验收：** WHEN 访问 `/trips` THEN 占位页 200 且 waitlist 可提交。
**数据模型 / 依赖：** 无。下期设计时依赖景点模块（POI 基础数据复用 `attractions`）。

---

## 6. 支撑件（P0 横切，非独立模块）

### 6.1 账户与档案
- In Scope：邮箱注册/登录（JWT）、Trip 档案四字段（城市、入境日期、证件类型、支付配置状态）、AI 会话历史列表。
- Out of Scope：手机号/第三方 OAuth、订阅与额度扣费、多设备会话管理。
- 实体：`users(id, email, password_hash, created_at)`、`trip_profiles(user_id 1:1, city_code, entry_date, doc_type, payment_setup_status)`。
- 依赖关系：AI 助手与会话、社区（下期）强依赖本模块；首页与攻略游客可匿名访问。

### 6.2 场景卡（Scene Cards，挂在攻略模块的管理后台下）
- 定义：单页结构化英文答案卡（如《Fix Alipay Card Binding》《Booking Museums with a Passport》），带 `last_verified_at` + 来源链接。
- In Scope：`scene_cards(id, slug, title, body_md, scenario_tag, source_links, last_verified_at, status)` 建表 + admin CRUD + 种子 20–30 张（AI 初稿 + 人工核验）+ 接入 AI 助手向量语料 + 场景标签页 `/cards/{slug}`。
- Out of Scope：UGC 投稿卡、卡内多语言版本、卡过期自动下架（仅提示条）。
- 它是 AI 助手 F3/F4 验收成立的内容前提，**W1 必须与后端骨架并行生产**。

---

## 7. 模块间依赖与数据流总图

```
                 ┌──────────────────────────────┐
   admin 发布 →  │ 景点攻略 + 场景卡（内容源）      │──embedding──→ doc_embeddings
                 └───────┬──────────────┬───────┘      │(向量检索)
                    PV/榜单│              │语料           ▼
                 ┌────────▼───┐   ┌──────▼───────────────┐
                 │ 首页/发现    │   │ AI 助手（RAG 问答）    │←── 账户/会话（JWT）
                 └───────▲────┘   └──────┬───────────────┘
                    热帖只读│              │ Solved 帖预留"转社区"跳转(本期置灰)
                 ┌────────┴──────────────▼───────┐
                 │ 社区（占位 + 种子帖只读 + 建表）    │
                 └───────────────────────────────┘
   行程规划：独立占位页，零依赖
```

**依赖矩阵（→ 表示运行时依赖）：** 首页→攻略/社区(只读)/AI(路由)；AI→攻略+场景卡(语料)+账户；社区→账户+攻略(cities/tags)；攻略、账户为叶子节点（不被依赖之外无下游依赖）。

**核心埋点事件（北极星 = AI 首答解决率）：** `home_cta_click` / `guide_view` / `ai_question_submit` / `ai_citation_click` / `ai_answer_solved` / `ai_answer_unsolved(reason)` / `ai_offline_fallback` / `waitlist_submit`。

---

## 8. 与 3 周排期的对齐（口径修订版）

| 周 | 内容 | 对应模块 |
|---|---|---|
| W1 | 后端骨架（账户/建表/JWT）→ 攻略+场景卡数据模型与 admin → **AI 链路（Spring AI + RAG + 拍照 + SSE）**；场景卡 20 张人工核验同步生产 | 2、4、6.1、6.2 |
| W2 | Next.js 前端：对话页、攻略详情/列表、场景卡页、首页三区块；部署 + 内容安全接入（一票否决项） | 1、2、4 |
| W3 | 社区/行程占位页 + 种子帖导入 + 埋点收口 + 10 人在华内测 + 解决率基线报告 | 1、3、5 |

砍单预案（过载时按序）：① 社区占位页可退为纯静态 HTML；② 拍照理解可后移（保留文字问答）；③ 攻略城市筛选可退为纯列表。**AI 问答主链路与场景卡质量不可砍。**
