package com.myfirstproject.backend.qa;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 北极星看板查询脚本回归（tasks 4.3 北极星查询脚本化，spec S6.4 口径唯一）。进 CI：
 * docs/eval/north-star.sql 是看板取数的唯一事实源（生产用 mysql --comments 直跑同文件），
 * 本类按 "-- # key: desc" 标记解析出各查询，在播种数据上逐条执行并钉住数字——
 * 脚本被改动而口径漂移（分母、JSON_LENGTH 数组形态、⌈0.95·n⌉ 位次、UTC 日分组）即红。
 *
 * 播种（chat_messages 5 行 = 4 assistant + 1 user；ai_query_log 5 行）：
 * a1 solved+citations（非空数组）、a2 unsolved WRONG_INFO、a3 unsolved NOT_RESOLVED、a4 无反馈；
 * log=answered×2/fallback/off_topic/rejected，firstTokenMs 50/100/150/250 + NULL(rejected)。
 * 期望：solved-rate 1/3、coverage 3/4、citation 1/4、miss 2/5、
 * p95-first-token ⌈0.95·4⌉=位次4→250、p95-latency ⌈0.95·5⌉=位次5→9000。
 */
class NorthStarSqlTest extends AbstractIntegrationTest {

    static final Pattern MARKER = Pattern.compile("^-- # ([a-z0-9-]+):");

    @Test
    void northStarQueriesMatchSeededNumbers() throws Exception {
        Map<String, String> sqls = parseSqlFile();
        assertThat(sqls.keySet()).containsExactly(
                "solved-rate", "feedback-coverage", "unsolved-reasons", "citation-rate",
                "miss-rate", "daily-outcome", "p95-latency", "p95-first-token");
        seed();

        assertThat(scalar(sqls.get("solved-rate"))).isEqualTo("0.3333");
        assertThat(scalar(sqls.get("feedback-coverage"))).isEqualTo("0.75");
        assertThat(scalar(sqls.get("citation-rate"))).isEqualTo("0.25");
        // unsolvedReason 是 ENUM，GROUP_CONCAT ORDER BY 按枚举声明序（WRONG_INFO<HARD_TO_UNDERSTAND<NOT_RESOLVED）
        // 非字母序——V7 ENUM 声明序即看板展示序，钉死防漂移。
        assertThat(scalar(sqls.get("unsolved-reasons"))).isEqualTo("WRONG_INFO=1,NOT_RESOLVED=1");
        assertThat(scalar(sqls.get("miss-rate"))).isEqualTo("0.4");
        assertThat(scalar(sqls.get("p95-latency"))).isEqualTo("9000");
        assertThat(scalar(sqls.get("p95-first-token"))).isEqualTo("250");
        // daily-outcome 是多行看板查询：跳过日期列（值随运行日变动），钉住 (finishReason, c) 分布
        String daily = jdbc.queryForList(sqls.get("daily-outcome")).stream()
                .map(r -> {
                    List<Object> v = new ArrayList<>(r.values()); // d, finishReason, c 序
                    return v.get(1) + "=" + v.get(2);
                })
                .collect(Collectors.joining(","));
        assertThat(daily).isEqualTo("answered=2,fallback=1,off_topic=1,rejected=1");
    }

    // ---- 播种 ----

    void seed() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ns-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        String uid = jdbc.queryForObject("SELECT id FROM users ORDER BY createdAt DESC LIMIT 1", String.class);
        String sid = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 'ns', ?, ?)",
                sid, uid, now, now);
        msg(sid, "assistant", "a1",
                "[{\"sourceType\":\"guide\",\"sourceId\":\"g1\",\"title\":\"T\",\"slug\":\"t\",\"score\":0.9}]",
                "solved", null, now);
        msg(sid, "assistant", "a2", null, "unsolved", "WRONG_INFO", now);
        msg(sid, "assistant", "a3", null, "unsolved", "NOT_RESOLVED", now);
        msg(sid, "assistant", "a4", null, null, null, now); // 无反馈（coverage 分母）
        msg(sid, "user", "u1", null, null, null, now);       // user 行不入围
        log(sid, "q1", 1, "0.9000", 800, 50, 0, 0, "answered");
        log(sid, "q2", 1, "0.8000", 1200, 100, 0, 0, "answered");
        log(sid, "q3", 0, "0.3500", 3000, 150, 0, 0, "fallback");
        log(sid, "q4", 0, null, 5000, 250, 0, 1, "off_topic");
        log(null, "q5", 0, null, 9000, null, 1, 0, "rejected"); // 审拒先于建档：sessionId NULL
    }

    void msg(String sid, String role, String content, String citations,
             String solved, String reason, LocalDateTime now) {
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, citations, solvedStatus,"
                        + " unsolvedReason, moderated, truncated, createdAt) VALUES (?,?,?,?,?,?,?,0,0,?)",
                UUID.randomUUID().toString(), sid, role, content, citations, solved, reason, now);
    }

    void log(String sid, String q, int hit, String top, Integer latency, Integer first,
             int modFlag, int offTopic, String finish) {
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs, firstTokenMs,"
                        + " moderationFlag, offTopic, finishReason, createdAt) VALUES (?,?,?,?,?,?,?,?,?,?)",
                sid, q, hit, top, latency, first, modFlag, offTopic, finish, LocalDateTime.now());
    }

    // ---- 脚本解析与执行 ----

    /** 仓库根 docs/eval/north-star.sql（mvn 工作目录=backend 时上跳一级，同 QaEvalTest.write 规则）。 */
    Map<String, String> parseSqlFile() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if ("backend".equals(String.valueOf(root.getFileName()))) {
            root = root.getParent();
        }
        Map<String, String> out = new LinkedHashMap<>();
        String key = null;
        StringBuilder buf = new StringBuilder();
        for (String line : Files.readAllLines(root.resolve("docs").resolve("eval").resolve("north-star.sql"),
                StandardCharsets.UTF_8)) {
            Matcher m = MARKER.matcher(line);
            if (m.find()) {
                if (key != null) {
                    out.put(key, buf.toString().trim());
                }
                key = m.group(1);
                buf = new StringBuilder();
            } else if (key != null && !line.startsWith("--")) {
                buf.append(line).append('\n');
            }
        }
        if (key != null) {
            out.put(key, buf.toString().trim());
        }
        return out;
    }

    /** 单值查询：BigDecimal 去尾零（ROUND(x,4) 返回 0.7500 → 0.75），其余 String.valueOf。 */
    String scalar(String sql) {
        Object v = jdbc.queryForList(sql).get(0).values().iterator().next();
        return v instanceof BigDecimal b ? b.stripTrailingZeros().toPlainString() : String.valueOf(v);
    }
}
