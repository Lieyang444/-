# Proposal: add-attraction-relations

## Why（为什么现在做）

用户指令"开发景点模块后端"给出字段与能力清单。逐条对照 guides 能力现状（`specs/guides` R1–R9）：

| 需求项 | 现状 | 结论 |
|---|---|---|
| name（必填）/ nameZh | `nameEn` NOT NULL 1–120cp / `nameZh` 可空，V3 已有 | 已满足（**不改名**：现行契约字段名为准） |
| coverImage / gallery(图片集) | `coverUrl`（V3）/ `attraction_images`（V16 + R9 整组替换） | 已满足 |
| tags(标签) / cityId(必填) / status | `attraction_tags` / `cityCode` NOT NULL FK→cities / draft·published·offline | 已满足 |
| 列表（分页 + 城市筛选） | R1 cursor ≤20/页 + `city=`（另有 `tag=`） | 已满足 |
| **description** | 无此列（详情从正文 bodyMd 直接开始，无导语位） | **真缺口** |
| **列表排序** | 恒 `publishedAt DESC, id DESC`，无 `sort=` | **真缺口** |
| **景点↔帖子 多对多** | 零关联（`post_favorites` 等全部只挂用户↔帖子） | **真缺口** |
| 排行榜（评分/热度/收藏 Top N） | 评分/收藏全不存在（guides spec 明确 Out-of-Scope）；热度仅首页 R3 内嵌 Top10 | 缺口，**另立 change 2** |

用户已裁决（AskUserQuestion"拆两笔顺序推（推荐）"）：本 change 先做**关联表 + 双向投影 + sort 扩展 + description**，
评分/收藏/榜单端点整体让位 `add-attraction-engagement`（需要新聚合面与新表族，塞进本笔会把
两个互不依赖的域绑在一次评审里）。

## What Changes（改什么）

- 新表 `attraction_posts`（V18）：景点↔帖子多对多关联表，复合主键 + 每景点位内 `sortOrder`；
  同迁移给 `attractions` 加 `description VARCHAR(300) NULL` 短导语列。
- admin 新增 `GET/PUT /api/v1/admin/attractions/{id}/posts`：**整组替换**语义
  （R9 图集 / home recommend-slots 先例，design D2），挂链唯一入口在景点侧。
- 景点详情（R2）聚合新增末键 `relatedPosts: [{id,title,publishedAt}]`（帖公开可见集单源口径）；
  帖子详情（home R5）新增 `attractions: [{slug,nameEn,cityCode}]`（published 景点 + 挂链时间序）——双向读投影。
- admin 景点创建/PATCH 接受 `description`（≤300 码点可空）；详情 `attraction` 块 `nameZh` 后新增该键。
- 列表新增可选 `sort=publishedAt(缺省)|nameEn`（design D5，community R13 先例：参数名=响应字段名）；
  缺省路径排序与游标**逐字节不变**，在途游标不作废。
- dev 种子（db/seed V19）：34 篇 description 人工整理 + 与 V6 种子帖互挂关联（V10/V17 同法）。

## 非目标（明确不做什么）

- **评分/收藏/榜单端点不做**：`attraction_ratings`、`attraction_favorites`、
  `GET /api/v1/attractions/rankings` 与聚合排序（pv/rating/favorite）全归 change 2
  `add-attraction-engagement`（本期 guides Out-of-Scope 条款不动，届时整块翻案）。
- **前端零改动（后端 only，用户指令原文"开发景点模块后端"）**：详情页不渲染 relatedPosts、
  AdminConsole 不做关联编辑器与 description 输入框、列表页不加 sort 控件——API 先行，
  前端另立小改（add-community-engagement 后端 only 先例）。
- 不做帖子侧写端点：关联唯一写面=景点侧整组替换；帖页 `attractions` 只读投影。
- 不做帖下线级联清链：offline 帖的行留存，读面谓词隐藏（design D2）。
- 不改名、不迁移既有字段（name→nameEn、cityId→cityCode、coverImage→coverUrl 按现行契约）。

## 影响面

- 受影响 specs/capability：`specs/guides`（ADDED R10 关联 + ADDED R11 排序；MODIFIED R2 聚合形状、
  R6 校验矩阵）+ `specs/home`（MODIFIED R5 帖详情投影）。
- 受影响代码/系统：`V18__attraction_relations.sql`（新表 + 加列）、guides 包
  （AdminContentController/Service、GuidesService.detail、GuidesController/GuidesService.list、
  common/CursorService 加字符串排序键变体）、home 包 PostsController（R5 投影）、
  ResponseShapeWhitelistTest、contract.snapshot/OpenAPI、SchemaMigrationTest；
  dev 种子 `db/seed/V19__seed_attraction_relations.sql`。
- 风险与回滚：纯加表加列 + 响应加键，零既有键语义变更；回滚=读面键消失（前端未消费，无感）、
  表留存。快照 + 白名单双门兜键序；游标 5 段黄金串用例兜兼容性（新变体只在 sort≠缺省时启用）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现
  （2026-12-26 用户指令"目的：开发景点模块后端"＋范围裁决 AskUserQuestion 选
  "拆两笔顺序推（推荐）"：先 add-attraction-relations，后 add-attraction-engagement）
