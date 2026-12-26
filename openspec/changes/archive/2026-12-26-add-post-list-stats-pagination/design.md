# Design: add-post-list-stats-pagination

## 方案概述

新增 `GET /api/v1/posts`（community R12）：一条主查询按 `(publishedAt DESC, id DESC)` 取一页帖，
三条 `WHERE postId IN (...) GROUP BY postId` 批量聚合补齐 `commentCount/upCount/favoriteCount`。
游标**不新写机制**：把仓库里已有两份逐字重复的 HMAC 游标（签名 + 15min TTL + 绑定 + 规范编码校验）
提到 `common/CursorService`，本端点与 guides/qa 共用同一份。offset 模式与 community 既有三读面
逐字同规（复用 `Paging`），cursor 与 offset 只差一个 WHERE 谓词，因此两种翻页对同一数据集必然
产出同序、不重叠的页。响应走 community 封套族（`BaseResponse` + 容器）。**后端与 DB 零迁移、
零新错误码、零新配置、零新依赖。**

排序键取证（决定 D3 的前提，用户已裁决）：需求原词是「基于 `createdAt`」，但现库 12 行 `posts` 的
`createdAt` **全部等于同一刻** `2026-12-24 04:00:00.000`（批量种子），只有 `publishedAt` 在逐行递变。
拿 `createdAt` 当排序键，游标第一槽恒为常量、顺序实际全由 `id` 决定，而列表要显示的日期是
`publishedAt` —— 排序与显示不同向，页面看起来就是乱序。故排序/游标键取 `publishedAt`
（guides 列表判例 `ORDER BY g.publishedAt DESC, g.id DESC` 同一机理）。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| D1 条款落 `community` R12，不落 home | 落 home（`posts` 表是 home V5 交付的） | 三个计数的**口径事实源**在 community R7/R9/R10；放 home 就得让 home 引用另一能力的 WHERE，两处事实源迟早漂。且 R10.3「我的收藏」已经是一份同族分页帖列表投影，本端点与它共用 `HomeService.excerpt` |
| D2 计数字段名 `commentCount/upCount/favoriteCount` | 需求原词 `upVoteCount/bookmarkCount` | 详情页（home R5）已在发 `commentCount/upCount/downCount`，同名才可能对照；后端全程 `favorite`（`POST/DELETE /favorite`、`post_favorites`），`Bookmark` 只是 lucide 图标名（用户已裁决）。列表刻意**不含 `downCount`**：列表是"要不要点进去"的决策面，不是投票面 |
| D2.1 列表项 id 键 = `postId`，且不含 `authorType`/`replyCount` | 用 `id`；照 home R5 详情那样带上 `authorType` 与静态 `replyCount` | 仓库既有**两处**帖列表投影都用 `postId`：热帖流 `{postId,title,excerpt,replyCount,publishedAt}`（`HomeService.loadHotPosts`）与 `FavoriteItem {postId,title,excerpt,replyCount,publishedAt,favoritedAt}`；前端 `src/lib/engagement.ts:40` 同样收 `postId`。详情用 `id` 是"资源自身"、列表用 `postId` 是"指向别的资源"，这条界线已经存在就别改它，否则前端要为列表另写一个 TS 类型。`replyCount` 是 V5 的**静态种子列**（今天恒 0），与实时 `commentCount` 并排就是两个"评论数"让人挑一个读错的；详情侧两者并存有 add-community-engagement D4 的对照理由，列表没有。`authorType` 在既有两处列表投影里都不存在，本期不预加 |
| D3 游标 = `(publishedAt, id)` 复合 + **复用既有 HMAC 游标机制** | 自造 `base64url("<ms>:<id>")`；只用 `id`（UUIDv7 本身时间有序） | 仓库已有事实源：HMAC-SHA256 签名 + 规范 base64url 校验 + 15min TTL + 绑定，错误码 `INVALID_CURSOR` 400 早已登记 `openspec/specs/error-codes.md:25`。未签名等于把"任意指针"交给客户端——客户端可以自己造一个 `(2100-01-01, ffff…)` 去点什么，而签名/过期/跨条件复用的裁决也会变成两份。`publishedAt DATETIME(3)` **会撞值**，单列游标在撞值处必跳行或重行，故 `id` 必须作破平位 |
| D3.1 把该机制提到 `common/CursorService`，guides 与 qa 一起收敛 | 照 qa 判例在 community 再抄一份；或 community 直接 `import guides.GuideCursorService` | 这个机制**已经漂成两份**：`guides/GuideCursorService`（117 行）与 `qa/ChatCursorService`（107 行）逐字重复，后者的注释还硬引用前者的行号（"GuideCursorService L70-74"）——那种引用会静默腐烂。第三份出现时，签名密钥、TTL、编码规范三件事就有三处可以漂，症状是"某条列表翻页莫名报错"。两份的 payload 都是**同构五槽**（`绑定A \u0001 绑定B \u0001 排序键毫秒 \u0001 行 id \u0001 过期毫秒`），所以通用化只是把参数改名为两个不透明绑定槽：**编解码逐字节兼容 → 部署时不会作废在途游标**。搬位由既有测试背书：`GuideCursorTest` 四条（往返/过期/绑定/篡改）原样搬到 `common/CursorServiceTest` 保持全绿，`ChatHistoryTest` 与 guides 集成用例不动也全绿——这就是零行为变化的证明。跨能力 `import guides.*` 则让 community 依赖一条 feature 包的内部类，比搬位更脏 |
| D4 一个端点两种模式，`cursor` 优先且响应 `page` 回 `null` | 两个端点 / 两者同时给就 400 | 同一份 SQL 只差 WHERE，拆两个端点会复制一份投影与三聚合；而"两个都传"是无信息损失的用法，报错只是把客户端能自洽的事变成一次往返。如实回 `page: null` 是为了让响应自己说明"本次不是 offset 模式" |
| D5 计数按页批量聚合（`IN + GROUP BY`） | 复用 `VoteService.counts()`/`CommentService.countTopLevel()` 逐帖调 | 逐帖调一页 100 条就是 300 枪，直接把 120/min 的读桶打穿。新增批量方法，但**聚合的 WHERE 与单帖版共用同一常量**——同一语义两份 WHERE 迟早漂，届时"列表说 3 条、详情说 2 条"只能靠对账发现（沿用 `home/PostsController` 类注释的既有纪律） |
| D6 `size` 上限 100 只给本端点：`Paging` 加 `of(page,size,maxSize)` 重载 | 把 `Paging.MAX_PAGE_SIZE` 改成 100 | 现值 50 被评论/回复/我的收藏三读面共用，类注释写明"共用一份是为了让它们将来也只能一起变"；单点改常量等于偷偷放宽三个已归档契约（用户裁决） |
| D7 容器新增 `PostsFeedResponse.Data`（`Integer page` 可空 + `nextCursor`），**不改 `post.PageResult`** | 给 `PageResult` 加 `nextCursor` 字段 | `PageResult` 是 `int page`，改不成可空；它是 articles 列表 + 评论/回复/收藏共用的形状，为一条新端点扩它等于把 `nextCursor` 塞进四个已归档契约 |
| D8 响应走 `{code,message,data}` 封套 | 跟详情 R5 一样回裸对象 | 本端点是 community 分页族（评论/收藏列表都是封套 + `list/total/page/size`），前端 `parseResponse` 一处拆完；裸对象族只有 home 的 sections/detail 两处 |
| D9 游标模式下仍回真实 `total`（`COUNT(*)`） | 学 guides 只 `LIMIT size+1` 判 `hasMore`、不发 COUNT | 容器形状要两模式一致（`total` 恒为真实总数），一屏也真要显示"共 N 条"；`posts` 今天 12 行，一次 COUNT 换掉"两模式两种容器语义"这条分支是划算的。guides 那套省 COUNT 的做法留给它自己的场景（`status='published'` 双表 JOIN 且无 offset 需求） |

