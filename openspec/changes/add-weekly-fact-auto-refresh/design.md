# Design: add-weekly-fact-auto-refresh

## 方案概述

保持"采集在运行时之外"这条既有依赖现状不动（`docs/collect/README.md:4`、`specs/guides:29`）：
**抓取与提取仍在 `docs/collect/` 作业面**，由外部调度器每 7 天无人值守触发；后端只新增一条
**受控自动采纳面**——它读本轮已 import 的候选，服务端算"会真的改动哪些字段"，比预算，
在**单个事务**内覆盖白名单列、留上一份值、按 S7.1 同一条实现入队 outbox。

```
每 7 天（外部调度器，见 D6）
  refresh.mjs ─┬─ run.mjs      重取 robots→判定→抓官方页→快照落盘记 sha256（限速/预算不变）
               ├─ extract.mjs  快照正文 → LLM → candidates.json（evidence 逐字段）
               ├─ import.mjs   POST R13 import（既有端点，零改动；sha 幂等）
               └─ auto-accept  POST 新端点 {ids} → 服务端 diff→预算→单事务写+入队
```

关键取舍是：**把"人来 accept"换成"机械门 accept"，但不把机械门换成语义正确的保证**。
仓库能机械判定的只有三件事——证据是不是快照正文的子串（R13 S13.2）、值形状合不合 R6 矩阵、
这一轮改动量是否越预算。语义层面的错（源页把"淡季时间"印成"全年时间"）机械门判不出来，
所以 D4 的预算门 + D5 的历史表不是可选项，是本方案能成立的前提。

## 关键决策

