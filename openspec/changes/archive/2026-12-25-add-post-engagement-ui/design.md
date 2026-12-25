# Design: add-post-engagement-ui

## 后端契约（照抄 `archive/2026-12-25-add-community-engagement/design.md` 端点表，本期零改动）

| 方法 | 后端路径 | 凭据 | 成功 | 本期前端消费方 |
|---|---|---|---|---|
| GET | `/posts/{id}` | 匿名 | 200 裸对象（含 `commentCount/upCount/downCount`） | 详情页 RSC 首屏 |
| GET | `/posts/{id}/engagement` | Bearer | 200 `{code,message,data:{myVote,favorited}}` | 两个按钮的高亮初值 |
| PUT | `/posts/{id}/vote` | Bearer | 200 `data:{value}` | VoteButtons 投/切 |
| DELETE | `/posts/{id}/vote` | Bearer | 204 | VoteButtons 撤票 |
| POST | `/posts/{id}/favorite` | Bearer | 201 / 200（同形 `data:{alreadyFavorited}`） | BookmarkButton 收藏 |
| DELETE | `/posts/{id}/favorite` | Bearer | 204 | BookmarkButton 取消 |
| GET | `/posts/{id}/comments?page&size` | 匿名 | 200 `data:{list,total,page,size}` | CommentSection 顶层分页 |
| POST | `/posts/{id}/comments` | Bearer | 201 + `data` 单条 | CommentForm 发布/回复 |
| GET | `/comments/{parentId}/replies?page&size` | 匿名 | 200 `data:{list,total,page,size}` | 回复按需展开 |
| DELETE | `/comments/{id}` | Bearer | 204 | 作者删自己的评论 |

评论投影（两处复用）：`{id, postId, parentCommentId, content, authorId, createdAt, updatedAt}`。

## BFF 登记对照（新增 6 个 route 文件，`forward` 零改动）

| BFF | 后端 | auth | write | 方法 |
|---|---|---|---|---|
| `/api/bff/posts/[id]/engagement` | 同路径 | ✔ | ✘ | GET |
| `/api/bff/posts/[id]/vote` | 同路径 | ✔ | ✔ | PUT / DELETE |
| `/api/bff/posts/[id]/favorite` | 同路径 | ✔ | ✔ | POST / DELETE |
| `/api/bff/posts/[id]/comments` | 同路径 | ✘ | POST 才 ✔ | GET / POST |
| `/api/bff/comments/[id]/replies` | 同路径 | ✘ | ✘ | GET |
| `/api/bff/comments/[id]` | 同路径 | ✔ | ✔ | DELETE |

路径段一律 `encodeURIComponent`（`admin/[...path]` 同法：Next 已把 `params` 解过码，原样拼接会把
`%2e%2e`/查询符注入上游 URL）。`comments` 的 GET 挂 `auth:false` 是刻意的：游客要能读评论，
挂 `auth:true` 会让它在 BFF 就 401，后端那条 `PERMIT_ALL_GET` 永远等不到请求（waitlist 同机理）。

## 关键决策

**D1 新依赖 `lucide-react`**（用户指名）。理由与代价：① 本期要 4 个纯图形符号
（`ThumbsUp`/`ThumbsDown`/`Bookmark`/`BookmarkCheck`），手抄 SVG path 等于把图标库 fork 进仓库，
尺寸/线宽/视觉基线从此各组件一个样；② 该包是纯 ESM 无运行期依赖、按名 tree-shake，
Next 侧只打进用到它的两个客户端组件；③ 全站图标自此有单一来源，后续 change 不必再各写各的。
不引图标之外的组件库（按钮/弹层继续用原生元素 + 内联样式，与现有 20 个组件一致）。

**D2 乐观更新的状态机放 `src/lib/engagement.ts`，组件只调它**。本仓库 vitest 跑在 node 环境
（无 jsdom、无 @testing-library，见 `vitest.config.ts`），组件渲染进不了自动门禁。**不为此加
测试环境依赖**（那是另一个 change 的事，且会拖慢 check.sh）；替代做法是把**唯一会算错的东西**——
计数加减、赞踩互斥、撤票、回滚、分页追加——抽成纯函数并写满断言。组件剩下的是 JSX 与
`useState`，正确性由 typecheck + 活体取证覆盖（proposal 已声明此 no-test 理由）。