## 数据/接口形状

```
GET /api/v1/posts                      # offset 模式，默认 page=1 size=20
GET /api/v1/posts?page=3&size=20
GET /api/v1/posts?size=5               # 游标从这一页的 nextCursor 续
GET /api/v1/posts?cursor=eyJ...Q&size=5
```

```json
{ "code": "OK", "message": "success", "data": {
  "list": [ {
    "postId": "d0000000-0000-4000-8000-000000000001",
    "title": "Can I link a foreign Visa card to Alipay?",
    "excerpt": "Yes — Alipay now supports international cards …",
    "publishedAt": "2026-12-23T09:00:00.000Z",
    "commentCount": 3, "upCount": 12, "favoriteCount": 4
  } ],
  "total": 12, "page": 1, "size": 20, "nextCursor": "cG9zdHP..." } }
```

列表项**恰七键**（顺序由 `@JsonPropertyOrder` 钉），容器**恰五键**；`cursor` 模式下 `page` 为 `null`、
`total` 仍回，到底时 `nextCursor` 为 `null`（不是空串，也不是缺键）。
`excerpt` = `HomeService.excerpt(bodyMd)`（与 R4 热帖榜、R10.3 我的收藏同一函数、同一 160 码点口径）。

游标文法（**沿用既有实现，不新写一行签名代码**）：`base64url(payload) + "." + base64url(HMAC-SHA256)`，
`payload = 绑定A \u0001 绑定B \u0001 排序键毫秒 \u0001 行 id \u0001 过期毫秒`。本端点两槽固定为
`("posts", "")`：面绑定使 guides（`city/tag`）或 qa（`userId/stream`）的游标打到这里必然
`INVALID_CURSOR`，跨面复用不需要新写一条判定。校验次序与既有实现一致：分段 → base64url 可解 →
**规范编码校验**（尾组填充位篡改否则半概率漏检）→ 常数时间签名比较 → TTL → 绑定槽 → 五段。
任一不过 → 400 `INVALID_CURSOR`（同一文案，不给探测面）。绑参时
`epochMillis → LocalDateTime.ofInstant(..., UTC)` 后**直接绑 `LocalDateTime` 对象**，
不得换 `java.sql.Timestamp`——guides 已留踩坑案：`setTimestamp` 会按 JVM 默认时区与
`connectionTimeZone` 换算，症状正是"第二页清空"。

