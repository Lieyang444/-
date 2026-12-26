# Spec Delta: home

> 仅 **MODIFIED R5**（详情响应新增关联景点投影键 `attractions`）。R1–R4、R6、R7 与 §3
> 数据结构不动；S5.2（防探测）/S5.3（定位声明）/S5.4（口径并存）逐字保留，只扩 S5.1 键集。
> 关联表 DDL 与写面归 guides R10（`attraction_posts`，V18）；本 delta 只有读面（design D3）。

## MODIFIED Requirements

### Requirement: R5 帖子只读详情 `GET /api/v1/posts/{id}`

> 归档合入时以本块整块替换 `specs/home/spec.md` 的 `### R5 帖子只读详情 ...` 一节
> （home spec 用 `### R5 …` + `S5.x` 条文体，非 Requirement/Scenario 体）。

- **S5.1 正常**：`status ∈ {open, resolved}` 的种子帖 → 200
  `{id, title, bodyMd, cardSlug?, publishedAt, replyCount, authorType, commentCount, upCount, downCount, attractions}`
  （Markdown 渲染在前端，转义规则同 guides 详情页）。
  末三个键自 `add-community-engagement` 起存在，均为**实时聚合**：`commentCount` = 该帖顶层
  （`parentCommentId IS NULL`）且未软删的评论数；`upCount`/`downCount` = `post_votes` 按
  `value` 分组的行数。三者匿名可算（不含任何"我的状态"），我的状态走
  `GET /api/v1/posts/{id}/engagement`（community R10 S10.4）。
  末键 `attractions` 自 `add-attraction-relations` 起存在：`[{slug, nameEn, cityCode}]` =
  经 `attraction_posts`（guides R10，V18）与该帖关联且 **published** 的景点（draft/offline
  景点零泄露，运营私有态不外泄），按挂链时间 `createdAt DESC, slug ASC` 决胜、LIMIT 10，
  恒为数组（无关联 `[]`，guides S2.6 数组口径同款）；生效时限随本端点既有
  `s-maxage=60`（≤60s，接受项登记——景点侧无缓存即时，帖侧不值得另开失效通道）。
- **S5.2 防探测**：`offline`、不存在、非法 id 形状 → 404 `POST_NOT_FOUND` 三者字节一致
  （不泄露"存在但下线"）。评论/投票/收藏各端点复用这三态，不新造码。
  （`attractions` 键加入后本条继续成立：404 路径不触该键。）
- **S5.3 定位声明**：本端点是"社区 P1 前静态详情页"的临时数据源（MVP F3 括号条款）；
  社区 P1 change 接管后由其帖子接口替代，本端点届时开 change 下线。
- **S5.4 `replyCount` 与 `commentCount` 的口径并存（裁决）**：`replyCount` 是 V5/V6 交付的**静态种子值**，
  热帖榜（R4）`ORDER BY replyCount DESC` 继续用它，本 change 不改列、不回填、不改排序；
  `commentCount` 是真实评论数。种子帖没有真实评论，故两者必然不等（例如 `replyCount=88` 而
  `commentCount=0`），这是已裁决的表现而非缺陷。若将来要让排序吃真实值，另立 change。
