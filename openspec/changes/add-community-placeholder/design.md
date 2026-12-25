# Design: add-community-placeholder

## 方案概述

本期是"占位层 + 结构预留"，无核心业务逻辑。三块落地：① `V13__community.sql` 建 `community_waitlist` + `comments` + `post_tags`（复用既有 `posts`/`tags`/`users`，不动老表）；② 后端 `community` 模块提供公开 `POST /api/v1/community/waitlist`（邮箱去重）；③ 前端 `/community` 落地页 + waitlist BFF 转发，并把已存在的 home 热帖链路与 AI 转帖置灰 CTA 接成完整只读路径。热帖流、帖子只读详情、种子帖数据、AI 转帖按钮骨架均由 `add-home-feed` 交付，本 change 零重复。

## 关键决策

| 决策 | 备选 | 选择理由 |
|---|---|---|
| 社区帖表：复用 home 的 `posts`（V5） | 新建 `community_posts` / 复用 `articles`(V12) | V5 `posts` 的 `title/bodyMd/cityCode/cardId/userId/authorType(user|editor)/status(open|resolved|offline)` 与草案 §3.4 逐字段吻合；V12 `articles` 是另一套 admin 文章，其注释已论证两者不共表。重建 `posts` 会撞 `GET /api/v1/posts/{id}` 路由（`PostsController`）触发 ambiguous mapping 启动失败 |
| 详情路由：复用 `/posts/[id]` | 新建 `/community/[id]`（草案 F2 原文） | 同义双详情页会重复 home R5 的防探测三态逻辑；`/community` 留给落地页。F2 落地为 `/posts/{id}`（已在位、ISR 60s、offline/不存在/非法 id 三态 404 一致） |
| `comments`/`post_tags`：本期建 | 下期随 CRUD 建 | 草案 F3 明确"下期无需 ALTER"；`posts` 已带 `idx_hot`、已上线，下期再 `ALTER` 属线上变更。本期建表零读写方、零风险 |
| `comments` 扁平（无 parentId） | 预加 `parentId` 支持楼中楼 | 严格依 §3.4（其 comments 无 parent 字段）。**开放问题**：下期"评论与回复"若要 thread 回复，可能仍需 `ALTER ADD parentId`——是否现在就预加，请用户定夺（见下"边界"） |
| waitlist 去重：DB 唯一索引 | 应用层先查后插 | 唯一索引 `uq_waitlist_email` 兜并发正确性；应用层查重仅作"新/旧"返回值的快路径。捕获 `DuplicateKeyException` 归一为幂等成功，不冒 500 |
| home R5 处置：保持、不下线 | 按 R5/S5.3 社区接管即下线 | 本期不含帖子接口（占位），不接管 R5；其"社区接管后下线"延后至下期社区 CRUD change，届时以 MODIFIED/REMOVED 处理 |

## 数据/接口形状

### `V13__community.sql`（DDL，风格沿用仓库 database-conventions）

```sql
CREATE TABLE community_waitlist (
    id        CHAR(36)     NOT NULL,              -- UUIDv7
    email     VARCHAR(254) NOT NULL,              -- RFC 上限内；utf8mb4 下唯一索引 <3072 字节
    createdAt DATETIME(3)  NOT NULL COMMENT 'UTC',
    PRIMARY KEY (id),
    UNIQUE KEY uq_waitlist_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE comments (                            -- 本期无读写方，为下期 CRUD/评论预留
    id        CHAR(36)    NOT NULL,
    postId    CHAR(36)    NOT NULL,
    userId    CHAR(36)    NOT NULL,
    bodyMd    MEDIUMTEXT  NOT NULL,                -- 映射草案 §3.4 的 body（沿用仓库 md 列名/类型）
    verified  TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '此答案已被楼主确认',
    createdAt DATETIME(3) NOT NULL COMMENT 'UTC',
    updatedAt DATETIME(3) NOT NULL COMMENT 'UTC',  -- 下期编辑需要，故本期建，避免 ALTER
    PRIMARY KEY (id),
    KEY idx_comment_post (postId, createdAt),      -- 下期按帖取评论主路径
    CONSTRAINT fk_comment_post FOREIGN KEY (postId) REFERENCES posts (id),
    CONSTRAINT fk_comment_user FOREIGN KEY (userId) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE post_tags (                           -- 复用 V3 tags，形状对齐 attraction_tags
    postId CHAR(36) NOT NULL,
    tagId  CHAR(36) NOT NULL,
    PRIMARY KEY (postId, tagId),
    CONSTRAINT fk_pt_post FOREIGN KEY (postId) REFERENCES posts (id),
    CONSTRAINT fk_pt_tag  FOREIGN KEY (tagId)  REFERENCES tags (id),
    KEY idx_pt_tag (tagId)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
```

### waitlist 端点

```
POST /api/v1/community/waitlist        # 公开，无 auth；写请求经 BFF 挂 x-bff-client
req : {"email":"traveler@example.com"}
201 : {"code":"OK","message":"success","data":{"alreadyOnList":false}}   # 新入表
200 : {"code":"OK","message":"success","data":{"alreadyOnList":true}}    # 去重命中（幂等）
400 : {"code":"VALIDATION_FAILED","fieldErrors":[{"field":"email"}]}      # 缺失/格式非法/超 254
400 : {"code":"UNKNOWN_FIELD", ...}                                        # body 含未知字段（沿用 articles POST 口径）
400 : {"code":"MALFORMED_REQUEST"}                                         # JSON 解析失败
```
`data` 不回显 email 或任何隐私字段；仅返回幂等标志。成功封套沿用全站 `{code,message,data}`。

### JPA 注意（dev `ddl-auto=update`）

`WaitlistEntity` 必须与 V13 逐列 `columnDefinition` 对齐（`email VARCHAR(254)` + 唯一约束），否则 `update` 会按实体默认改表——沿用 `PostEntity`（content/status 补 `columnDefinition`）的教训。`comments`/`post_tags` 本期无实体、无写入方（纯 DDL）。

## 新增依赖（如有）

无。仅复用既有 Spring/JPA/JdbcTemplate、`SlidingWindowRateLimiter`、Next.js/BFF、`lib/markdown` 渲染。

## 边界与失败模式

- **邮箱输入**：trim 后为空/全空白 → `VALIDATION_FAILED`(field=email)；含前导/尾随空格 → 归一后入库；长度 >254 → `VALIDATION_FAILED`。
- **并发同邮箱**：两请求同时到，其一 `INSERT` 成功、另一撞唯一键 → 捕 `DuplicateKeyException` 返回 200 `{alreadyOnList:true}`，两请求都不 5xx。
- **限流**：公开 POST 挂公开写桶（沿用 `contentWriteLimiter` 量级或新建 `waitlistLimiter`），超限 429 `RATE_LIMITED`，防灌表。
- **comments/post_tags 无本期写入方**：不暴露任何读写端点；仅 `SchemaMigrationTest` 逐列断言结构。
- **threaded 回复（开放问题）**：`comments` 按 §3.4 建为扁平表。若下期"评论与回复"需楼中楼，需 `ALTER ADD parentId`——与 F3"无需 ALTER"存在张力。默认依 §3.4 不预加；**若用户希望本期即支持 thread，请批准时说明，将预加 `parentId CHAR(36) NULL` + `KEY idx_parent`**。