| # | 决策 | 备选 | 理由与代价 |
|---|---|---|---|
| D0 | **前置任务**：先补 `.gitattributes` 把 `docs/collect/snapshots/**`、`fixtures/**`、`robots/**` 定为 `-text`（按字节入库） | 继续依赖 `core.autocrlf=true` | `docs/collect/README.md:153-156` 缺陷④：换机 checkout 出 CRLF ⇒ 同一份证据 sha256 变 ⇒ R13 S13.2 判"内容与 snapshotSha 不符"。人工跑时人能解释这件事，**无人值守时它表现为整轮莫名拒写**。不先修就不要开自动面 |
| D1 | 定时器在**作业侧**（外部调度器跑 `refresh.mjs`），后端不做 `@Scheduled` | 后端加 `@Scheduled` + JDK `HttpClient` 自抓 | 后端运行时抓 JS 渲染页必须引浏览器（chromium 现在只从 `frontend/node_modules` 借，见 `run.mjs:61-64`），这与"运行时零爬虫零浏览器"的既有裁决正面冲突；提取轨（LLM）也已在 node 侧。另一层代价：统一门在同 JVM 跑 623 个用例，调度器对测试是负债——仓库已有停摆判例（`application-test.yml:28-33` 把 `app.index.poll-ms` 拧到 1h）。**可反悔条件**：若钉死的 20 个官方源实测全部可纯 HTTP 拿到字段（`dpm.org.cn/Visit.html` 已是正面样本，216,756 B 原文含 `开放时间`×11），可另开 change 做后端版并复用该停摆判例 |
| D2 | 自动面字段白名单 = `{openHours, ticketPriceNote, addressEn, sourceLinks}`（外加元数据 `lastVerifiedAt`） | 整行覆盖；或把 `description` 也纳入（RAG 文本收益最大） | R13 S13.3 白名单里剩下的结构化事实就这四个：`nameZh`/`nameEn` 是身份不是事实，`description` 是自由文本，`rating` 有 V23 人工种子分被排行榜直接消费，坐标/图片被 A6/D3 排除。**把 `description` 放进来等于让 A4 内容审核一票否决让路**——第三方页散文未经审核直接进公开站，是 Critical 级风险，不是效率问题。代价：向量库能变新的只有事实卡文本（S7.6），攻略正文不变 |
| D3 | 覆盖写入 SHALL 复用 `AdminContentService` PATCH 的 outbox 入队**同一条实现** | 自动面自己 `UPDATE` 列 + 自己拼 `version++` 入队 | S7.1 明文"入队口径两处同源，SHALL NOT 复制两套 `COALESCE(MAX(version),0)+1` SQL"（那是上一轮已经踩过并写进 spec 的坑）。且 PATCH 语义天然带"draft 态不入队"（S7.1 末句），自己写 SQL 就会给草稿景点产生索引行——那是 `specs/articles` draft 零泄漏口径的旁路。**这一条不满足，用户要的"向量库实时更新"根本不发生**。**实现期更正（§3.5）**：本行"天然带"三字只对 `AdminContentService.patchAttraction` 成立，采纳面 `FactsService.accept` 一直是**无条件**入队 ⇒ 复用同一条 `IndexOutbox` 并**不**自动带来 draft 门。已把 `"published".equals(status)` 判据补进 `accept` 的那个入队点（人工面与自动面同源一处），顺带关掉既存的一处 S7.1 末句漏洞；连带 §5.1 的 S14.5 delta 需写明"按 S7.1 全文含 draft 零入队"。 |
| D4 | 预算门在**服务端**判：`auto-accept {ids:[…≤50]}` 读候选→与现值 diff→**改动字段数**比预算→超限 409 零写入，未超限则单事务全写 | ① 预算只在作业侧算，后端逐条写 ② 一轮一批 import+accept 的 prepare/commit 二阶段 | ① 不兑现"整轮拒写"：20 次请求写到第 15 次才发现超预算，中间 14 次已经污染线上。② 真正原子但要多一张轮次会话表 + 两个端点，且 R13 已有 `≤50 facts` 与 64KB body 两道闸，硬塞二阶段收益小。选 ③（现方案）：**服务端单事务保证同轮原子**，预算的具体数值由 tasks §2 实测 20 源后定（U2）。残余风险如实写：轮次的"成员集合"由作业侧圈定（传 ids），操作员可以分多轮规避预算——这属自残而非外部攻击面（admin 门内），不另设防线 |
| D5 | 新增 V28：`attraction_field_history`（`attractionId`、`field`、`prevValue`、`factId`、`runId`、`appliedAt`、`actor`）+ 窄回滚面 | 不做历史，靠 git 里的快照文件人肉回 | 自动写错值的第一反应必须是"退回去"，不是"查 git"。历史表让回滚成为一次可测的 admin 调用，且回滚同样走 D3 的 PATCH 实现 ⇒ 文本回到旧版、向量库同步回旧版。`actor` 区分 `auto:refresh` 与 operator 工号，避免两条通路混账 |
| D6 | 节奏用**每周固定时刻**（如周一 04:00 UTC）注册进外部调度器，不做"距上次成功 7 天"的滚动间隔 | 后端记录 last-run 做间隔判断 | 固定时刻可预期、账本能按周对齐、错过可人工补跑；滚动间隔要么在后端存状态（又造一个调度器）要么在作业侧存状态（多一份隐形状态文件）。账本仍写"最近成功轮次"供人核对（D8） |
| D7 | 值与现值相同的字段 SHALL NOT 写、SHALL NOT 入队、SHALL NOT 记历史 | 一律覆盖写 | 一周里多数景点的开放时间没变。无差别覆盖会让 `index_outbox` 每周白刷 20 个景点的重嵌成本（真实 `AI_EMBED_*` 费用），并把历史表刷成噪声。幂等口径与 R13 S13.4"重跑不是错误、不报 409"同向 |
| D8 | 只加一个窄只读端点 `GET /api/v1/admin/attractions/facts/refresh-status`（最近成功轮次、距今天数、上轮预算与实际改动数、连续拒写次数） | 加"每轮账本"列表 UI；或完全不加端点只留文件账本 | 无人值守必须能一句话回答"上一次成功是什么时候"，否则 7 天节奏的失败是静默的。文件账本（`runs/<runId>.md`）继续是详账，端点只给这几个数，不做 diff 审阅 UI（那是把人工 accept 换个皮，与自动面目的相反） |

## 数据/接口形状

