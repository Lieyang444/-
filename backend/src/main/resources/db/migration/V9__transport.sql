-- improve-guide-practical-info D17：景点到达方式结构化（MVP 模块二 F4 缺口）。
-- 形状 [{"mode","line","station","note"}]，mode ∈ {metro,bus,ferry,train,taxi,walk,other}，≤6 项。
-- 可空：缺省落 NULL，公开读侧归一为 []（guides R2 S2.6 同规则），admin 视图保持 null=未配置。
-- 纯加列，不动既有列；正文的「Getting in」段保留为 RAG 语料，本列不由正文派生（禁止解析回填）。
ALTER TABLE attractions
    ADD COLUMN transport JSON NULL COMMENT '到达方式 [{mode,line,station,note}]，mode 枚举见 R6'
    AFTER openHours;
