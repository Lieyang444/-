-- expand-rag-knowledge-base tasks 1.1（specs/guides R7 S7.1/S7.8）：RAG 语料面从 2 值扩到 4 值。
-- 号位顺延自 V25。两条语句均为扩张性变更（只放大取值域、只加列），既有 guide/card 行语义零变化、零回填。
-- 装配分支（IndexConsumer.bodyOf 的 attraction/article case）钉在阶段 2：迁移未跑就上分支会被
-- ENUM 判 1265 Data truncated，故本文件必须先于代码上线。

-- ① 两表 sourceType 同步加宽：outbox 是入口、doc_embeddings 是落库面，二者取值域必须同源，
--    否则新 sourceType 能在 outbox 排队却在写入侧被截成 ''（等于消费成功但索引里没有）。
ALTER TABLE index_outbox
    MODIFY COLUMN sourceType ENUM('guide', 'card', 'attraction', 'article') NOT NULL;

ALTER TABLE doc_embeddings
    MODIFY COLUMN sourceType ENUM('guide', 'card', 'attraction', 'article') NOT NULL;

-- ② 维度守卫的数据面（D4）：行级记下该向量维度，换 embedding 模型后旧行不再能与新查询向量
--    参与同一次余弦比较。本表 dev/test 均 0 行 ⇒ NOT NULL 无默认值不存在回填风险。
ALTER TABLE doc_embeddings
    ADD COLUMN dimension SMALLINT UNSIGNED NOT NULL AFTER embedding;