```
V28__attraction_auto_refresh.sql
  attraction_field_history(id uuid7 pk, attractionId, field, prevValue JSON,
                           valueHash CHAR(64),   ← D10 ③：canonical 值 sha256，无唯一约束
                           factId → attraction_facts.id, runId, actor, appliedAt)
                           INDEX(attractionId, field, appliedAt DESC)
  attraction_refresh_run(runId, attractionId, ranAt,
                         outcome ENUM(applied|unchanged|skipped|refused), zeroRunStreak)
                           PK(runId, attractionId)   ← D9：零产出轮次也要有一行，否则 streak 无数可算
  -- 列名用 camelCase（随 V27/attraction_facts 一致）
  -- 零改动既有列语义；不改 attractions/attraction_guides 形状

V29__attraction_facts_auto_status.sql   ← §3.4 落地时新增（不在最初形状里，理由见 D10 ④）
  ALTER TABLE attraction_facts MODIFY COLUMN status
      ENUM(pending|accepted|rejected|auto_applied|auto_skipped) NOT NULL DEFAULT 'pending'
      ← 走新号而非回改 V28：V28 已应用，编辑它下一次 migrate 直接 checksum validate failed
      ← MODIFY 是整列重定义，DEFAULT 'pending' 必须重述，否则"导入即 pending"静默漂掉
      ← 不加列：人工待审队列的判据仍是 status='pending' 单条件（两列合取必然各漂一份）

新端点（全部走既有 admin 门；错误码零新增，只复用 UNKNOWN_FIELD / VALIDATION_FAILED，
        新增一枚 409 AUTO_REFRESH_BUDGET_EXCEEDED 并登记进 specs/error-codes.md）
  POST /api/v1/admin/attractions/facts/auto-accept
       body {ids:[uuid…≤50], runId:"<与作业侧同名>", roster:[attractionId…]（U4 已裁；roster 随 §3.7 落）}
       200 {applied:<字段数>, skipped:<未变字段数>, attractions:<景点数>}
       409 AUTO_REFRESH_BUDGET_EXCEEDED {budget, attempted}（整轮零写入）
       404/400 与 R14 S14.6/S14.3 同口径（候选不存在、新景点候选未对齐 → 拒）
  POST /api/v1/admin/attractions/facts/rollback  body {runId}
       200 {reverted:<字段数>} —— 按历史倒序还原，走 D3 同一条 PATCH 实现
  GET  /api/v1/admin/attractions/facts/refresh-status
       200 {lastSuccessRunAt, daysSinceSuccess, lastBudget, lastApplied, consecutiveRefusals}
```

