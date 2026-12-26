# Tasks: add-attraction-images

> 粒度：每项 ≤ 半天；顺序执行，完成即打勾。
> 每项隐含"先写失败测试再实现"（TDD），除非标注 [no-test] 并说明理由。
> 裁决依据 design.md D1–D9；判定顺序见 D3。

## 1. 数据层

- [x] 1.1 `V16__attraction_images.sql`：`attraction_images`（id CHAR36 PK、attractionId FK→attractions、
      url VARCHAR(500) NOT NULL、alt VARCHAR(200) NULL、sortOrder SMALLINT NOT NULL、
      createdAt DATETIME(3)）＋ `uk_img_attr_url(attractionId,url)` ＋
      `idx_img_attr_order(attractionId,sortOrder)`；SchemaMigrationTest 补断言（红→绿）
      — 验证：`mvn test -Dtest=SchemaMigrationTest`

## 2. 接口层（先红后绿）

- [x] 2.1 `AttractionImagesTest` 红（admin 面）：operator 门 401/403；GET 回显；PUT 整组替换
      200（服务端生成 id、sortOrder=0..n-1 重排）、空数组清空、连发两次集合收敛（幂等，
      id 重生成非复用位）；
      未知 id → 404（S5.8 统一码；"未知 id + 坏 items → 404 赢"存在性先行钉 ＋
      "未知 id + 顶层未知键 → UNKNOWN_FIELD 赢"控制器分诊恒先钉）；
      64KB → 413；`MALFORMED_REQUEST`；UNKNOWN_FIELD — 验证：新用例红态输出留档
- [x] 2.2 同测试类补校验矩阵红：>10 → `TOO_MANY_IMAGES`；url 非 https → `INVALID_IMAGE_URL`；
      url>500 / alt>200 越限；组内重复 url → `DUPLICATE_IMAGE_URL`；元素非对象；
      多违例一次报全 — 验证：红态
- [x] 2.3 实现转绿：`AdminContentController` GET/PUT `/attractions/{id}/images` ＋
      `AdminContentService`（D3 判定顺序；单事务 DELETE-then-INSERT；BodyFields/common 复用）
      — 验证：2.1/2.2 全绿
- [x] 2.4 读面 `GuidesService.detail`：`attraction` 块 `coverUrl` 后加 `images:[{url,alt}]`
      （sortOrder 升序、恒数组、不回显 id/sortOrder）；测试：PUT 后详情即时生效、
      无图 `[]`、draft 景点 404 字节一致不破 — 验证：新增读用例红→绿
- [x] 2.5 `db/seed/V17__seed_attraction_images.sql`：每景点 2–4 张 picsum 异角度、
      alt 人工整理 [no-test]（种子不进 test profile，V10 同法）
      — 验证：dev 库 `SELECT COUNT(*)` ＋ 抽查 sortOrder 连续

## 3. 契约门

- [x] 3.1 ResponseShapeWhitelistTest 详情投影 `attraction` 键序补 `images`（coverUrl 之后）；
      contract.snapshot 重生成；`mvn test` 全量绿 — 验证：全量输出 0 fail

## 4. 前端

- [x] 4.1 lib 纯函数红→绿：`galleryImages(images,nameEn)`（https 闸滤脏行、alt 空兜底
      nameEn、非数组→[]）＋ copy 双语键 `guide.gallery.*` ＋ copy.test 计数 — 验证：vitest
- [x] 4.2 详情页图集区块：非空才渲染（横滑 strip、`loading="lazy"`、零新增埋点）
      — 验证：tsc ＋ 纯函数用例覆盖渲染条件
- [x] 4.3 AdminConsole 景点表单"图集"节：行编辑 url+alt、增删、保存串 PUT images
      [no-test]（控制台交互层；写面语义已被 2.x 钉死） — 验证：tsc
- [x] 4.4 前端全量：tsc ＋ vitest 全绿 — 验证：命令输出

## 5. 性能

- [x] 5.0 [no-test] 压测豁免（design D9：PK 前缀 ≤10 行常数查询，无热路径放大）

## 9. 收尾

- [x] 9.1 `error-codes.md` 零变更确认（顶层码零新增，D5）
      — 验证：`git status` 对 `openspec/specs/error-codes.md` 零改动 ✅
- [x] 9.2 `sh scripts/check.sh` PASS
      — 验证：RESULT: PASS（含 mvn test 389 全绿 + tsc + vitest 241 全绿）✅
- [x] 9.3 活体取证（**先经用户同意**）：admin PUT 图集 → 详情聚合见 images → 前端渲染；
      违例抽样（INVALID_IMAGE_URL / 429 门复用可免——admin 桶既有）；取证数据复原
      — 验证：用户选"执行取证"。实链路（dev :8090/:3000，operator 白名单）：①无 token
      GET → 401 AUTH_REQUIRED；②Xi'an City Wall 种子 3 行回显（撇号转义
      `Xi''an` 端到端正确——V17 首启曾因未转义撇号在 dev 库炸裂，修复后 dev 重放 V17
      102 行/34 景点/sortOrder 0..2 全对）；③PUT 2 条（第二条 alt:null 保留）200 回显
      id 重生成＋sortOrder 0..1；④详情 images 只 {url,alt}、紧随 coverUrl；⑤前端页渲染
      Gallery 标题＋两图 `loading="lazy"`＋alt 兜底 nameEn（`Xi'an City Wall`）；
      ⑥违例 `http://`→INVALID_IMAGE_URL、11 条→TOO_MANY_IMAGES 均 400 fieldErrors；
      ⑦PUT 复原种子 3 行，库内 102 行不变（id 重生成属整组替换语义，内容逐字节归位）。
      QA 双服务已停 ✅
- [x] 9.4 归档：delta 合入 `specs/guides`（R9 ADDED、R2/R6 整块替换、数据结构节补 V16 表形）；
      双 README 索引同步；目录 `git mv` 入 `changes/archive/<date>-add-attraction-images/`
      — 验证：check.sh 复跑绿 ＋ 旧路径 grep 零命中 ✅（specs/guides：R2 S2.1/S2.2/S2.6 更新
      ＋ 新增 S2.8 ＋ R6 images 行 ＋ R9 全块 ＋ 数据结构"图集"行 ＋ 测试锚点/模块边界⑨/验收行；
      changes/README 进行中→（无）＋归档长条目＋R 号位段补 guides R9；specs/README guides 行）
- [x] 9.5 提交（实现与文档归档分两笔）
      — 验证：实现笔 84bc469（V16 + admin 整组替换 + 详情 images + 前端 strip，1.x–4.x）；
      文档归档笔为紧随其后的 docs(openspec) 一笔
