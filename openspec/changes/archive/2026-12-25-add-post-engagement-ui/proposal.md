# Proposal: add-post-engagement-ui

## Why（为什么现在做）

后端 `add-community-engagement`（归档 2026-12-25）已经把 11 个参与面端点交付完，其中
`GET /api/v1/posts/{id}` 现在正在回 `commentCount`/`upCount`/`downCount` 三个键——而
`frontend/src/app/posts/[id]/page.tsx` 仍是 `add-home-feed` 3.3 那版纯只读页，**一个键都没读**。
用户从首页热帖榜点进详情页，看得见标题正文、看不见"有几个人赞了"、也没有任何可点的参与入口：
社区 P1 的参与闭环断在最后一米，后端那 11 个端点目前是零消费方的死代码。

另一半缺口是通路：token 只存在于 `HttpOnly` Cookie（`path=/api/bff`），浏览器要打参与面
**只能经 BFF**，而 `/api/bff/**` 现在一条参与面登记都没有。所以这不是"加两个按钮"，
而是把 详情页 → BFF → 后端 这条已经造好但没接线的路接通。

## What Changes（改什么）

- **投票按钮组 `VoteButtons`（Client Component）**：`👍 upCount | 👎 downCount`；已投一侧高亮
  （`aria-pressed`）；**乐观更新**——点击即刻改计数与高亮，再发 `PUT/DELETE /posts/{id}/vote`，
  失败回滚到点击前的状态并给一句按 `code` 映射的文案。同侧再点 = 撤票（`DELETE`，204）。
- **收藏按钮 `BookmarkButton`（Client Component）**：lucide-react `Bookmark`（空心）/
  `BookmarkCheck`（填充），点击切换并乐观更新，`POST`（201/200 同形）/ `DELETE`（204），失败回滚。
- **评论区 `CommentSection` + `CommentForm`（Client Component）**：顶层评论分页（"加载更多"追加）、
  按需展开某条的回复分页、发布顶层评论与回复（服务端回单条后追加）、作者本人可删自己的评论
  （按 `authorId` 与我比对；204 后本地移除）。
- **游客（未登录）**：三个面的计数与内容照常可读（后端 `PERMIT_ALL_GET` 已放行）；点任一写入口
  → 跳 `/login?next=/posts/{id}`（复用 `add-auth-pages` 的 `safeNext` 深链），**不做乐观更新**。
- **6 条 BFF 路由登记**（1:1 零业务）：`posts/[id]/{vote,favorite,engagement,comments}`、
  `comments/[id]`、`comments/[id]/replies`。
- **新依赖 `lucide-react`**（理由见 design D1，按 project.md「依赖最小化」要求登记）。
- **埋点 5 个事件** 登记进 `docs/tracking-events.md`：`post_vote`、`post_favorite`、
  `comment_post`、`comment_reply`、`comment_delete`。
- **specs/community**：ADDED R11（详情页参与面交互）+ MODIFIED R3（`/posts/[id]` 从"只读页"
  改为"内容只读、参与面可写"）。

## 非目标（明确不做什么）

- **不做评论编辑**，不做"已删除"占位投影——后端没有该投影（软删后行直接消失），前端凭空造
  "已删除"是在替后端说它没说过的话。
- **不做 `/users/me/favorites` 页面**：R10 的列表端点本期仍无消费方（本期只做详情页上的那颗星，
  "我的收藏"清单另立 change，它要处理分页、offline 剔除展示与空态）。
- **不做限流倒计时**：后端 429 带 `Retry-After`，BFF 也透传了该头，但 `apiFetch` 只透出
  `status`/`code`/`fieldErrors`。本期文案为"慢一点，稍后再试"，不显示秒数（改 `apiFetch`
  的透出形状属跨模块改动，值得单独一个 change）。
- **不做评论的乐观插入**：评论的 `id` 与 `createdAt` 归服务端，本地插一条要自己编时间戳，
  而列表排序恰好是 `createdAt ASC` —— 假时间戳会让条目在下次分页到达时**跳位**。
  投票/收藏没有这个问题（它们的乐观量是"计数 ±1 与一个布尔"，服务端裁定后收敛回真值）。
- **不改后端一行**：端点、DTO、错误码、限流阈值全部维持 `add-community-engagement` 交付态。
- **不接内容审核**（A4）：后端本期也没有接，前端不能假装自己审过了。A4 是**上线闸门**而非
  本期功能，见「风险」。

## 影响面

- 受影响 specs/capability：`specs/community`（ADDED R11、MODIFIED R3）；`specs/home` 不改
  （详情端点已在上一 change 定形，本期只是开始读它的三个键）。
- 受影响代码/系统：
  - 新增 `frontend/src/lib/engagement.ts`、`frontend/src/components/{VoteButtons,BookmarkButton,CommentSection,CommentForm}.tsx`、
    `frontend/src/app/api/bff/posts/[id]/{vote,favorite,engagement,comments}/route.ts`、
    `frontend/src/app/api/bff/comments/[id]/route.ts`、`frontend/src/app/api/bff/comments/[id]/replies/route.ts`
  - 改 `frontend/src/app/posts/[id]/page.tsx`（`PostDto` 补三计数 + 挂载三个组件）、
    `frontend/src/lib/copy/{en,zh}.ts`（新键成对）、`frontend/package.json`（+`lucide-react`）
  - 后端 **零改动**；数据库 **零改动**
- 风险与回滚：
  - **A4 内容审核未接线**是评论区上线的一票否决项（后端 R6 交付时同样登记、同样未做）。
    本期只让"能发评论"在 dev/预发可验证；**公开生产前必须先立 `add-content-moderation` change**，
    这一条会写进归档 spec 的 R11 备注，不让它随归档消失。
  - 乐观更新的错账风险：详情页 ISR 60s，`upCount` 本身可能是 60 秒前的缓存值，在它上面 ±1
    得到的不是全局真值。口径见 design D4（乐观态只活到本次请求落定，失败即回滚，不做二次取数）。
  - 回滚：新代码全部在新文件里，页面挂载点是单点，`revert` 该提交即回到只读页；
    `lucide-react` 只被两个新组件 import，回滚后不留悬空引用（`package.json` 随同一提交回退）。

## 批准

- [ ] 用户已审阅本 proposal 与 tasks.md，同意进入实现
