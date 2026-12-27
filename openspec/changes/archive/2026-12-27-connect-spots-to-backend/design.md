# Design: connect-spots-to-backend

## 方案概述

把 `/spots` 从离线 mock 切到真实后端事实源，且**不伪造后端缺失的字段**：`Spot` 直接对齐 `/api/v1/attractions` + `/api/v1/attractions/{slug}` 的真实投影，列表/详情的公开读由 RSC 经 `serverFetch` 直连（与 `/attractions` 同通道，可共享 `contentReadLimiter`），写与登录态相关请求走 BFF 1:1 登记。景点评论与收藏按 V20 先例新建两张真外键表（V22），在共享参与面组件既有的可选 `adapter` 接缝上接真实 BFF 实现，组件本体只加一个 `tracking` 选择参数，posts/articles 零改动。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| D1 `Spot` 对齐真实 DTO，去 `rating`/`summaryZh` | 后端 V22 加 rating 列+种子回填；或前端从 PV/票数派生评分 | 用户裁决「前端对齐真实 DTO（后端零新列）」；派生评分是把假数据伪装成事实，不取。排序收敛为 `publishedAt-desc`（默认游标序）与 `name-asc` |
| D2 标签用 `/api/v1/tags` 的 10 个真实 slug | 维持 mock 8 个 `SpotTag` 并做映射 | 词典里另造一层假 slug 会让卡片标签与 `/attractions` 的筛选口径分叉；直接补 10 个 `spot.tag.*` 键（en/zh 成对），删 8 个旧键 |
| D3 列表/详情投影补 `tags`，一键批量查询 | 前端按 slug 逐个查详情拼 tags | 列表 20 条逐条查会产生 N+1 并打爆 120/min 读桶；一次 `WHERE attractionId IN (:ids) ORDER BY slug` 批量聚合，详情单条同形查询 |
| D4 V22 新建 `attraction_comments` + `attraction_favorites` | 复用 `post_*`（V14）/`article_*`（V20）；或挂 `attraction_posts` 关联帖 | 既有两族表外键钉死 `posts`/`articles`，多态 owner 违反全仓"用户关系表每列配真身 FK"（V20 D3）；V19 只有 12 条关联覆盖约 10 个景点，挂帖语义也不是"给景点评论/收藏"。不建 `attraction_votes`（页面无投票 UI） |
| D5 参与面通过已有 `adapter` 接缝接真实 BFF | 给 `BookmarkButton`/`CommentSection` 加 `resourceKind` 分支 | adapter 已把 UI 状态机与数据源解耦且被 `specs/spots` R7 钉住；真实 adapter 只需实现 `FavoriteAdapter`/`CommentAdapter`，共享组件仅加可选 `tracking` 参数用于区分 `post_*` / `spot_*` / 关闭埋点 |
| D6 共享参与面新增 `tracking?: "post" \| "spot" \| "off"` | 真实模式沿用 `post_favorite` 等事件；或 adapter 模式永久禁埋点 | 默认（无 adapter）仍为 `"post"`、mock adapter 仍为 `"off"` → 既有页面与 `specs/spots` S7.1 逐字不变；`SpotEngagement` 传 `"spot"` 发 `spot_favorite`/`spot_comment_post`/`spot_comment_reply`/`spot_comment_delete`，A5 域_动作命名不串味 |
| D7 列表分页：后端游标 20/页 + 前端 6/批 | 改后端 `PAGE_SIZE` 为 6；或前端一次拉全 | 改 `GuidesService.PAGE_SIZE` 会破坏 `specs/guides` R1 与在途游标；前端 RSC 翻到 `nextCursor === null`（34 条=2 枪），`SpotList` 仍按 `SPOT_PAGE_SIZE=6` 分批展示，纯函数与 `generation` 守卫不动 |
| D8 限流与错误码全复用 | 新开景点专属桶与顶层错误码 | GET 复用 `contentReadLimiter`（120/min）、评论写复用 `comment-per-min`（10/min）、收藏写复用 `engagement-per-min`（60/min）；错误码复用 `ATTRACTION_NOT_FOUND`/`COMMENT_NOT_FOUND`/`VALIDATION_FAILED`/`RATE_LIMITED`/`AUTH_REQUIRED`/`FORBIDDEN`/`PAYLOAD_TOO_LARGE`/`MALFORMED_REQUEST`/`UNKNOWN_FIELD`，顶层零新增，仅更新 `error-codes.md` 产生方列 |

## 数据/接口形状

### V22 表（`backend/src/main/resources/db/migration/V22__attraction_engagement.sql`）

```sql
CREATE TABLE attraction_comments (
    id              CHAR(36)     NOT NULL,
    attractionId    CHAR(36)     NOT NULL,
    userId          CHAR(36)     NOT NULL,
    parentCommentId CHAR(36)     NULL COMMENT 'NULL=顶层；非NULL=回复',
    content         MEDIUMTEXT   NOT NULL,
    verified        TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '审核位；本期无写入方（A4）',
    createdAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    updatedAt       DATETIME(3)  NOT NULL COMMENT 'UTC',
    deletedAt       DATETIME(3)  NULL COMMENT '非NULL=软删',
    PRIMARY KEY (id),
    KEY idx_ac_attraction (attractionId, createdAt),
    KEY idx_ac_parent (parentCommentId, createdAt),
    CONSTRAINT fk_ac_attraction FOREIGN KEY (attractionId) REFERENCES attractions (id),
    CONSTRAINT fk_ac_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_ac_parent FOREIGN KEY (parentCommentId) REFERENCES attraction_comments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE attraction_favorites (
    userId       CHAR(36)    NOT NULL,
    attractionId CHAR(36)    NOT NULL,
    createdAt    DATETIME(3) NOT NULL COMMENT 'UTC',
    PRIMARY KEY (userId, attractionId),
    KEY idx_af_user (userId, createdAt),
    CONSTRAINT fk_af_user FOREIGN KEY (userId) REFERENCES users (id),
    CONSTRAINT fk_af_attraction FOREIGN KEY (attractionId) REFERENCES attractions (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
```

