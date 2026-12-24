-- 北极星看板查询脚本（add-ai-assistant tasks 4.3，spec S6.4 口径唯一）。
-- 判据源：chat_messages（solvedStatus/unsolvedReason/citations 直读，V7 ENUM）；
-- ai_query_log 只做诊断（S6.4：不作指标源）——miss/P95/daily 三条标"诊断"。
-- 用法：mysql --comments < north-star.sql（生产库）；CI 回归=NorthStarSqlTest
-- 解析下方 "-- # key: desc" 标记逐条执行并对播种数字断言（脚本改动即被钉住）。
-- 时区登记：日切/日配额=UTC（V7 createdAt 即 UTC 写入），DATE() 分组随之为 UTC 日。

-- # solved-rate: 北极星·AI 首答解决率 = solved 反馈数 / 有反馈 assistant 消息数（S6.4）
SELECT ROUND(
    SUM(CASE WHEN solvedStatus = 'solved' THEN 1 ELSE 0 END) / COUNT(*), 4) AS solvedRate
FROM chat_messages
WHERE role = 'assistant' AND solvedStatus IS NOT NULL;

-- # feedback-coverage: 反馈覆盖率 = 有反馈 assistant 消息 / 全部 assistant 消息（分母可信度）
SELECT ROUND(
    SUM(CASE WHEN solvedStatus IS NOT NULL THEN 1 ELSE 0 END) / COUNT(*), 4) AS coverage
FROM chat_messages
WHERE role = 'assistant';

-- # unsolved-reasons: 未解决原因分布（补卡/文案优先级输入；一次性提交保证不重复计）
-- 排序口径：unsolvedReason 为 ENUM，ORDER BY 按声明序（WRONG_INFO→HARD_TO_UNDERSTAND→NOT_RESOLVED）
-- 非字母序——声明序即看板优先级展示序（NorthStarSqlTest 钉死）。
SELECT GROUP_CONCAT(CONCAT(unsolvedReason, '=', c) ORDER BY unsolvedReason) AS reasons
FROM (
    SELECT unsolvedReason, COUNT(*) AS c
    FROM chat_messages
    WHERE solvedStatus = 'unsolved'
    GROUP BY unsolvedReason
) AS t;

-- # citation-rate: 引用卡覆盖率 = citations 非空数组的 assistant 消息 / 全部 assistant 消息
-- （citations 落库为 JSON 数组快照（S3.3 只增不改），空数组=无命中，不计入）
SELECT ROUND(
    SUM(CASE WHEN JSON_LENGTH(citations) > 0 THEN 1 ELSE 0 END) / COUNT(*), 4) AS citationRate
FROM chat_messages
WHERE role = 'assistant';

-- # miss-rate: 诊断·兜底+越界占比（=1 − 生成轨占比；补卡需求池规模监控，非指标源）
SELECT ROUND(
    SUM(CASE WHEN finishReason IN ('fallback', 'off_topic') THEN 1 ELSE 0 END) / COUNT(*), 4) AS missRate
FROM ai_query_log;

-- # daily-outcome: 诊断·每日结果分布（看板折线；UTC 日）
SELECT DATE(createdAt) AS d, finishReason, COUNT(*) AS c
FROM ai_query_log
GROUP BY DATE(createdAt), finishReason
ORDER BY d, finishReason;

-- # p95-latency: 诊断·全答时长 P95（升序 ⌈0.95·n⌉ 位次；参考线 15s，A-时延不设卡点仅留档）
SELECT MAX(latencyMs) AS p95LatencyMs
FROM (
    SELECT latencyMs,
           ROW_NUMBER() OVER (ORDER BY latencyMs) AS rn,
           COUNT(*) OVER () AS n
    FROM ai_query_log
    WHERE latencyMs IS NOT NULL
) AS t
WHERE rn >= CEIL(0.95 * n);

-- # p95-first-token: 诊断·服务端首 token P95（firstTokenMs，S7.2 裁决②观测列；参考线 3s）
SELECT MAX(firstTokenMs) AS p95FirstTokenMs
FROM (
    SELECT firstTokenMs,
           ROW_NUMBER() OVER (ORDER BY firstTokenMs) AS rn,
           COUNT(*) OVER () AS n
    FROM ai_query_log
    WHERE firstTokenMs IS NOT NULL
) AS t
WHERE rn >= CEIL(0.95 * n);