**D3 登录态与"我的状态"分两步取**。组件挂载后先 `fetchMe()`（既有 `lib/session`，401 → `null`
就是匿名，不打后端 engagement）；只有已登录才 `GET engagement` 拿 `{myVote,favorited}` 做高亮。
不合并成一个请求：后端不会在匿名响应里给"我的状态"（`engagement` 必须 Bearer），
把它塞进详情的匿名读面就等于公开了"某个用户投过什么"。

**D4 乐观更新只活到本次请求落定**。点击 → 用 reducer 立刻算出下一态并发请求 →
成功用服务端裁定值收敛（vote 用 `data.value`，favorite 用 HTTP 状态/`alreadyFavorited`）→
失败整体回滚成点击前那份状态。三条边界：
- **不二次取数**。详情页 `revalidate = 60`，落定后重取详情大概率拿回**同一份缓存**（还是旧计数），
  取回来的"真值"反而把用户的成功一次点击抹掉。所以成功后保留本地算术结果。
- **计数下限钳在 0**。缓存里的 `upCount` 可能已被别人撤票而页面不知道，`-1` 会露出负数。
  钳制写进 reducer 并有断言，不让它散落在 JSX 里。
- **并发以最后一次点击为准**：请求期间按钮 `disabled`（同一组件内不排队、不合并），
  避免出现"三次点击两次回滚"这种无法解释的计数。

**D5 评论区取数在客户端，不在 RSC**。详情页是 ISR 60s 的服务端渲染页：把评论首屏也放进 RSC，
就等于让评论跟着页面缓存 60 秒——刚发的评论在别人那儿要等缓存过期才出现，而且"我刚发了却看不见"
会被当成发帖失败。评论是**分钟级新鲜度敏感**的内容，所以整个 `CommentSection` 自己经 BFF 取数
（`fetch` 默认 `no-store`）。代价是评论不进 HTML（首屏 SEO 少一段 UGC），本期接受。
三计数**仍走 RSC**：它们本来就来自详情的缓存读，与页面同源、不需要比页面更新。

**D6 分页：顶层与回复都用"加载更多"追加**。`hasMore = 已加载条数 < total`，`page` 递增；
后端排序固定 `createdAt ASC, id ASC`（游标稳定），追加不会重排。回复**按需展开**
（点击"查看 N 条回复"才拉第一页），避免 20 条顶层评论 × 各自回复 = 一进来打 21 个请求。
`size` 前端固定不暴露选择器（后端默认 20、上限 50）。

**D7 游客点写入口 → `/login?next=/posts/{id}`**（用户裁决）。按钮**照常渲染且可点**（禁用按钮
是死路，用户不知道点了会怎样），点击不做乐观更新、直接跳登录并带当前路径；`safeNext` 已由
`add-auth-pages` 交付（只放行同源站内路径），登录后原路回到详情页。评论区表单同理：
游客看到的是"登录后参与讨论"的一句话 + 同一个深链。

**D8 错误只认 `code`（A1），永不解析 `message`**。映射表（`engagementErrorKey(code)`，缺键回落
`engagement.error`）：`AUTH_REQUIRED`/`TOKEN_INVALID`/`REFRESH_REUSED` → 引导登录；
`RATE_LIMITED` → 慢一点；`POST_NOT_FOUND`/`COMMENT_NOT_FOUND` → "这条已经不在了"；
`FORBIDDEN` → "只能删自己的评论"；`VALIDATION_FAILED` → 按 `fieldErrors[].field` 分流
（`content` = 空/超长、`parentCommentId` = 父评论不在此帖）。
**前端不复制 2000 码点上限**：输入框只给 `aria-multiline`，超长由后端拒收，前端把它的
`field` 翻译成一句人话——复制规则会造出第二事实源（`lib/community.ts` 邮箱长度同口径）。

**D9 删除入口按 `authorId === me.id` 显示，但后端才是裁决者**。前端不显示 ≠ 后端允许：
真打过去若 403 `FORBIDDEN` 也照 D8 给文案。这条判据只为"不给别人看一个注定失败的按钮"，
不是权限实现。

**D10 埋点只在服务端确认后触发**（`docs/tracking-events.md` 既有口径）。乐观更新期间不计数；
失败不计数；`post_favorite` 带 `favorited`（`true`=收着，`false`=取消）一个事件两态，
不按 `POST`/`DELETE` 拆两个事件名——它们是同一个用户意图的两面。
