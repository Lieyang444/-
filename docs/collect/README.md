# docs/collect — 景点事实候选的离线采集作业

`add-attraction-fact-collection`（`specs/guides` R13/R14）的作业面。这里是**人工作业说明书 +
合规账本**，不是后端能力：后端不引爬虫、不引浏览器、不引定时任务，运行时零新依赖
（`backend/pom.xml` 与 `frontend/package.json` 零改，tasks 9.1 核对）。

## 用途边界（批准节第 ③ 点，原文口径）

- 本目录产物**只用于 dev / 演示**。公开展示需另过 A4 审核口径复核，本件不声称已复核。
- **默认来源＝官方/自证来源**（景区官网、博物馆官网、地方文旅公告）。
- 携程 `/sight/*.html` 详情页属"允许试、预期空手"的第二来源：详情页本身不在 robots 禁列，
  但 2026-12-28 实测对本机 UA / 无 Cookie 会话返回**不含业务字段的壳页**
  （渲染后 `innerText` 65,910 码点里 `开放时间`/`地址`/`门票` 各 0 次、时间串 0 次、`iframe` 0 个）。
  空手是**预期结果**，不是待修的 bug——绕过它（换 UA、造 Referer、打 `/ajax*`、加 query）不被授权。
- **`rating` 未准用**（批准节第 ⑤ 点）：第三方评分不得覆盖 `attractions.rating`（V24 人工种子分，
  下游 `GET /api/spots/ranking?type=rating` 直接消费）。它因此**不在 `accept` 的 `apply` 白名单内**
  （R14 S14.8），提交 `rating` → 400 `UNKNOWN_FIELD`。
- 采集结果**永不直接落 `attractions`**：唯一上库路径是 operator 端点
  `POST /api/v1/admin/attractions/facts/{id}/accept`，且采纳**不含自动上线**（第 ④ 点）。

## 目录约定

| 路径 | 内容 | 进 git |
|---|---|---|
| `plan.example.json` | 作业清单**样例**（来源 URL、`sourceKind`、`sourceTitle`、榜单日期、`slug`、离线 fixture） | 是 |
| `plan.json` | 操作员**实际**要跑的作业清单（在线用这份；2026-12-29 起为 TOP 清单 **19 行**，逐源可采性见 `runs/20261229T131042Z.md`） | 是 |
| `fixtures/*.html` | **合成夹具**，形状对齐真实页面，供 `--offline` 分支跑作业本身；数值是手写占位，**不得当作真实票价/开放时间** | 是 |
| `robots/<host>-<YYYYMMDD>.txt` | 每次作业**重取**的 robots 原文（先落盘再决定是否访问） | 是 |
| `snapshots/fixture/*.txt` | 后端测试用的证据文本（`ImportValidatorTest`/`AttractionFactsTest`/`ResponseShapeWhitelistTest` 引用） | 是 |
| `snapshots/<runId>/<host>__<slug>.txt` | 作业喂提取器的那一份证据文本（非整页 HTML，D4）。**注意**：`--offline` 分支也写这个目录，但内容是 fixture 渲染物 ⇒ 证据来源只能由同名 `runs/<runId>.md` 判定（已知缺陷 ②） | 是 |
| `runs/<runId>/manifest.jsonl` | 每源一行；**0 产出的源也占一行** | 是 |
| `out/<runId>/candidates.json` | 提取轨产出，只经 admin 端点导入 | 是（有产出时） |
| `out/manual-<runId>/candidates.json` | **人工**提取产出（`extractor: manual:*`），与提取轨分目录，避免 provenance 混淆 | 是（有产出时） |

`snapshotPath` 一律是**相对 `docs/collect/snapshots/` 的正斜杠路径**；后端 `SnapshotStore`
以同一根解析并做穿越防护（越根 → 400），`snapshotSha` 是该文件的 sha256。

## 作业步骤（人工触发，顺序即合规）

```bash
# 1) 离线自检（不联网，跑作业逻辑本身）
node docs/collect/run.mjs --offline --plan docs/collect/plan.example.json

# 2) 真实作业（操作员在场）
node docs/collect/run.mjs --plan docs/collect/plan.json --ua "wanderchina-collect/1.0"

# 3) 提取轨：快照正文 → LLM → candidates.json（缺 AI_CHAT_* 则如实登记待执行，不造数）
node docs/collect/extract.mjs --run-id <runId>

# 3b) 人工提取（可选）：operator 手抄候选，另开目录以免与提取轨产出混淆
#     docs/collect/out/manual-<runId>/candidates.json，extractor 写 manual:*
node docs/collect/import.mjs --run-id manual-<runId> --base http://127.0.0.1:8090 --dry-run

# 4) 导入：只经 admin 端点，脚本内零数据库连接
ADMIN_TOKEN=<operator 会话> node docs/collect/import.mjs --run-id <runId>
```