```sql
-- offset 模式
WHERE p.status <> 'offline' ORDER BY p.publishedAt DESC, p.id DESC LIMIT ? OFFSET ?
-- cursor 模式（keyset，两列复合破平）
WHERE p.status <> 'offline' AND (p.publishedAt < ? OR (p.publishedAt = ? AND p.id < ?))
ORDER BY p.publishedAt DESC, p.id DESC LIMIT ?
-- 三条批量聚合（postId 集合 = 本页 id；缺席的帖在应用层补 0）
SELECT postId, COUNT(*) FROM comments       WHERE postId IN (?) AND parentCommentId IS NULL AND deletedAt IS NULL GROUP BY postId
SELECT postId, COUNT(*) FROM post_votes     WHERE postId IN (?) AND value = 'up'                                    GROUP BY postId
SELECT postId, COUNT(*) FROM post_favorites WHERE postId IN (?)                                                      GROUP BY postId
```

三聚合的谓词与单帖版（`countByPostIdAndParentCommentIdIsNullAndDeletedAtIsNull`、
`GROUP BY value` 那条 `@Query`、`existsByUserIdAndPostId`）同一口径，只是把等号换成 `IN`。
走索引已在库上取证：`idx_comment_post(postId,createdAt)`、`idx_vote_post(postId)`、
`fk_fav_post(postId)`（InnoDB 为外键自建）。计数结果按 `postId` 建 map 后**逐 id 补 0**：
没票/没收藏/没评论是 `0`，不是 `null`、不是缺键（A1：前端不该为"服务端今天心情如何"写分支）。

`posts` 侧**没有** `(status, publishedAt)` 索引，主查询是 `idx_hot` 之外的全表 filesort——今天
12 行，无感。本期不加索引（加就是 V15 迁移，超出本 change 的"零迁移"承诺）；触发条件登记在此：
`posts` 上万行或该端点 p95 > 50ms 时补 `KEY idx_posts_list(status, publishedAt)`。游标本身
只省 `OFFSET` 的"扫过并丢弃前 N 行"，不省排序，别把它当成性能优化卖。

## 新增依赖

无。签名/HMAC/base64url 全在既有 `common/CursorService`（JDK `Mac` + `Base64`），SQL 走既有
`JdbcTemplate`。**零新配置**：密钥位 `app.cursor-secret`（`CURSOR_SECRET`，dev 默认
`dev-only-insecure-cursor-secret`）已在 `application.yml:83`，guides/qa 本就吃它。
**零新错误码**：`INVALID_CURSOR` 已登记 `openspec/specs/error-codes.md:25`。

## 边界与失败模式

- 空列表 / 游标越过末尾：`list: []`、`nextCursor: null`、`total` 仍为真值（200，不是 404——
  列表端点没有"这一个资源不存在"的概念）。
- `size=500` → 钳到 100（不报错，客户端多要一点不该被打回）；`size=0`/`size=abc`/`page=0` →
  400 `VALIDATION_FAILED` + `fieldErrors`（与 community 三读面逐字同码同文案）。
- 游标签名不符 / 编码非规范 / **已过 15min TTL** / 跨面复用（拿 guides 或 qa 的游标打过来）→
  一律 400 `INVALID_CURSOR`，同一文案 `"Cursor is invalid or expired."`，四种成因不区分（区分
  就是给探测面）。**不 500、不回第一页、不降级成 offset**：静默回第一页会让客户端以为自己翻到了
  底，把指针错误伪装成数据结束。TTL 到期的正确处置是"回第一页重取"，那是**消费方**的职责——
  本 change 无前端消费方，故规则登记在 R12 正文里，留给未来 `/posts` 列表页落地时实现。
- `cursor` 与 `page` 同时给 → cursor 优先，`page` 回 `null`。
- `status='offline'` 的帖既不出现在 `list` 也不计入 `total`（与详情 R5 的 offline→404 同向：
  下线就是对外不存在）。
- 未登记安全项就是 401：`SecurityConfig.PERMIT_ALL_GET` 现有 `"/api/v1/posts/*"` 按 Ant 语义
  **匹配不到零尾段的 `/api/v1/posts`**（同一类坑已在评论/回复两处注释里留过案），必须逐条加。
- 限流沿用 `contentReadLimiter`（120/min，与详情 R5 同桶，登录态键 `u:<sub>`、游客键 `ip:<xff首段>`）；
  命中 429 `RATE_LIMITED` + `Retry-After`。不新增桶：列表与详情是同一种"公开读"，分两桶只会让
  前端算不出自己还剩多少额度。
- 响应头 `Cache-Control: public, max-age=0, s-maxage=60`（与 R5 详情同口径）：计数最长陈旧 60s
  是本设计**明确接受**的代价，写侧刚投票后刷列表可能还看到旧数——不为此放弃 CDN 可缓存性。
- 收敛 `common/CursorService` 的回滚面：搬位若出问题，回滚 = 恢复两个原类与原调用点；因为
  payload 逐字节兼容，回滚同样不会作废任何在途游标。
