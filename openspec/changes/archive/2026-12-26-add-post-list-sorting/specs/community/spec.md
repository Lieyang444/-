# Spec delta: add-post-list-sorting → community

## ADDED Requirements

### Requirement: R13 帖子列表可选排序：最新发布 / 最多点赞 / 最多评论

系统 SHALL 为 `GET /api/v1/posts` 提供 `sort` 查询参数，取值恰三个：`publishedAt`（缺省，
最新发布）、`upCount`（最多点赞）、`commentCount`（最多评论）；三者的方向恒 DESC，破平位恒为
`publishedAt DESC, id DESC`（`upCount`/`commentCount` 排序时）。`sort` 取其余值 SHALL 返回 400
`VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（既有码复用，本 change SHALL NOT 新增错误码）。
聚合排序的序 SHALL NOT 来自物化计数列或 V5 静态 `replyCount`，而 SHALL 与列表项展示值、详情
计数**同一份谓词**（`upCount`=`value='up'` 票数、`commentCount`=顶层且未软删评论数），即
**按什么排就按什么显示**。游标位置 SHALL 只在默认排序（`sort` 缺省或 `publishedAt`）下有效：
`cursor` 与聚合排序同时出现 SHALL 返回 400 `INVALID_CURSOR`（同一文案，不降级为 offset，
理由与 S12.6 跨面复用同源——游标是该排序全序上的坐标，`(publishedAt,id)` 坐标在聚合序上无意义）。
聚合排序 SHALL 只支持 offset 模式（`page`+`size`），其响应 `nextCursor` 恒为 `null`
（本排序无游标位，SHALL NOT 伪造一个看似可用的坐标）。分页封套、列表项七键、`size` 缺省 20 /
钳 100、offline 剔除与 `total` 口径 SHALL 不因本 change 改变；游标绑定槽 SHALL 不变，
部署不作废在途游标。本端点不新增表、列、索引、错误码、配置项或限流桶。

> 需求原词三处口径沿用既有裁决：默认排序键 `createdAt` → `publishedAt`（R12 裁决①：批量种子
> 令 `createdAt` 全同刻，排序与显示不同向）；`upVoteCount` → `upCount`（R12 裁决②：计数名沿用
> 后端既有口径）。`sort` 取值即响应里的字段名——"按什么排、按什么显示、参数就叫什么"三者
> 同一事实源，不另起 `newest/mostLiked/mostCommented` 第三套名。

#### Scenario: S13.1 缺省排序与 R12 逐字节一致
- **WHEN** 不带 `sort` 或以 `sort=publishedAt` 请求任意一页
- **THEN** 响应与 R12 交付形态逐字段一致（`postId` 序列、游标行为、五键/七键全不动）；
  R12 既有 `PostsFeedTest` 用例**一字不改**保持全绿——默认排序零漂移由旧用例本身钉住，
  不另写"新默认 == 旧默认"的对照用例

#### Scenario: S13.2 sort=upCount：票数降序、无票沉底、破平确定
- **WHEN** 构造 A（2 票 `up`）、B（1 票，`publishedAt` 较新）、C（无票但最新发布）、
  D（1 票，与 B 同票数），请求 `sort=upCount&size=20`
- **THEN** 序列为 A、B、D（同票按 `publishedAt DESC`，B 较新在前）、C（无票按 0 沉底，
  沉底帖不因"最新发布"插队）；每个列表项的 `upCount` 展示值即其排序基数（同一条 SQL 的
  `COALESCE(agg,0)`，SHALL NOT 出现"按 2 排却显示 1"）

#### Scenario: S13.3 sort=commentCount：顶层未删同口径
- **WHEN** 某帖有 3 条顶层评论（1 条挂 2 条回复、1 条已软删），另一帖仅 1 条顶层评论，
  请求 `sort=commentCount`
- **THEN** 前者按 `commentCount=2`（3 − 1 软删；回复不计入，与 R7/R12 S12.2 逐条件同口径）
  排在按 1 排的另一帖之前；排序聚合与每页三计数展示聚合 SHALL 引用同一谓词常量
  （单条 SQL 与整表派生表只是取数范围不同，谓词字面量 SHALL NOT 出现第二份）

#### Scenario: S13.4 offline 剔除与 total 三排序同形
- **WHEN** 同一数据集含 1 条 `offline` 帖，分别以三种 `sort` 读列表
- **THEN** 三者 `list` 均不含该帖且 `total` 同为可读帖数（WHERE 同一条，排序只换 ORDER BY；
  换排序就换可见性即"排序参数变成了权限开关"）

#### Scenario: S13.5 聚合排序拒绝游标，不降级
- **WHEN** `GET /api/v1/posts?sort=upCount&cursor={c}`（`{c}` 为任意合法游标，含默认排序签出的）
- **THEN** 400 `INVALID_CURSOR` + 与 S12.6 同一文案（组合非法是用法错误，与签名不符同形，
  不区分"是游标坏了还是排序不配"）；SHALL NOT 忽略 `cursor` 静默走 offset（那会把指针错误
  伪装成第一页）；`sort` 缺省时同一游标照常可用，**部署前后在途游标不作废**（绑定槽
  `("posts","")` 与 payload 五段结构均不动）

#### Scenario: S13.6 聚合排序 offset 页 nextCursor 恒 null
- **WHEN** `GET /api/v1/posts?sort=commentCount&page=1&size=5`（库内明显不止 5 条可读帖）
- **THEN** 200 且 `data.nextCursor=null`——本排序没有游标位，NULL 在此表示"本面不发游标"
  而非"到底"（默认排序下 null=到底 的 S12.5 语义不受影响；消费方要续聚合排序的页，
  工具是 `page`，不是从上一页响应里抠坐标）；`page=1`、`total` 仍为真实总数

#### Scenario: S13.7 非法 sort 值是校验错误，不是 500 也不是回落默认
- **WHEN** 依次请求 `sort=views`、`sort=`（空串）、`sort=upCount desc`
- **THEN** 400 `VALIDATION_FAILED` 且 `fieldErrors[].field="sort"`（与 `page`/`size` 非法值
  同码同封套）；SHALL NOT 回落到默认排序（拼错的参数静默生效为另一语义，比报错难查得多）；
  `size`/`page` 的缺省 20 / 钳 100 / 非法值分流在三排序下一致

#### Scenario: S13.8 聚合排序的跨页漂移不承诺，口径同"每榜固定 Top N"
- **WHEN** 用户在聚合排序第 1 页与第 2 页之间，某第 2 页的帖被投出一票
- **THEN** 该帖 MAY 出现在第 1 页（序真的变了）——聚合排序是榜单语义，与 MVP
  「每榜固定 Top N」同判：不承诺跨请求快照一致；`Cache-Control: public, max-age=0,
  s-maxage=60` 与默认排序同口径（计数最长陈旧 60 秒换 CDN 可缓存）

#### Scenario: S13.9 形状零漂移：契约门只该看见一个参数
- **WHEN** 重生成 `contract.snapshot.json` 并跑 `contract.*`
- **THEN** 差集仅 `/api/v1/posts` 的 `parameters` 新增 `sort`（`paths`/`operations` 计数不变）；
  `ResponseShapeWhitelistTest` 的五键/七键**一字不改**仍绿——排序改变的是行的顺序，
  不是行的形状

#### Scenario: S13.10 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `community/PostsFeedTest`（三排序序、沉底、破平、`INVALID_CURSOR` 组合拒绝、
  `VALIDATION_FAILED field=sort`、`nextCursor=null`、三排序 offline 同形）全绿；
  `frontend/tests/posts.test.ts`（`postsFeedQuery` 的 `sort` 拼串：缺省不发、显式必发）与
  `frontend/tests/posts-feed-bff.test.ts`（`sort` 查询串经 BFF 原样透传）全绿

## MODIFIED Requirements

### Requirement: R12 帖子列表读面：游标/offset 双分页 + 三个实时计数

（全文以 `specs/community/spec.md` 合流版为准，本次仅改动排序句与游标适用范围两处：）

系统 SHALL 提供 `GET /api/v1/posts` 作为社区帖的列表读面：匿名可访问，只出 `status <> 'offline'`
的帖，**默认排序**为 `publishedAt DESC, id DESC`（`id` 是 `DATETIME(3)` 撞值时的确定破平位；
可选排序见 R13，本端点的游标位置仅在默认排序下有效）；其余条款（列表项七键与三实时计数、
游标/offset 双分页、`size` 缺省 20 钳 100、五键封套、零迁移零新码零新配置零新依赖）不变。