`import.mjs` 的登录分支不带 `x-bff-client: 1`，而 `POST /api/v1/auth/*` 有 BFF 写门 ⇒
离线自取会话会 403。给 `ADMIN_TOKEN`（先经 BFF 或后端登录拿到 accessToken）是当前可用口径。

`run.mjs` 只用**已存在**的依赖：`frontend/node_modules` 里的 `@playwright/test` chromium
（`createRequire` 解析）+ node 内置 `fs`/`path`/`crypto`。刻意不 `npm install`。

## 判据（可机械判定，不是"注意安全"）

1. **robots 先落盘再判定**（D7.1）：每次作业重取 `<host>/robots.txt` 写进 `robots/`，
   取不到也要把"取不到"落盘；目标 URL 逐条按该文件判定（前缀匹配、`*` 通配、`$` 锚点、
   最长匹配胜、平手取 allow、`Disallow:` 空值＝全放）。判定不过 → `skipped:"robots-disallowed"`，
   **不发该请求**。离线分支只读已归档文件，绝不联网。
2. **关键字段判据**（D7.2）：`FIELD_MARKERS`（开放时间/营业时间/开馆/地址/门票/票价/预约）
   一个都没命中**且**无 `HH:mm` 形状时间串 ⇒ `skipped:"no-fields"`，该来源**0 产出**：
   不写快照、不进候选、不进库，只在 manifest 留这条账。**严禁由模型"补齐"字段。**
3. **限速与预算**（D7.3）：≥5 s/请求、单次 ≤60 请求；失败即 `skipped` 记账，不重试打穿。
4. **快照闸**：UTF-8 64 KB 内截断且不切开代理对，`truncated:true` 记账；对文件字节记 `sha256`。
5. **逐字段证据门**（D2，服务端执行）：每个候选字段带 `evidence`（≤200 码点）且必须是所引快照
   正文的**子串**（按码点 `contains`）；快照缺失/哈希不符/证据不是子串 → 400 且**整批零写入**。
   `value` 走 `specs/guides` R6 校验矩阵的**同一条实现**（不是复制一份）。

## 拒绝清单（这些 URL 一律不访问）

- 携程 robots 明列禁项：`/ajax`、`/ajaxnew`、`/do`、`/search/*`、`/destguides/`、`/community/`、
  `/attraction_*`、`/sitemap-*`、`/tourism-*`、`/Tool`、`/Uploads`、`/email`、`/360guide/*`、
  `/shangwu/*`、`/destinationsite/*`、`/asksite/Ajax/`，以及 **`/*?*`——任何带查询串的 URL**。
- 需要登录、验证码、反爬挑战才能拿到的页面；需要改 UA / 伪造 Referer 才能拿到的页面。
- 任何 `/api/`、`/rest/`、JSON 接口形式的"捷径"（这些恰恰是字段真在的地方，也恰恰是禁列）。
- 榜单规模化超过 20 个景点、单次超过 60 页的请求计划（一期上限）。

## robots 复核记录（原文引用）

作业日期：**2026-12-28**（`robots/you.ctrip.com-20261228.txt`、`robots/www.dpm.org.cn-20261228.txt`）。

### you.ctrip.com（28 行，`User-agent: *`）— `Disallow` 条目原文

```
Disallow: /search/*
Disallow: /ajax
Disallow: /ajaxnew 
Disallow: /do
Disallow: /email
Disallow: /Tool
Disallow: /Uploads
Disallow: /360guide/*
Disallow: /destguides/
Disallow: /community/
Disallow: /shangwu/*
Disallow: /*Alliance*
Disallow: /*alliance*
Disallow: /*Ouid*
Disallow: /*ouid*
Disallow: /*utm_*
Disallow: /*?*

Disallow: /sitemap-*
Disallow: /tourism-*
Disallow: /attraction_*
Disallow:/destinationsite/Shared/
Disallow:/destinationsite/TTDSecond/
Disallow:/destinationsite/SharedComm/
Disallow:/asksite/Ajax/
```

结论：`/sight/beijing1/1.html` 不在禁列（`/*?*` 里的 `?` 按字面量匹配，该路径无查询串），
但**该页今天不给字段**（见上"空手是预期结果"）。要拿到字段就必须走禁列 ⇒ **本件不走携程**。

### www.dpm.org.cn — 如实登记（2026-12-28 两次取，结论同向、形状不同）

同 host 同日取了两次 robots，归档件按 `<host>-<YYYYMMDD>.txt` 命名 ⇒ **第二次覆盖第一次**
（这是作业面的已知缺陷，见"已知缺陷"）：

