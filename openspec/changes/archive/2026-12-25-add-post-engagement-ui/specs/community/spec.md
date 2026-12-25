# Spec delta: add-post-engagement-ui → community

## ADDED Requirements

### Requirement: R11 详情页参与面交互（投票 / 收藏 / 评论）

前端 `/posts/[id]` SHALL 提供投票按钮组、收藏按钮与评论区三个客户端组件，全部经 BFF
（`/api/bff/**`，凭据在 `HttpOnly` Cookie）访问 R6–R10 已交付的端点；投票与收藏 SHALL 乐观更新
（先改 UI 再发请求，失败**整体回滚**到点击前状态），且 SHALL NOT 解析后端 `message` 文本——
错误文案一律按 `code`（必要时按 `fieldErrors[].field`）从前端字典取（A1）。
游客 SHALL 能读全部计数与评论内容，点任一写入口 SHALL 跳 `/login?next=/posts/{id}` 且
SHALL NOT 产生乐观更新或写请求。

> **上线闸门（A4，随本 Requirement 长期生效）**：评论是公开 UGC，内容审核未接线前
> **不得公开生产部署**。本 change 只交付交互层与 BFF 通路，审核须由独立的
> `add-content-moderation` change 在后端写侧落地——前端不接受"本地先审"作为替代方案。

#### Scenario: S11.1 已登录投票：即时高亮 + 服务端一人一行
- **WHEN** 已登录用户在 `upCount=3 / downCount=1` 的详情页点 👍
- **THEN** 点击同一帧内 UI 变为 `upCount=4` 且 👍 带 `aria-pressed="true"`；随后发出
  `PUT /api/bff/posts/{id}/vote`（body `{"value":"up"}`），落定后 `data.value === "up"` 与 UI 一致；
  `post_votes` 内该 `(userId, postId)` 恰一行

#### Scenario: S11.2 赞↔踩互斥切换只改计数，不产生第二行
- **WHEN** 已投 `up` 的用户接着点 👎
- **THEN** UI 即时变为 `up-1 / down+1` 且高亮从 👍 移到 👎；`post_votes` 仍恰一行且
  `value='down'`（服务端 upsert 覆盖同一行，前端不发 `DELETE`）

#### Scenario: S11.3 同侧再点即撤票
- **WHEN** 已投 `up` 的用户再点一次 👍
- **THEN** UI 即时 `up-1` 且两按钮均非按下态；发出 `DELETE /api/bff/posts/{id}/vote`，
  服务端 204 后状态保持；该用户对该帖无投票行

#### Scenario: S11.4 写请求失败必须回滚（乐观更新的账单）
- **WHEN** 点击后请求以失败落定（上游不可达 / 5xx / 4xx）
- **THEN** 计数与高亮**回到点击前那份状态**（不是"再 ±1 抵消"），并显示一条按 `code` 映射的
  文案；不残留中间态，`upCount` 在回滚过程中 SHALL NOT 为负

#### Scenario: S11.5 游客点写入口走深链登录
- **WHEN** 未登录用户点 👍/👎/收藏/评论提交
- **THEN** 跳转 `/login?next=/posts/{id}`（经 `safeNext` 校验的站内路径）；本次点击
  不产生 `PUT/POST/DELETE` 请求，UI 计数不变

#### Scenario: S11.6 收藏幂等不演成失败
- **WHEN** 用户点收藏（首次）后立刻再点一次
- **THEN** 图标在 `Bookmark`（空心）与 `BookmarkCheck`（填充）间切换；首次 `POST` → 201、
  第二次 200 且 `data.alreadyFavorited === true`，两者都是成功（同一 UI 终态、无错误提示）；
  再点一次走 `DELETE` → 204 回到空心，`post_favorites` 恒 ≤1 行

#### Scenario: S11.7 顶层评论分页"加载更多"
- **WHEN** 某帖有 25 条未删顶层评论，用户打开详情页并点一次"加载更多"
- **THEN** 首屏请求 `GET /api/bff/posts/{id}/comments?page=1&size=20` 渲染 20 条；
  "加载更多"仍可见（`已加载 20 < total 25`），点击后请求 `page=2` 并**追加**剩余 5 条（不重排、
  不重复），追加分页到底后入口消失；顺序为 `createdAt ASC`

