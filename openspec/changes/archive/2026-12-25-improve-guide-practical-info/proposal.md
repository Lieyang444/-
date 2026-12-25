# Proposal: improve-guide-practical-info（补 MVP 模块二 F4「实用信息卡」缺口）

> 来源：2026-12-25 对模块二的逐条复验。裁决依据见 `openspec/drafts/attraction-guides/spec.md` D17/D18/D19
> （F4 是唯一未完整达成的 P0 验收；D20 显示 F5 的 `lastVerifiedAt` 疑点属误判，不在本 change 范围）。

## Why（为什么现在做）

MVP 模块二 F4 的字面口径是「交通/开放时间/票价按结构化表格展示 AND 数据来自攻略表结构化列而非正文解析」。
现状：开放时间有 `attractions.openHours`（JSON，≤7 项）、票价有 `ticketPriceNote`（VARCHAR 200），但

- **交通根本没有列**——地铁线/站名只写在 `bodyMd` 的「Getting in」段里（34 篇种子都有）。游客要在正文里找
  「Metro Line 1 to Tiananmen West」，运营也无法单独校对一条交通信息；
- 详情页把开放时间渲染成 `<ul>`、票价渲染成一行 `<p>`，F4 要求的「表格」没有；
- `lat`/`lng` 已入库、已进 DTO（R2 S2.1），但详情页不显示，草案指定的替代路径（复制地址 ＋ 打开高德网页版
  外链）完全没落地——页面连"我在哪儿"都给不出；
- admin 连 `openHours` 都改不了（API 支持，控制台无控件）：现有开放时间只有种子数据能填，运营改不动。

不修的后果：F4 长期挂着"看起来有、实际靠正文"的状态，交通信息改一次要重排整篇 Markdown，
且 RAG 侧同一条交通信息以正文 chunk 存在、结构化侧不存在，两边永远对不上。

## What Changes（改什么）

- **数据层**：`attractions` 新增 `transport` JSON 列（迁移 `V9__transport.sql`，`NULL` 允许，形状
  `[{mode,line,station,note}]`；`mode ∈ {metro,bus,ferry,train,taxi,walk,other}`）。
- **接口层**：详情 DTO `attraction` 增 `transport`（读侧 NULL 归一为 `[]`，与 S2.6 同规则）；
  R6 校验矩阵增一行（≤6 项、`line`/`station` ≤80 码点、`note` ≤200 码点、`mode` 非法 → 400 `VALIDATION_FAILED`）。
- **详情页**：新增「Getting there」区块，交通/开放时间两张 `<table>`；基础信息行显示坐标（6 位小数）
  ＋「Copy address」＋「Open in Amap」（`https://uri.amap.com/marker?position=<lng>,<lat>` 纯静态外链，
  不引 SDK、不申请 key）。
- **admin 控制台**：景点表单补 `openHours` 与 `transport` 两个 JSON 编辑控件（与现有字段同形态，
  提交前本地预检形状，后端仍是唯一权威）。
- **种子回填**：34 篇种子的「Getting in」人工整理成 `transport` 值（分两批，见 tasks 4.x）。
  **不写正文解析器**——解析器会随措辞漂移，且让同一信息同时以正文与结构体两种形态进 RAG chunk 造成自引用。
  落地位置为实现期更正：写在**新种子文件 `db/seed/V10__seed_transport.sql`**（34 条 UPDATE）而非原计划的
  「V4 的 INSERT 增列值」——Flyway 按版本号排序，V4（种子）早于 V9（加列）执行，在 V4 里写 `transport`
  列值会让空库首启直接失败；两者同处 `db/seed`，dev-only 位置隔离不变。

## 非目标（明确不做什么）

- 多票种票价表（成人/学生/夜场）：要先定 `ticketPriceNote` 的数据模型替换，会破既有 ≤200 码点契约，另案。
- 地图 SDK/内嵌地图/坐标逆地理编码：草案明确 Out-of-Scope，只用外链。
- 交通字段多语言：全站英文站（A1），交通文案随英文站只存英文（`nameZh` 那套中文机制不适用于本列）。
- AI 生成 checklist（D4）、向量存储换 ANN 索引（D5）、`lastVerifiedAt` 语义改动（D20）。
- 不做"transport 为空时从正文回退抽取"的兼容路径：为空就整块不渲染，避免两套真相。

## 影响面

- 受影响 specs/capability：`specs/guides`（MODIFIED R2 S2.1 ＋ 新增 S2.7；MODIFIED R6 校验矩阵）。
- 受影响代码/系统：`backend/.../db/migration/V9__transport.sql`、`guides/GuidesService`（详情 DTO/归一）、
  `guides/AdminContentService`（POST/PATCH 白名单＋校验）、`frontend/src/app/attractions/[slug]/page.tsx`、
  `frontend/src/components/AdminConsole.tsx`、  `frontend/src/lib/copy/{en,zh}.ts`（新增文案键；键集由 `frontend/tests/copy.test.ts` 钉 en/zh 同键）、
  `backend/src/test/java/.../guides/{GuidesQueryTest,AdminGuidesTest}.java`、种子回填脚本 `db/seed/V10__seed_transport.sql`（34 条 UPDATE，V4 正文原样不动）。
- 风险与回滚：
  - 新增列可空、不改既有列 → 回滚只需 `ALTER TABLE attractions DROP COLUMN transport` ＋ 回退前端（前端对缺失列
    走可选链，旧前端读新库无影响）；
  - 详情走 ISR 60s，发布后最长 1 分钟才见新块，与 F5 口径一致，不额外处理；
  - 种子回填是人工数据活，写坏会影响 AI 检索引用（transport 不入索引，只入 DTO——正文未删，故检索面不变）：
    故**本 change 不删正文里的「Getting in」段**，结构化列是补充而非替代，回填错了也不会丢语料；
  - admin JSON 控件放错形状会被 400 挡住，最坏是运营编辑失败，无数据损坏面。

## 批准

- [x] 用户已审阅本 proposal 与 tasks.md，同意进入实现（2026-12-25 批准）
