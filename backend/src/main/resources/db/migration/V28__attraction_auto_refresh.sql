-- add-weekly-fact-auto-refresh tasks 2.1（specs/guides R15）：自动采纳面的写入历史与作业轮次。
-- 号位顺延自 V27。零 ALTER 既有表（attractions / attraction_guides / attraction_facts 列集一字不动）。
--
-- 三处必须写在迁移里、不能只留在代码里的理由：
-- ①为什么要两张表：`attraction_field_history` 按 D7 只在**真写入**时留行，而 D9 的 stale 判据要数
--   "连续几轮零产出"——零产出轮在这张表里根本没有行可数。所以轮次结局独立成 `attraction_refresh_run`
--   （PK = (runId, attractionId)：一轮一景点一行，重跑覆盖，不长出第二行）。
-- ②为什么 valueHash 不建索引、更不建 UNIQUE：实测（docs/collect/runs/20261229T131042Z.md §跨天对照）
--   证明 snapshotSha 跨天必变（故宫同一页只差一行天气），内容寻址幂等在 7 天节奏下不成立；
--   真正的防线是 D7 的值级 diff。valueHash 存下来是给预算核算与 streak 计算复用，
--   一旦给它加唯一约束，回滚后同一值合法复现就会撞墙（design D10 ③）。
-- ③为什么两表都不建 FK：与 V27 判例 ① 同向——历史与轮次是**账本**，不是明细。
--   RESTRICT 会让"删一个景点"被一条历史卡住，CASCADE 又会在删景点时静悄悄抹掉审计痕迹；
--   两者都比"保留一行指向已不存在景点的记录"更糟（软引用判例：V27 的 decidedBy）。

CREATE TABLE attraction_field_history (
    id            CHAR(36)      NOT NULL,
    attractionId  CHAR(36)      NOT NULL COMMENT '被改写的景点；软引用 attractions（见头部 ③）',
    field         VARCHAR(40)   NOT NULL COMMENT '白名单内字段名（openHours / ticketPriceNote …），一条历史只记一个字段',
    prevValue     JSON          NULL COMMENT '改前的值（canonical JSON）；NULL = 该字段此前未填',
    valueHash     CHAR(64)      NOT NULL COMMENT '写入后新值的 sha256（小写十六进制）；D10 的值级重复判定输入，非去重键',
    factId        CHAR(36)      NULL COMMENT '触发本次写入的候选（软引用 attraction_facts，同 decidedBy 判例）',
    runId         VARCHAR(40)   NOT NULL COMMENT '作业侧 runId（如 20261229T131042Z），rollback 按它整轮还原',
    actor         VARCHAR(60)   NOT NULL COMMENT 'auto:refresh 或 operator:<sub>——谁改的必须能一眼分辨',
    appliedAt     DATETIME(3)   NOT NULL COMMENT '写入时刻（UTC 毫秒），回滚按它倒序',
    PRIMARY KEY (id),
    KEY idx_afh_target (attractionId, field, appliedAt DESC, id DESC),
    KEY idx_afh_run (runId, appliedAt)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = 'R15 自动采纳的字段级历史：改了什么、改前是什么、哪一轮、谁干的；rollback 的唯一依据';

CREATE TABLE attraction_refresh_run (
    runId         VARCHAR(40)   NOT NULL COMMENT '作业侧 runId，与 runs/<runId>.md 账本同名',
    attractionId  CHAR(36)      NOT NULL COMMENT '软引用 attractions（见 V28 头部 ③）',
    ranAt         DATETIME(3)   NOT NULL,
    outcome       ENUM('applied', 'unchanged', 'skipped', 'refused') NOT NULL
                  COMMENT '本轮该景点的结局：applied 真写入 / unchanged 值全同 / skipped 采集空手 / refused 预算或校验拒',
    detail        VARCHAR(200)  NULL COMMENT 'skipped/refused 的原因（no-fields / robots-disallowed / budget），供账本核对',
    appliedFields INT           NOT NULL DEFAULT 0 COMMENT '本轮该景点真写入的字段数，D4 预算的计量单位',
    zeroRunStreak INT           NOT NULL COMMENT '含本轮在内连续零产出轮数；≥ D9 的 N 即前端 stale 徽标亮',
    PRIMARY KEY (runId, attractionId),
    KEY idx_afrr_attraction (attractionId, ranAt DESC, runId DESC)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = 'R15 每轮 × 每景点的产出结局：stale 判据（D9）唯一可复算的原料';