| D9 | `stale` 判据（U1 已裁①）：`stale = 连续 N 轮该景点零产出/被 skipped`，`N` 默认 2 | ② 改判"源页给出的日期"而非作业日期 ③ 废弃徽标 | 7 天节奏跑通后 `lastVerifiedAt` 每轮被刷新，R2 S2.4 那枚 90 天徽标**永不亮**——静悄悄废掉一个已生效行为是不可接受的。**代价必须写清**：算"连续几轮没采到"需要一份"每轮 × 每景点的产出结局"状态，而 D5 的历史表按 D7 只在**真写入**时留行 ⇒ 零产出轮次根本没行可数。⇒ V28 除 `attraction_field_history` 外还需一张轮次表（`attraction_refresh_run(run_id, attraction_id, ran_at, outcome ∈ {applied,unchanged,skipped,refused}, zero_run_streak)`），§2.1 的逐列断言随之扩。**可复算算例**：第 1 轮 applied（streak=0）→ 第 2 轮 `robots-disallowed`（1）→ 第 3 轮 `no-fields`（2）⇒ `stale=true`。② 之所以不选：官方页印的日期本身可信度低于"我们自己的采集账本"，且要多一列存它 |
| D10 | **重复判定以值级 `(attractionId, field, valueHash)` 为准；`snapshotSha` 只作证据键，SHALL NOT 作去重键**（§1.2 实测推翻旧前提） | 沿用 R13 S13.4 的 `UNIQUE(snapshotSha)` 当幂等 | 实测：`www.dpm.org.cn/Visit.html` 388 行正文跨天只差第 167 行天气（`-5°→-7°`），sha 就换；SPA 源同轮内 sha 都不稳 ⇒ 7 天节奏下每周都会产生"新 sha 的同一事实"。落法：① `attraction_facts` **形状零改动**（人工通路的 sha 幂等是已生效行为，不碰）；② 自动面的防线是 D7 的值级 diff（现值相同 ⇒ 不写/不入队/不记历史），它成为**唯一**有效闸门，§3.2 不得弱化；③ `attraction_field_history` 加 `valueHash` 列（canonical value JSON 的 sha256）供预算核算与 streak 计算复用，**不加唯一约束**（回滚会让同一值合法地二次出现）；④ 自动产生的候选 SHALL 走终态（`auto_applied`/`auto_skipped`），不挤进 operator 人工待审队列——此条是新增行为，由 §5.1 的 R15 delta 承接。**终态怎么落已由用户裁决（2026-12-29）：扩展 `attraction_facts.status` ENUM 增 `auto_applied`/`auto_skipped`**（实现落在新号 `V29__attraction_facts_auto_status.sql`，一条 `ALTER TABLE attraction_facts MODIFY COLUMN status ENUM('pending','accepted','rejected','auto_applied','auto_skipped') NOT NULL DEFAULT 'pending'`；**不回改 V28**——V28 已在 dev 库应用，编辑已应用迁移会让下一次 migrate 按 checksum 直接 validate failed。`MODIFY` 是整列重定义，`DEFAULT 'pending'` 必须重述，否则导入面"导入即 pending"的默认值被静默丢掉）。理由：7 天节奏下 `snapshotSha` 逐周必变 ⇒ 每周新增 ~19 行候选，"值未变所以什么都没写"的候选若留在 `pending`，人工队列按 ~19 行/周累积（一年 ~250 行噪声），D10 ④ 直接落空；借用 `rejected` 又能让"自动跳过"混进人工拒绝统计。① 的"形状零改动"据此收窄为**既有三个状态值的语义与既有行的取值零改动**（新增枚举成员是加法，不动人工通路任何判据），并连带 §5.1 需为 `status` 域补 MODIFIED delta、`SchemaMigrationTest` 的 enum 串断言随之改 |

## 未决项（进实现前必须先定，不接受"先写了再说"）

- **U1 `stale` 口径**：**已裁决（2026-12-29，方案①）**——判据、算例与它带来的新表见 **D9**；`N` 的具体值随 §6.2 实测定。spec 文本随 §5.1 delta 归档时合入，不提前写进 `openspec/specs/`。
- **U2 预算数值**：单景点每轮最多改几个字段、全局最多几个。tasks §6.2 用 20 个官方源实测一轮后定，**不得拍脑袋**（定太松等于 D4 没做，太紧则换季时整轮被拒）。
- **U3 20 个 slug 与各自的官方来源 URL**：**已裁决为"手工钉死"**。库内基线（实测 `backend/src/main/resources/db/seed/V4__seed_content.sql:23-59`）：`attractions` 共 **34 处 / 8 城，34 行 status 全为 `published`**（无 draft ⇒ 自动面写入必然走 S7.1 的入队分支，不存在"改了但没入队"的态）。TOP20 只能从这 34 个 slug 里选；库外景点一律 `out-of-scope-new-spot`（R14 S14.3 拒新景点候选，建景点是人的事）。候选清单与逐源可采性实测见下节。
- **U4 `skipped` 轮次行的 roster 从哪来**（§3.4 实现期发现，非原始计划项）：**已裁决（2026-12-29，方案①：`auto-accept` 带 roster）**。问题：D9 的 `zeroRunStreak` 要数"连续几轮没采到"，而 `auto-accept` 只收到"有候选的 ids"，不知道本轮 19 席里谁空手（实测 §1.2：八达岭/迪士尼/西湖 3 席结构性空手）⇒ `skipped` 轮次行服务端根本写不出来。落法：请求体增 `roster:[attractionId…]`＝本轮全名单，凡在 `roster` 而不在候选里的席位，服务端自己写 `skipped` 行。选它的理由：**一次调用一份真相、与采纳同事务**，不会出现"采纳成功但账没记上"。放弃的两种：另开 `refresh-report` 端点＝两次事务两笔账（漏报就少算一周，得再造幂等）；服务端拿 `attractions` 的 published 全集当 roster＝把作业侧事实搬进服务端（实测库内 34 席 vs 计划 19 席，会凭空误判 15 席空手，换季调名单时也没人签字）。**代价如实登记**：① `auto-accept` 请求形状变化 ⇒ 要重生成契约快照与 `AUTO_ACCEPT_FIELDS` 白名单；② 漏传 `roster`＝streak 永不累加，这条"作业侧诚实"的新义务 SHALL 写进 §5.1 的 delta 与 `docs/collect/README.md`，且实现要能区分"没传 roster"（不写 skipped）与"传了但席位空手"（写）——不得把缺字段读成全席空手。实现随 §3.7（与 `refresh-status` 暴露 `zeroRunStreak` 同批，二者是同一份状态的两侧）。

