# Spec delta: add-post-list-stats-pagination → community

## ADDED Requirements

### Requirement: R12 帖子列表读面：游标/offset 双分页 + 三个实时计数

系统 SHALL 提供 `GET /api/v1/posts` 作为社区帖的列表读面：匿名可访问，只出 `status <> 'offline'`
的帖，排序恒为 `publishedAt DESC, id DESC`（`id` 是 `DATETIME(3)` 撞值时的确定破平位）；列表项在
既有帖列表投影（`postId/title/excerpt/publishedAt`）之上 SHALL 追加三个实时聚合计数
`commentCount`（顶层且未软删的评论数，与 R7 顶层列表逐条件同口径）、`upCount`（`value='up'` 的票数，
与 R9 一人一行同口径）、`favoriteCount`（`post_favorites` 内该帖的行数，与 R10 同一事实源），三者
SHALL 为数字且无值时为 `0`（SHALL NOT 为 `null` 或缺键）。列表项 SHALL NOT 含 V5 静态种子列
`replyCount`（与实时 `commentCount` 并排等于让读者挑一个错的去读），也 SHALL NOT 含 `authorType`、
`downCount` 或 `bodyMd`。分页 SHALL 同时支持游标模式（`cursor` + `size`）与传统 offset 模式
（`page` + `size`）：游标 SHALL 复用 `common/CursorService`（HMAC-SHA256 签名 + 规范 base64url 校验
+ 15min 过期 + 绑定槽，本端点两槽固定为 `("posts","")`），篡改 / 非规范编码 / 过期 / 跨面复用一律
400 `INVALID_CURSOR`；`size` 缺省 20、超上限 **100 钳制**（不报错），`page`/`size` 非法值走
`VALIDATION_FAILED`；本端点 SHALL NOT 改变评论/回复/我的收藏三个既有分页的 50 上限。响应 SHALL 走
成功封套 `{code,message,data}`，`data` 为 `{list,total,page,size,nextCursor}`。本端点不新增表、列、
索引、错误码、配置项或限流桶。

> 排序键取 `publishedAt` 而非需求原词 `createdAt`：现库 12 行 `posts` 的 `createdAt` 全部等于同一刻
> （`2026-12-24 04:00:00.000`，批量种子），以它排序则游标首槽恒为常量、顺序实际全由 `id` 决定，
> 而列表显示的日期只有 `publishedAt` 在变——排序与显示不同向即"看起来乱序"。用户已裁决改 `publishedAt`。

#### Scenario: S12.1 游客首屏（offset 默认参数）
- **WHEN** 未携带任何凭据 `GET /api/v1/posts`
- **THEN** 返回 200（`PERMIT_ALL_GET` 里的 `/api/v1/posts/*` 按 Ant 语义匹配不到零尾段路径，本路径
  须自行登记为公开读，漏登记即 401）；`data` 恰为 `{list,total,page,size,nextCursor}`、`page=1`、
  `size=20`；每个列表项恰含 `{postId,title,excerpt,publishedAt,commentCount,upCount,favoriteCount}`
  七键，`excerpt` 与热帖流 R4 同为 `HomeService.excerpt` 的 160 码点口径

#### Scenario: S12.2 三个计数与详情/明细逐条件同口径
- **WHEN** 某帖有 3 条顶层评论（其中 1 条挂了 2 条回复、另 1 条已软删）、2 人投 `up`、1 人投 `down`、
  4 人收藏，随后读列表
- **THEN** 该帖项为 `commentCount=1`（3 顶层 − 1 软删；回复不计入顶层数，与 R7 列表条数一致）、
  `upCount=2`（`down` 不并入）、`favoriteCount=4`；同数据下 `GET /api/v1/posts/{id}` 的
  `commentCount`/`upCount` 与列表项相等（同一份谓词，两份实现迟早漂）

#### Scenario: S12.3 offline 帖对外不存在
- **WHEN** 库内 5 帖有 1 帖转 `offline`，读列表任意一页
- **THEN** `list` 不含该帖且 `total=4`（与详情 R5 的 offline→404 同向：下线即对外不存在）

#### Scenario: S12.4 游标翻页与 offset 逐条同序、不重叠不漏项
- **WHEN** 同一数据集上先 `GET /api/v1/posts?size=5` 取到 `nextCursor`，再 `GET /api/v1/posts?cursor={c}&size=5`，
  并与 `GET /api/v1/posts?page=2&size=5` 对比
- **THEN** 游标页与 `page=2` 页的 `postId` 序列逐项相同，且与首页 `postId` 无交集
  （`publishedAt DESC, id DESC` 是唯一全序；两列复合是为撞值处有确定性破平位，单列游标在撞值处
  必跳行或重行）；构造两行 `publishedAt` 逐毫秒相同的帖即为此场景的钉子

