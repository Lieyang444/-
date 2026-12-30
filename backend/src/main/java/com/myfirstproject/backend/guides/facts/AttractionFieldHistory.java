package com.myfirstproject.backend.guides.facts;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import com.myfirstproject.backend.common.Uuid7;

/**
 * {@code attraction_field_history} 的唯一写入口（add-weekly-fact-auto-refresh tasks 2.2 / design D5·D10）。
 *
 * <p>人工采纳与自动采纳 SHALL 共用这一个入口：两面的区别只在 {@code actor} 字符串
 * （自动面 {@code auto:refresh}，人工面 {@code operator:<sub>}），不在两套 SQL。
 * 出现第二套写入路径，"谁改的"这个问题就只有一半的历史能回答。
 *
 * <p>两条口径写在这里而不是调用方：
 * <ol>
 *   <li><b>{@code valueHash} = 新值 canonical JSON 的 sha256</b>（与 {@link SnapshotStore#sha256} 同构）。
 *       它是 D7"值相同就不写"的输入，<b>不是</b>幂等键——实测证明 {@code snapshotSha} 跨天必变
 *       （{@code docs/collect/runs/20261229T131042Z.md} §跨天对照），而回滚会让同一值合法复现，
 *       所以 V28 刻意不给它任何索引/唯一约束（见迁移头部 ②）。</li>
 *   <li><b>{@code prevValue} 存改前的 canonical JSON</b>，NULL 专指"该字段此前未填"——
 *       回滚要把"未填"也还原成未填，不能拿 NULL 当空串。</li>
 * </ol>
 */
@Component
public class AttractionFieldHistory {

    private final JdbcTemplate jdbc;

    public AttractionFieldHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 一条历史。{@code prevValue}/{@code factId} 可空；{@code valueHash} 恒非空（口径见类注释）。 */
    public record Entry(String id, String attractionId, String field, String prevValue, String valueHash,
            String factId, String runId, String actor, LocalDateTime appliedAt) {
    }

    /** 记一次字段写入。调用方负责"值真变了"（D7）与事务边界，本类只保证一行账落对。 */
    public void record(String attractionId, String field, String prevCanonicalJson, String newCanonicalJson,
            String factId, String runId, String actor, LocalDateTime appliedAt) {
        // 回滚会把字段还原成"此前未填"，此时新值根本没有 canonical 串。valueHash 的口径是"写入后新值的
        // sha256"，所以给它 JSON 的 null 字面量——`canonicalJson(NullNode)` 渲染出来也正是这 4 个字符，
        // 两种写法在 D10 的值级比较里同形，不会出现"未填有两个 hash"。
        jdbc.update("INSERT INTO attraction_field_history"
                        + " (id, attractionId, field, prevValue, valueHash, factId, runId, actor, appliedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                Uuid7.next(), attractionId, field, prevCanonicalJson,
                valueHash(newCanonicalJson == null ? "null" : newCanonicalJson), factId, runId,
                actor, Timestamp.valueOf(appliedAt));
    }

    /**
     * 某轮的全部历史，最新在前——rollback {runId} 按此顺序倒序还原（D5 / tasks §3.6）。
     *
     * <p>序出自 V30 的单调 {@code seq}，<b>不是</b> {@code appliedAt}/{@code id}。理由不是"更精确"，是
     * "那两列根本不构成序"：{@code appliedAt} 只到毫秒，一次 auto-accept 循环里两条历史几乎必然同值；
     * 而 {@code Uuid7} 同毫秒内 {@code rand_a} 随机 ⇒ {@code id DESC} 在那个区间里与写入先后无关。
     * 同一 runId 重跑时同一字段会有两条不同 {@code prevValue}，倒序抛硬币就把字段停在中间值上——
     * 静默错值，且只在回滚这条路上坏（详见 {@code V30__attraction_field_history_seq.sql} 头部 ②）。
     */
    public List<Entry> byRun(String runId) {
        return jdbc.query("SELECT id, attractionId, field, prevValue, valueHash, factId, runId, actor, appliedAt"
                        + " FROM attraction_field_history WHERE runId = ? ORDER BY seq DESC",
                ENTRY, runId);
    }

    /** D10 的口径所在：同一份 canonical JSON 永远得到同一个 hash，与景点、轮次、actor 无关。 */
    public static String valueHash(String canonicalJson) {
        return SnapshotStore.sha256(canonicalJson.getBytes(StandardCharsets.UTF_8));
    }

    private static final RowMapper<Entry> ENTRY = (rs, n) -> {
        Timestamp prev = rs.getTimestamp("appliedAt");
        return new Entry(rs.getString("id"), rs.getString("attractionId"), rs.getString("field"),
                rs.getString("prevValue"), rs.getString("valueHash"), rs.getString("factId"),
                rs.getString("runId"), rs.getString("actor"),
                prev == null ? null : prev.toLocalDateTime());
    };
}
