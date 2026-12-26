# Design: add-post-list-sorting

## D1 `sort` 词表 = 响应字段名，缺省即 R12

取值 `publishedAt | upCount | commentCount`，非法值 `VALIDATION_FAILED field=sort`。
白名单在 `PostsFeedService` 内解析成内部枚举（三常量），Controller 只透传原始串——
校验和取数在同一处，错误文案的构造走 `Paging` 同款 `fieldErrors` 封套。
缺省/`publishedAt` 走 R12 现 SQL 一个字符不改；这既是零漂移（S13.1 由既有用例一字不改
来钉），也让"新代码坏了默认排序"这种事故在旧用例上当场红。

## D2 聚合排序只做 offset；游标限默认排序

游标是**该排序全序上的坐标**。`(publishedAt, id)` 坐标只对默认全序有意义：拿它去
`ORDER BY cnt DESC, publishedAt DESC, id DESC` 上开 WHERE，写出来的比较式是
`(cnt, publishedAt, id) < (?,?,?)`——第三元组要进游标，而 `CursorService` payload 是
五段定长（S12.11 承诺逐字节兼容的正是它），塞进绑定槽则是把"面绑定"当"排序状态"用，
每次投票作废一批在途游标。两个方向都要动已经签字的兼容面，收益却只是给榜单翻页——
而榜单语义 MVP 已给口径（「每榜固定 Top N」，S13.8）：不承诺跨请求快照一致。
故聚合排序 × 游标 = 400 `INVALID_CURSOR`（与跨面复用同一判词：**用法错误不伪装成
数据结束**，不降级 offset——降级等于把指针错误静默变第一页）；聚合排序响应
`nextCursor` 恒 `null`（S13.6：NULL 在此是"本面不发游标"，与 S12.5 的"到底"共用一个
`null` 是有意的从简——消费方区分两者的工具是自己发的参数，不是响应；若要显式区分
就得给容器加第六键，那是契约漂移，明确不做）。

## D3 排序基数 = 展示值 = 详情页计数：谓词常量单源

`upCount` 排序 SQL：

```sql
SELECT p.id, p.title, p.bodyMd, p.publishedAt
FROM posts p
LEFT JOIN (SELECT postId, COUNT(*) AS cnt FROM post_votes
           WHERE value = 'up' GROUP BY postId) v ON v.postId = p.id
WHERE p.status <> 'offline'
ORDER BY COALESCE(v.cnt,0) DESC, p.publishedAt DESC, p.id DESC
LIMIT ? OFFSET ?
```

`commentCount` 版把派生表换成 `comments` + `parentCommentId IS NULL AND deletedAt IS NULL`。
两段的谓词字面量 SHALL 引用 R12 tasks 2.4 抽出的常量（`UP_VALUE`、顶层未删谓词），
全仓第三份同义 SQL 不允许出现——这是 S13.2"按 2 排必显示 2"的全部实现成本，
其余交给既有每页三计数聚合与详情侧共用同一常量的事实。
`total` 仍是同 WHERE 的 `COUNT(*)`（排序不换可见性，S13.4）。

## D4 不物化计数列

12 行现库上全表派生表聚合是 O(全表) 每请求，编辑型内容量级（攻略站帖量，百级封顶）
离需要索引化计数列很远。物化的代价现在就付：投票 PUT/DELETE、评论发布、软删四个写入口
各要加一笔原子更新 + 回填迁移 + 一致性兜底——为一个不存在的问题预付复杂度。
触发条件写死在这里：单页聚合 SQL p95 > 50ms 或帖量过万，再立 change 上 `upCountCache`
类物化列。

## D5 两码分界：值错走校验，位错走游标

非法 `sort` 值是**参数值错** → `VALIDATION_FAILED`（与 `page=abc` 同族，指到字段）；
合法游标 × 聚合排序是**游标用错了地方** → `INVALID_CURSOR`（与签名不符/跨面复用同族，
四成因同一码同一文案的先例就在 S12.6）。分界标准一句话：客户端不看游标内容就判得出的
错，归校验；必须理解游标语义才犯的错，归游标码。`INVALID_CURSOR` 的 `error-codes.md`
适用面行补记本组合，不新增行。

## D6 BFF 零改动的证明方式

`forward` 拼 `url.search` 原样上行（R12 建路由时已在注释钉死），`sort` 天然透传。
"零改动"不能靠嘴说：`posts-feed-bff.test.ts` 加一条 `?sort=upCount&size=5` 上游 URL
断言，把这条免费通道钉进门禁——下次谁给这条路由加参数白名单，测试会问为什么。
