# Proposal: add-post-list-sorting

## Why（为什么现在做）

需求清单第 3 条（列表排序）与第 4 条（遵循 api/database conventions）是
`add-post-list-stats-pagination`（R12，已归档 2026-12-26）的直接后续：R12 交付了
`GET /api/v1/posts` 的投影、三实时计数与游标/offset 双分页，但排序**恒为**
`publishedAt DESC, id DESC`——"最新发布"一种。需求还点名两种榜单式排序
（`upVoteCount DESC` 最多点赞、`commentCount DESC` 最多评论），R12 刻意没做：
当时连计数本身都不存在，先把"排序基数与展示值同源"的事实源立住，排序才有可信对象。
现在 R12 的三计数与"谓词常量抽一份"（R12 tasks 2.4）已就位，本 change 只做"换 ORDER BY"
这一件事，是清单上剩下的最小自然切片。

第 4 条在仓库里的对应物是既成契约而非新工程：「api-conventions 分页响应格式」即
`specs/api-contract` 的成功封套 + R12 五键容器（本 change **零形状改动**，契约门只应
多看见一个查询参数）；「database-conventions Repository 查询规范」即既有 JdbcTemplate
手写 SQL + 谓词常量单源 + 按页批量聚合的现行风格（design D3/D4 落字）。

## What Changes（改什么）

- `GET /api/v1/posts` 新增 `sort` 查询参数，取值恰 `publishedAt`（缺省）| `upCount` |
  `commentCount`，方向恒 DESC；聚合排序破平位恒 `publishedAt DESC, id DESC`。
  非法值 400 `VALIDATION_FAILED`（`fieldErrors[].field="sort"`），**零新错误码**。
- 聚合排序走 SQL 派生表：`LEFT JOIN (SELECT postId, COUNT(*) … GROUP BY postId)` +
  `ORDER BY COALESCE(cnt,0) DESC`，谓词与每页三计数展示聚合**引用同一份常量**——
  按什么排就按什么显示，排序基数与展示值出自同一条事实源。**零迁移**：不加计数物化列、
  不碰 V5 静态 `replyCount`。
- **游标只在默认排序下有效**：`cursor` × 聚合排序 → 400 `INVALID_CURSOR`（与跨面复用同一
  机理同一文案：`(publishedAt,id)` 坐标在聚合序上无意义，不静默降级 offset）。聚合排序
  只支持 offset，其响应 `nextCursor` 恒 `null`（本排序无游标位，不发假坐标）。
- 默认排序逐字节不动：现 SQL 与游标绑定槽 `("posts","")` 均不改，在途游标不作废，
  R12 `PostsFeedTest` 既有用例一字不改仍绿。
- 前端仅两处：`lib/posts.ts` 的 `postsFeedQuery` 加可选 `sort`（缺省不发参）；
  BFF 路由**零改动**（`forward` 原样透传 `url.search`，加用例把"sort 透传"钉进测试）。

### 对需求原词的三处口径（全部沿用既有裁决，非新偏离）

1. 默认排序键 `createdAt` → `publishedAt`：R12 裁决①（批量种子令 12 行 `createdAt` 全同刻，
   以它排序顺序实际全由 `id` 决定、与列表显示的日期不同向）。
2. `upVoteCount` → `upCount`：R12 裁决②（计数名沿用后端既有 `upCount/commentCount/favoriteCount`）。
3. `sort` 取值直接用响应字段名（`publishedAt/upCount/commentCount`），不另起
   `newest/mostLiked/mostCommented` 第三套名——"按什么排、按什么显示、参数叫什么"同一事实源。

## 非目标（明确不做什么）

- **不做计数物化列 / 计数器表**：现库 12 行、编辑型内容，全表派生表聚合一次毫秒级；
  物化列要背写侧一致性（投票/软删四个入口各多一笔）与回填迁移，等性能证据再加（design D4）。
- **不给聚合排序做游标**：不把 `CursorService` payload 从五段扩成六段（那是 S12.11
  逐字节兼容承诺的东西），也不把票数塞进绑定槽（槽义是"面绑定"，塞可变排序值会在每次
  投票后作废在途游标）。design D2。
- 不做前端 `/posts` 列表页与排序切换 UI（R12 同口径：本 change 只交付可测的读面与
  BFF/lib 管线，页面是后续项）。
- 不动首页 `hotPosts` 榜（home R4/R5 自带 Top N 缓存语义）、不动 `articles` 列表
  （articles 参与面缺失，已登记 `changes/README.md` 后续项）、不加第 4 种排序（收藏数榜
  需求未点名，`favoriteCount` 谓词常量已在位，真要加是本 change 的镜像操作）。
- 不改响应封套/列表项形状、不加错误码/限流桶/配置项、不引依赖。

## 影响（specs / 代码 / 门禁）

- `specs/community`：ADDED R13（S13.1–S13.10）+ MODIFIED R12 两处（排序句改"默认排序"、
  游标适用范围限定默认排序）。
- 后端：`PostsFeedService`（sort 白名单解析 + 派生表 SQL + ORDER BY 常量）、
  `PostsFeedController`（`@RequestParam sort`）。`SecurityConfig`/`Paging`/`CursorService`
  /三个 Repository 计数查询零改动。
- 契约：`contract.snapshot.json` 重生成，差集只应有 `/api/v1/posts` 的 `parameters` +1
  （`paths`/`operations` 不变）；`ResponseShapeWhitelistTest` 键集钉死不动（S13.9）。
- 前端：`lib/posts.ts` + `tests/posts.test.ts`、`tests/posts-feed-bff.test.ts` 增量用例。
- `error-codes.md`：`INVALID_CURSOR` 适用面行补一句"聚合排序 × 游标组合拒绝（R13）"；
  `VALIDATION_FAILED` 行不动（`field=sort` 只是新字段值）。

## 批准

- [ ] 用户已批准本提案（含三处口径沿用与"聚合排序仅 offset、游标限默认排序"两项裁决）
