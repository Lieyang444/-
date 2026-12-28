-- add-attraction-fact-collection tasks 1.1（specs/guides R13/R14）：来源采集的候选事实表。
-- 号位顺延自 V26。零 ALTER 既有表（design D3：六个需求字段全部映射到既有列，零新列）。
--
-- 三条与既有判例不同处，各自写在这里而不是藏在代码里：
-- ①FK = ON DELETE SET NULL（V20–V22 明细表一律 RESTRICT）：候选是**证据**不是明细，
--   且 attractionId 按设计本就可空（未对齐候选，S14.3）。RESTRICT 会让"删一个景点"
--   被一条三年前的采集记录卡住，而证据本身没有任何理由阻止业务行的删除。
-- ②UNIQUE(snapshotSha)：幂等唯一判据是内容寻址（S13.4），重复导入返回 inserted:0 而不是 409。
--   一个快照 = 一条候选 = 一次"我看到过什么"，故不接受同快照多候选（那是把幂等键让给应用层）。
-- ③payloadJson 存逐字段 {value,evidence}：evidence 是快照正文的子串，服务端导入时已核验；
--   存下来是为了回答"这条票价当时是照着哪句话填的"，而不是为了再算一遍。

CREATE TABLE attraction_facts (
    id            CHAR(36)      NOT NULL,
    attractionId  CHAR(36)      NULL COMMENT '人工对齐结果；NULL = 新景点候选，accept 时被拒（S14.3）',
    sourceKind    ENUM('official', 'ota', 'manual') NOT NULL COMMENT '来源类别，决定可信级别与用途边界',
    sourceUrl     VARCHAR(500)  NOT NULL COMMENT '出处 URL（https），采纳时落 sourceLinks',
    sourceTitle   VARCHAR(120)  NULL COMMENT '来源题名/榜单名，如「故宫博物院 · 开放时间公告」',
    listDate      DATE          NULL COMMENT '榜单日期（D8："Top 20" 无权威定义，只能把口径落库）',
    capturedAt    DATETIME(3)   NOT NULL COMMENT '抓取时刻（UTC 毫秒），时效判据',
    userAgentNote VARCHAR(200)  NULL COMMENT '作业 UA 标识：证明是谁取的，不是事后补的',
    snapshotPath  VARCHAR(255)  NOT NULL COMMENT '仓库内证据文本路径（≤64KB/页），核验时按此读',
    snapshotSha   CHAR(64)      NOT NULL COMMENT '证据正文 sha256（小写十六进制），内容寻址幂等键',
    extractor     VARCHAR(60)   NOT NULL COMMENT '提取器标识（manual / 模型名+日期），可追责',
    payloadJson   JSON          NOT NULL COMMENT '逐字段 {value, evidence}，S13.2 已核验',
    status        ENUM('pending', 'accepted', 'rejected') NOT NULL DEFAULT 'pending',
    rejectReason  VARCHAR(200)  NULL,
    appliedFields JSON          NULL COMMENT '操作者逐字段点名的 apply 结果（S14.1），不是整行覆盖',
    appliedAt     DATETIME(3)   NULL,
    decidedBy     CHAR(36)      NULL COMMENT '裁决者 sub（软引用 users，同 recommend_slots 判例不建 FK）',
    createdAt     DATETIME(3)   NOT NULL,
    updatedAt     DATETIME(3)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_fact_snapshot (snapshotSha),
    KEY idx_fact_status (status, createdAt DESC, id DESC),
    CONSTRAINT fk_fact_attraction FOREIGN KEY (attractionId) REFERENCES attractions (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
  COMMENT = 'R13/R14 采集候选：唯一能落采集结果的地方，与 attractions 之间无任何自动通路';