#### Scenario: S12.5 到底与空页
- **WHEN** 游标已到末尾一页，或某条件下一页本就 0 条
- **THEN** 返回 200、`list=[]`（或不足 `size`）、`nextCursor=null`（不是空串、不是缺键）、
  `total` 仍为真实总数；列表端点 SHALL NOT 因"这一页空"返回 404

#### Scenario: S12.6 坏游标是用法错误，不伪装成数据结束
- **WHEN** `cursor` 签名不符、base64url 非规范编码（改尾组填充位）、已过 15min TTL，或是别的面
  （guides 的 `city/tag`、qa 的 `userId/stream`）签出的游标被复用到本端点
- **THEN** 四种成因一律 400 `INVALID_CURSOR` + 同一文案（区分成因即给探测面；该码 400 早已登记
  `error-codes.md`，本 change 零新码）；SHALL NOT 返回 500、SHALL NOT 回退成第一页或降级为 offset
  （静默回第一页会让客户端以为已翻到底，把指针错误伪装成数据结束）；"过期即回第一页重取"是
  **消费方**的处置，本 change 无前端消费方，故只登记规则不实现

#### Scenario: S12.7 cursor 与 page 同时给以 cursor 为准
- **WHEN** `GET /api/v1/posts?cursor={c}&page=3&size=5`
- **THEN** 按游标位置取页且响应 `page=null`（响应自己声明"本次不是 offset 模式"），请求不因参数
  冗余被拒；`total` 仍为真实总数

#### Scenario: S12.8 size 上限 100 钳制，非法值才报错
- **WHEN** 依次请求 `size=500`、`size=0`、`size=abc`、`page=0`
- **THEN** `size=500` 返回 200 且实际 `size=100`（钳制而非拒绝）；后三者各返回 400 `VALIDATION_FAILED`
  且 `fieldErrors[].field` 分别为 `size`/`size`/`page`（与 R7/R10.3 分页参数逐字同码同文案）；
  评论/回复/我的收藏三个分页读面的 50 上限不受影响

#### Scenario: S12.9 计数按页批量取，不逐行发 SQL
- **WHEN** 一页返回 100 条
- **THEN** 三个计数仍逐条正确（本页有帖但无票/无藏/无评论的补 `0`），且取数按本页 `postId` 集合以
  `WHERE postId IN (…) GROUP BY postId` 各一条聚合完成（逐帖调用详情用的单帖聚合 = 一屏 300 枪，
  会把公开读桶当场打穿）

#### Scenario: S12.10 限流与可缓存性同详情口径
- **WHEN** 同一 IP 在一分钟内打满 `contentReadLimiter`（120/min，登录态键为 `u:<sub>`）
- **THEN** 返回 429 `RATE_LIMITED` + `Retry-After`；正常响应带 `Cache-Control: public, max-age=0,
  s-maxage=60`，即**接受**计数最长陈旧 60 秒（写侧刚投票后刷列表可能是旧数，换取 CDN 可缓存）

#### Scenario: S12.11 游标机制收敛对 guides 与 qa 零行为变化
- **WHEN** HMAC 游标机制从 `guides/GuideCursorService` 与 `qa/ChatCursorService` 两份逐字重复
  提到 `common/CursorService`（两个不透明绑定槽，payload 五段结构不变）
- **THEN** 同一绑定下新代码签出的游标与旧实现**逐字节相同**，部署不会作废在途游标；guides 列表
  翻页与 qa 会话/消息翻页的既有集成用例一字不改保持全绿

#### Scenario: S12.12 测试锚点与门禁
- **WHEN** 执行 `scripts/check.sh`
- **THEN** `community/PostsFeedTest`（七键形状、三计数同口径与补 0、offline 剔除、游标↔offset 同序
  等价、撞值破平、到底、`size` 钳制与非法值分流、既有三分页仍 50）、`common/CursorServiceTest`
  （原 `guides/GuideCursorTest` 四条往返/过期/绑定/篡改原样搬位，全绿即零行为变化）全绿；
  `contract/ResponseShapeWhitelistTest` 钉住列表项七键与容器五键的精确键集，`contract.snapshot.json`
  的 paths 与 operations 各 +1；`frontend/tests/posts-feed-bff.test.ts` 钉住 BFF 登记的 `auth:false`、
  零尾段路径与查询串透传

## MODIFIED Requirements

（无——`home` R5 详情、`community` R7/R9/R10 的形状与分页参数一律不动；`specs/guides` 与
`specs/qa` 只写游标行为不写类名，搬位不触及其条款，故无 delta）
