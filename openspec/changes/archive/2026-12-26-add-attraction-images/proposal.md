# Proposal: add-attraction-images

## Why（为什么现在做）

景点详情的视觉面目前只有一张外链 `coverUrl`（单 `<img>`，`frontend/src/app/attractions/[slug]/page.tsx:117`），
境外用户决策链的第一环——"这地方到底长什么样"——只有 800×400 一张 picsum 占位。
attractions 表其余实用信息面（交通/证件/支付/核验时间）都已闭环，唯独图集缺失，
列表卡与首页卡也都被迫共用这一张封面。图集是 guides 能力内性价比最高的补块：
纯加表 + 一个整组替换端点 + 一个详情页区块，零迁移既有数据、零既有契约破坏。

## What Changes（改什么）

- 景点详情聚合的 `attraction` 块新增 `images: [{url, alt}]`（sortOrder 升序，无图 `[]`）；
  详情页在封面下新增图集区块（非空才渲染，与 Getting there 同等待遇：零新增埋点）。
- admin 新增 `GET/PUT /api/v1/admin/attractions/{id}/images`：**整组替换**语义
  （home recommend-slots 先例，design D3），sortOrder 服务端按数组序重排。
- AdminConsole 景点表单增"图集"行编辑器（url + alt，增删排序即数组序）。
- 新表 `attraction_images`（V16）+ dev 种子（db/seed V17，人工整理每景点 2–4 张异角度图）。

## 非目标（明确不做什么）

- 不做二进制上传/对象存储：沿用外链 `coverUrl` 先例（design D1/D2；qa 的 LONGBLOB+vision
  通道是 QA 域专属裁决，不适用内容图，见 D2）。
- 列表/首页投影零改动：卡片仍用 `coverUrl`，真图选优另立 change。
- 不做评价/收藏、搜索、地图页——它们是本提案上游讨论的 2–4 号位，各自独立成 change。
- 不做图片裁剪/尺寸变体；alt 兜底文案在前端，不落库派生。

## 影响面

- 受影响 specs/capability：`specs/guides`（ADDED R9；MODIFIED R2 聚合形状、R6 校验矩阵）
- 受影响代码/系统：`V16__attraction_images.sql`、guides 包（AdminContentController/Service、
  GuidesService.detail）、ResponseShapeWhitelistTest、contract.snapshot、
  `frontend` 详情页 + AdminConsole + lib 纯函数 + copy 双语键
- 风险与回滚：纯加表加键，回滚=下线区块渲染 + 表留存（无破坏性迁移）；快照与白名单
  双门兜住键序漂移。外链图挂了走既有 `onError` 不渲染语义（与 cover 同闸）。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现
  （2026-12-26 用户指令"按照你的建议提交并实现"——即批准上游分析的 1 号位并直接开工）