#### Scenario: S11.8 回复按需展开
- **WHEN** 某条顶层评论显示"查看 3 条回复"而用户尚未点击
- **THEN** 页面**不发**该条的回复请求；点击后才请求 `GET /api/bff/comments/{parentId}/replies?page=1&size=20`
  并就地展开（避免一进来按评论数打满请求）

#### Scenario: S11.9 发布与回复以服务端回包入库
- **WHEN** 已登录用户提交 `{content}` 顶层评论，或提交带 `parentCommentId` 的回复
- **THEN** 请求 `POST /api/bff/posts/{id}/comments` → 201 且 `data` 为服务端单条
  `{id,postId,parentCommentId,content,authorId,createdAt,updatedAt}`；前端把**这一条**追加进对应列表
  （不自造 `id`/`createdAt`），输入框清空；回复的 `parentCommentId` 与所点条目一致

#### Scenario: S11.10 删除只对作者可见且立即消失
- **WHEN** 评论的 `authorId` 等于当前 `me.id` → 该条目显示删除入口；否则不显示
- **THEN** 点击后 `DELETE /api/bff/comments/{id}` → 204，条目从列表移除（顶层评论消失时其
  回复入口一并消失）；后端若仍判 `403 FORBIDDEN`（前端判据被绕过）则按 `code` 给文案且不移除条目

#### Scenario: S11.11 限流拒绝不改写已显示的事实
- **WHEN** 写请求命中后端限流（评论 10/min、vote+favorite 共用 60/min）返回 429 `RATE_LIMITED`
- **THEN** UI 回滚（S11.4 同径）并显示"慢一点"类文案；SHALL NOT 显示倒计时秒数
  （`apiFetch` 不透出 `Retry-After`，本期不改其形状）

#### Scenario: S11.12 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `frontend/tests/engagement.test.ts`（投票/收藏/分页纯 reducer、回滚、钳位、
  错误码→文案键、路径构造）、`frontend/tests/engagement-bff.test.ts`（六条 BFF 登记的
  `auth`/`write` 参数、游客可达性、`encodeURIComponent` 后的上游 URL、方法与 204 透传）、
  `frontend/tests/copy.test.ts`（en/zh 键集严格相等）全绿，`npm run typecheck` 通过；
  三个组件的渲染与交互不属自动门禁（vitest 无 DOM 环境，理由见 design D2），由浏览器活体取证覆盖

## MODIFIED Requirements

### Requirement: R3 种子帖只读详情复用 home，不新建端点（F2）

社区 SHALL 复用 home 既有 `GET /api/v1/posts/{id}`（home R5）与前端 `/posts/[id]` 页作为种子帖详情
数据源；本能力不新增详情端点、不改该端点、不下线它。运营预置帖即 home 交付的 `posts` 表 +
`db/seed/V6__seed_posts.sql`（12 条，落在草案 10–20 区间），首页热帖榜（home R4 `hotPosts`）读取后点击进入
`/posts/{id}`。

**"只读"的范围自 `add-post-engagement-ui` 起收紧为帖子内容本身**：页面对 `posts` 行没有编辑/删除能力，
但参与面（投票 R9、收藏 R10、评论 R6–R8）可写，且参与面取数一律经 BFF（凭据只在 `HttpOnly` Cookie 里）。
三计数（`commentCount/upCount/downCount`）来自 home R5 的详情读面，页面 SHALL 直接消费而非另发请求。

#### Scenario: S3.1 首页热帖榜渲染种子帖并进入只读详情
- **WHEN** 首页读取 `GET /api/v1/home/sections` 的 `hotPosts.items`，随后访问其中一条种子帖 `/posts/{seedId}`
- **THEN** `hotPosts.items` 非空（含 ≥10 条来自 V6 种子的 `{postId,title,excerpt,replyCount,publishedAt}`）；
  `/posts/{seedId}` 返回 200 并渲染 `title`/`bodyMd`（数据走 home R5，防探测三态 404 由 home R5 保证，
  本能力不重复实现）

#### Scenario: S3.2 参与面接线不动详情读面
- **WHEN** 详情页渲染完成（含三计数与三个参与面组件）
- **THEN** 对 `GET /api/v1/posts/{id}` 的请求次数仍为 1（三计数从该响应取，不为计数另发请求）；
  该端点的响应形状与 home R5 一致，`posts` 表列集零变化；页面没有任何编辑/删除帖子的入口