## U3 候选清单与可采性实测（tasks §1.1–§1.3 产出）

来源类型口径（`docs/collect/README.md:10-14`）：官方/自证来源为主源；携程 `/sight/*.html` 是"允许试、预期空手"的第二来源，且**绕过空手不被授权**。

### §1.1 名单对齐结果（19 席，不是 20 席）

`plan.json` 钉死 **19 行**（`docs/collect/runs/20261229T131435Z.md` 的合法性验证证明行数 ≤20、id 唯一且库内可查）。
**第 20 席刻意空置**：备选（西溪湿地 …025、大雁塔 …014、青城山 …018）实测找不到官方/自证的
**网页面**——它们的开放信息与票价只发布在景区**微信公众号**（本采集面不覆盖小程序/公众号），
其余落选者（外滩 …006、回民街 …013、锦里 …016、洪崖洞 …019、解放碑 …021、沙面 …029、
深圳湾 …032、大梅沙 …033、华强北 …034、河坊街 …026）是开放式公共区域，**没有发布票价与
开放时间的官方主体**。⇒ 凑满 20 席的唯一办法是把 OTA 聚合页（携程/同程/本地宝）写进清单，
那与用户已裁的"官方来源当主源"直接冲突 ⇒ 宁可留空并在账本记名。

### §1.2 可采性实测表（作业 `20261229T131042Z`，在线真实、38 请求、188.7 s）

详账（含逐源 sha、快照文件字节、robots 归档件字节）：`docs/collect/runs/20261229T131042Z.md`。