- **14:12Z**：`https://www.dpm.org.cn/robots.txt` 返回的**不是 robots 文本**，而是一行 HTML 跳转体：

  ```
  <head><meta http-equiv="refresh" content="0; url=/Home.html" /></head>
  ```

- **15:03Z**（`runs/20261228T150303Z.md`）：同一 URL → **HTTP 404、正文空**，归档件现为空文件。

两次的可依据结论一模一样：**无 `User-agent`、无任何 `Disallow` 条目**。作业据此只做两件事：
不访问禁列（因为没有）、只用清单内静态内容页且限速 ≥5 s。2026-12-28 实测
`https://www.dpm.org.cn/Visit.html` → HTTP 200、216,756 B，正文含 `开放时间`×11、`门票`×15、
`地址`×10、`闭馆`×10（`/visit/hours.html` → 404）；在线渲染后的 `innerText` 6,985 码点，
真实开放时间与票价见 `runs/20261228T150303Z.md`。

## 已知缺陷（①–④ 2026-12-28 在线演练时暴露；⑤–⑦ 2026-12-29 十九源可采性实测时暴露。④ 已修，其余待立件）

1. `run.mjs` 在线分支往 manifest 写的 `robotsPath` 是**绝对 Windows 路径**
   （离线分支用 `relPosix()`），与本文件"路径一律仓库相对 + 正斜杠"的约定矛盾。
2. `--offline` 分支把 **fixture 渲染出的正文**写进 `snapshots/<runId>/`，而该目录按上表定义是
   "真实作业的证据文本"；manifest 行里也没有任何 `offline`/`fixture` 标记，只有同名 `.md` 说明了
   这件事。⇒ 快照的**证据来源**只能靠作业记录自证，机器不可判。
3. robots 归档件按 `<host>-<YYYYMMDD>` 单日一名 ⇒ 同日第二次作业覆盖前一次的原文，
   历史证据只活在 git 历史里。
4. ~~仓库**没有 `.gitattributes`~~ **已修（2026-12-29）**：仓库根新增 `.gitattributes`，把
   `docs/collect/{snapshots,robots,fixtures,runs}/**`、`docs/collect/out/**`、`plan*.json` 与
   `backend/src/test/resources/openapi/contract.snapshot.json` 定为 `-text`（按字节入库）。
   **刻意不含 `* text=auto`**（会 renormalize 全仓，属越范围）。复验证据：
   `git ls-files --eol docs/collect/snapshots` 全为 `attr/-text`；
   `git -c core.autocrlf=true checkout-index` 出的文件 sha256 与 index blob 逐字节相同
   （修复前同一文件 1188 B → 1212 B、sha 变化）。
5. **`snapshotSha` 不是稳定身份**：快照正文含页面动态块（天气、日期、推荐位），同一 URL
   **跨一天 sha 必变**——实测 `www.dpm.org.cn/Visit.html` 388 行正文 12-28 vs 12-29 只差第 167 行
   `4° ~ -5° 晴` → `4° ~ -7° 晴`（开放时间/票价一字未动），sha 就从
   `8a09030b4d83d3ec…` 变成 `a92c4549f122f798…`。⇒ 任何靠 `UNIQUE(snapshotSha)` 做的"重跑不是错误"
   只在**同一天内**成立；跨轮（周节奏）去重必须按字段值级别判，不能靠快照哈希。
6. **对客户端渲染页面无产出**：`www.badaling.cn/`、`www.shanghaidisneyresort.com/gonglve/…`
   渲染后 `document.body.innerText` 为 **0 码点**（HTTP 与 robots 都正常）；`www.orientalpearltower.com/`
   同 URL 两次作业 1710 → 84 码点 ⇒ 产出不可复现。当前判据（`FIELD_MARKERS` + `HH:mm`）只记
   `no-fields`，不区分"页面真没写"与"我们没等到"。要区分需引入等待策略/多轮渲染，属采集面改造。
7. **robots 取不到时按"允许"放行，属弱依据**：本轮实测 19 host 中 **13 个返回 404**、
   **2 个 `error:TypeError`（归档件 0 B）**、仅 4 个 200（其中只有迪士尼 robots 有实质 `Disallow`）。
   "取不到 ⇒ 无禁项可引 ⇒ 允许"是现行实现，未与"应否拒绝"一道裁决。

## 诚实口径（D10）

真实采集与提取**不进 CI**（网络 + LLM 非确定性）。缺 `AI_CHAT_*` 凭据或来源无字段 ⇒
在 `runs/<runId>.md` 如实登记「待执行」并保留空产出目录，**不造数**、不新增评测 harness。
向量侧写入受 `AI_EMBED_*` 门控（D6）：本件只保证采纳后按 `specs/guides` R7 S7.1 入队
`index_outbox` **恰好一次**，不声称 `doc_embeddings` 已更新。