### 后端新增端点（全部以 `slug` 定位景点，未知/非 published → 404 `ATTRACTION_NOT_FOUND` 同形）

| 方法 | 路径 | 认证 | 响应 |
|---|---|---|---|
| GET | `/api/v1/attractions/{slug}/engagement` | 匿名可读 | `{ favorited, commentCount, favoriteCount }`（游客 `favorited=false`） |
| POST / DELETE | `/api/v1/attractions/{slug}/favorite` | Bearer + 写门 | POST 201 首次 / 200 幂等 `{ alreadyFavorited: true }`；DELETE 204 |
| GET / POST | `/api/v1/attractions/{slug}/comments` | GET 匿名 / POST Bearer | GET `{ list, total, page, size }`（仅顶层、未删、`createdAt ASC, id ASC`）；POST 201 `CommentDto` |
| GET | `/api/v1/attractions/{slug}/comments/{commentId}/replies` | 匿名 | `{ list, total, page, size }` |
| DELETE | `/api/v1/attraction-comments/{commentId}` | Bearer + 作者 | 204 软删（非作者 403 `FORBIDDEN`，未知/已删 404 `COMMENT_NOT_FOUND`） |

`CommentDto` 与 `lib/engagement.ts` 同形：`{ id, attractionId, parentCommentId, content, authorId, createdAt, updatedAt }`（`CommentSection` 只读 `id/parentCommentId/content/authorId`，故键名与 posts 版的 `postId` 不同但前端投影无需转换——`CommentAdapter` 返回类型沿用 `CommentDto`，其 `postId` 字段在景点端点里填 `attractionId` 以严格同形，避免改动共享组件类型）。

判定序沿用 `add-article-engagement`：`429 → 413(64KB) → MALFORMED_REQUEST → UNKNOWN_FIELD → 404 景点存在性 → 字段校验 → 归属/作者门 → 软删三态`。

### 前端类型与数据源

```ts
export interface SpotOpenHour { day: string; open: string; close: string; }
export interface Spot {
  slug: string;
  nameEn: string;
  nameZh: string | null;
  cityCode: CityCode;
  coverUrl: string | null;
  images: SpotImage[];
  tags: string[];
  description: string | null;
  openHours: SpotOpenHour[] | null;
  ticketPriceNote: string | null;
  addressEn: string | null;
  publishedAt: string;
  stale: boolean;
}
export type SpotSort = "publishedAt-desc" | "name-asc";
```

`lib/spotApi.ts` 导出 `spotFavoriteAdapter(slug): FavoriteAdapter`、`spotCommentAdapter(slug): CommentAdapter` 与 `fetchSpotEngagement(slug)`，全部经 `apiFetch` 打 `/api/bff/attractions/...`；`parseResponse` 沿用 `lib/posts.ts` 的 `{code,message,data}` 解封套单源。`SpotEngagement(slug, commentCount)` 是 `"use client"` 边界，只收可序列化 `slug` 与数字，内部 `fetchMe()` + `fetchSpotEngagement(slug)` + `useMemo` 构造真实 adapter，挂载共享三组件并传 `tracking="spot"`。

### BFF 路由登记（`frontend/src/app/api/bff/`）

- `attractions/[slug]/engagement/route.ts`：`GET auth:false`
- `attractions/[slug]/favorite/route.ts`：`POST/DELETE auth:true, write:true`
- `attractions/[slug]/comments/route.ts`：`GET auth:false`、`POST auth:true, write:true`
- `attractions/[slug]/comments/[commentId]/replies/route.ts`：`GET auth:false`
- `attraction-comments/[commentId]/route.ts`：`DELETE auth:true, write:true`

## 新增依赖（如有）

无。后端复用 Spring JDBC + 既有限流桶；前端复用 `lucide-react` 与 `apiFetch`。

## 边界与失败模式

- 空图集：`SpotGallery` 仍由 `stepGalleryIndex` 返回 `-1`、隐藏箭头；详情页 `images` 恒数组。
- `coverUrl` / `nameZh` / `description` / `openHours` / `ticketPriceNote` / `addressEn` 可为 `null`：卡片封面缺失时渲染纸白占位，文本字段以 `—` 兜底，不出现 `null` 字面量。
- 后端不可达：列表 RSC 捕获 `serverFetch` 异常 → 空态提示（不白屏）；详情 404 → `notFound()`，5xx → 抛 Next 错误页；参与面 `CommentSection` 已有 `failed` + 重试，`BookmarkButton` 回滚乐观态并提示错误文案。
- 中文浏览器首帧仍恒 `FALLBACK`（en），挂载后升级，保持 A1 水合一致；`BookmarkButton`/`CommentSection`/`CommentForm` 现有 `useState(detectLocale)` 的既有隐患本 change 不扩大处理（另立 change 登记在 `changes/README.md`）。
- A4：V22 `verified` 列沿用 `article_comments` 口径——本期无审核写入方，不得公开生产部署；与既有社区/文章 UGC 同一上线闸门。