| 景点 | 来源 host / 页 | robots 判定 | 码点 | 标记命中 | 结论 |
|---|---|---|---|---|---|
| …001 故宫 | `www.dpm.org.cn/Visit.html` | 404 ⇒ 无禁项 | 6985 | 4 | **可采（强）** |
| …002 天坛 | `yllhj.beijing.gov.cn/ztxx/kpjd/…` | 404 ⇒ 无禁项 | 1169 | 4 | **可采（强）**（原 `tiantanpark.com` 渲染 20 码点且 robots 取不到 ⇒ 换政务自证页） |
| …003 颐和园 | `www.summerpalace.net.cn/visit/detail/182.html` | 404 ⇒ 无禁项 | 877 | **0** | 仅因含 `HH:mm` 才产出 ⇒ **事实价值可疑** |
| …004 八达岭 | `www.badaling.cn/` | 404 ⇒ 无禁项 | **0** | — | **空手 0 产出**（SPA） |
| …005 798 | `www.798artdistrict.com.cn/guide` | 200、无 Disallow | 258 | 1 | **可采（弱）** |
| …007 豫园 | `www.yugarden.com.cn/…/message.html` | 404 ⇒ 无禁项 | 702 | 3 | **可采（强）** |
| …008 迪士尼 | `www.shanghaidisneyresort.com/gonglve/post/practical/ticket` | 200，robots 有真禁项（`/order`、`/cart`、`/refund`…），目标路径不落入 ⇒ 允许 | **0** | — | **空手 0 产出**（首页与攻略页两次都空手） |
| …009 东方明珠 | `www.orientalpearltower.com/` | 200、无禁项 | **84** | 1 | **可采（弱）且不可复现**（同 URL 9 分钟前 1710 码点） |
| …010 上海博物馆 | `www.shanghaimuseum.net/mu/frontend/pg/service` | 404 ⇒ 无禁项 | 1324 | 1 | 可采（弱） |
| …011 兵马俑 | `bmy.com.cn/index.html` | 404 ⇒ 无禁项 | 425 | 1 | 可采（弱，首页仅地址级） |
| …012 西安城墙 | `www.chinaxiancitywall.com/` | **`error:TypeError`** ⇒ 归档件 0 B | 351 | 1 | 可采（弱）＋ **robots 无依据** |
| …015 熊猫基地 | `m.panda.org.cn/cn/service/ticket/` | 404 ⇒ 无禁项 | 2765 | 5 | **可采（最强样本）** |
| …017 杜甫草堂 | `www.cddfct.cn/go-a2550.htm` | 404 ⇒ 无禁项 | 2673 | 5 | **可采（强）**（但 sha 跨轮不稳） |
| …023 西湖 | `westlake.hangzhou.gov.cn/` | 404 ⇒ 无禁项 | 3818 | — | **空手 0 产出** |
| …024 灵隐寺 | `lingyinsi.org/list_57_2.html` | 200、无禁项 | 2976 | 3 | **可采（强）** |
| …027 广州塔 | `mallpc.cantontower.com/ticket` | 404 ⇒ 无禁项 | **109** | 2 | 可采但**极薄** |
| …028 陈家祠 | `www.gzcjc.com.cn/` | 404 ⇒ 无禁项 | 702 | 3 | **可采（强）** |
| …030 白云山 | `www.baiyunshan.com.cn/bys/jqzn/jqzn.shtml` | 404 ⇒ 无禁项 | 4557 | 2 | **可采（强）**（管理局门户，票价齐） |
| …031 世界之窗 | `www.szwwco.com/` | **`error:TypeError`** ⇒ 归档件 0 B | 1507 | **0** | 仅因时间串产出 ⇒ **事实价值可疑**＋robots 无依据 |

**未做的事按批准口径写死**：空手的源没有换 UA、没有打 `/ajax*` 或 JSON 接口、没有加查询串、
没有造 Referer。

### 这轮实测对 §2 以后各节的三条硬约束（新发现，非既有设计）

1. **`UNIQUE(snapshotSha)` 幂等在 7 天节奏下不成立**（跨天证据：故宫 388 行正文只有第 167 行
   天气 `-5°→-7°` 变，sha 就换）。⇒ 候选去重不得以 sha 为唯一键；**D7 的"值相同不写"
   是唯一还有效的闸门**，§3.2 不能弱化，§2 需决定是否加 `(attractionId, field, valueHash)` 唯一约束。
2. **U2 预算的量级已有实测边界**：单源真实命中标记 ≤5、多数为 1–3，码点中位约 1200
   ⇒ 单景点单轮可改字段数的可信上界约 **3**；全局按 19 源 × 3 ＝ **≤57**，但预算应显著低于此
   （换季时"20 个景点同时改开放时间"必须能通过，否则 D4 自拒）。定值仍按 §6.2 复跑后写回。
3. **19 席里有 3 席是结构性空手**（八达岭、迪士尼、西湖：客户端渲染，`innerText` 0 码点或骨架）。
   按 D9 它们从第 2 轮起常驻 `stale`。这是"全自动"口径的**已量化代价：16%**，用户批准 §2 时须知道。
   修它们需要渲染等待策略改造（另开 change，不在本件夹带）。
   **用户已裁（2026-12-29）**：这 3 席**保留在清单里不剔除**，接受其常驻 `stale`；
   SPA 渲染等待策略的改造须另立 change，本件不夹带。

### §1.3 清单合法性（`docs/collect/runs/20261229T131435Z.md`）

`node docs/collect/run.mjs --offline --plan docs/collect/plan.json` → **退出码 0**、
`sources: 19`、`requests: 0`、`produced: 1`（故宫，来自合成夹具）、18 行
`skipped:'fixture-missing'`。该绿**只证明清单形状合法与 robots 归档齐备**；
不为 18 个真实源造合成夹具（`README:27` 夹具＝手写占位；**collection 件** D10「不造数」——
不是本件 D10）；字段可采性只由上表的在线实测给出。
