package com.myfirstproject.backend.guides.facts;

import java.time.LocalDateTime;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code attraction_refresh_run} 的<b>唯一写入口</b>（add-weekly-fact-auto-refresh §2.1 的表 /
 * design D8·D9 / tasks §3.3）。与 {@link AttractionFieldHistory} 同一套道理：D7 让"值没变"的轮次
 * 在字段历史里一行都不留，那"这个景点上一轮采到了吗"就没有任何地方能回答，D9 的
 * {@code zeroRunStreak} 更无从算起——轮次表按「每轮 × 每景点」留一行，零产出也留。
 *
 * <p><b>两条通路共用同一条 INSERT</b>（{@link #upsert}），只在传播行为上分岔，这不是绕弯：
 * <ul>
 *   <li>{@link #record} 挂在外层事务里 ⇒ 成功轮的账与业务写入同生共死。业务写失败回滚时，
 *       账本上不能凭空多出一行"这轮 applied 了 2 个字段"。</li>
 *   <li>{@link #recordRefusal} 用 {@code REQUIRES_NEW} ⇒ 整轮拒写本身就发生在即将抛出的
 *       事务里，跟着回滚就等于 D8 的"连续拒写次数"永远读到 0。拒写必须留账，才谈得上无人值守。</li>
 * </ul>
 *
 * <p>{@code ON DUPLICATE KEY UPDATE}：同一 {@code runId} 重跑（作业侧重试）SHALL NOT 变成 500。
 * 幂等口径与 R13 S13.4"重跑不是错误、不报 409"同向。
 */
@Component
public class AttractionRefreshRunLog {

    /** 本轮真改了字段。 */
    public static final String APPLIED = "applied";
    /** 本轮采到了、但值与现值一字未变（D7 ⇒ 零写入，不等于没采到）。 */
    public static final String UNCHANGED = "unchanged";
    /** 本轮该景点没产出候选（源页没拿到字段／robots 拒绝等），只有作业侧知道，故由后续轮次补记。 */
    public static final String SKIPPED = "skipped";
    /** 整轮被预算门拒掉（design D4）。 */
    public static final String REFUSED = "refused";

    private final JdbcTemplate jdbc;

    public AttractionRefreshRunLog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 成功轮：与业务写入同一事务。 */
    public void record(String runId, String attractionId, LocalDateTime ranAt, String outcome, String detail,
            int appliedFields, int zeroRunStreak) {
        upsert(runId, attractionId, ranAt, outcome, detail, appliedFields, zeroRunStreak);
    }

    /** 拒写轮：必须活过外层回滚，否则"连续拒写"无处可查（D8）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordRefusal(String runId, String attractionId, LocalDateTime ranAt, String detail,
            int carriedStreak) {
        upsert(runId, attractionId, ranAt, REFUSED, detail, 0, carriedStreak);
    }

    private void upsert(String runId, String attractionId, LocalDateTime ranAt, String outcome, String detail,
            int appliedFields, int zeroRunStreak) {
        jdbc.update("INSERT INTO attraction_refresh_run"
                        + " (runId, attractionId, ranAt, outcome, detail, appliedFields, zeroRunStreak)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)"
                        + " ON DUPLICATE KEY UPDATE ranAt = VALUES(ranAt), outcome = VALUES(outcome),"
                        + " detail = VALUES(detail), appliedFields = VALUES(appliedFields),"
                        + " zeroRunStreak = VALUES(zeroRunStreak)",
                runId, attractionId, java.sql.Timestamp.valueOf(ranAt), outcome, detail, appliedFields,
                zeroRunStreak);
    }

    /**
     * 该景点<b>上一轮</b>的 streak（无历史则 0）。刻意排除本 runId：重跑同一轮时不能把自己
     * 当成"上一轮"，否则一次重试就把 streak 推高一格，D9 的判据就成了"重跑几次算几轮没采到"。
     */
    public int previousStreak(String runId, String attractionId) {
        var rows = jdbc.queryForList("SELECT zeroRunStreak FROM attraction_refresh_run"
                        + " WHERE attractionId = ? AND runId <> ? ORDER BY ranAt DESC, runId DESC LIMIT 1",
                Integer.class, attractionId, runId);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    /**
     * 最近一次<b>成功轮</b>的 ranAt（UTC），无则 {@code null}（design D8 的 {@code lastSuccessRunAt}）。
     *
     * <p>"成功"＝该轮至少有一行 {@code outcome <> 'refused'}。被预算整轮拒时只写过 {@code refused} 行
     * （{@link #recordRefusal} 的 {@code REQUIRES_NEW} 越过了那次回滚），那种轮不算成功——否则
     * "上一次成功是什么时候"会把一次 409 报成好消息，正是 D8 要消灭的静默失败。同 {@code runId} 重跑
     * 成功时 PK 会把 {@code refused} 行翻成 {@code applied}，这行读法自然把它认作成功轮，无需特判。
     */
    public LocalDateTime lastSuccessRanAt() {
        var rows = jdbc.queryForList(
                "SELECT MAX(ranAt) FROM attraction_refresh_run WHERE outcome <> 'refused'",
                java.sql.Timestamp.class);
        if (rows.isEmpty() || rows.get(0) == null) {
            return null;
        }
        return rows.get(0).toLocalDateTime();
    }

    /** 最近一次成功轮里全部景点真写入的字段数之和（design D8 的 {@code lastApplied}）。 */
    public int appliedInLatestSuccessRound() {
        var rows = jdbc.queryForList("SELECT COALESCE(SUM(appliedFields), 0) FROM attraction_refresh_run"
                        + " WHERE runId = (SELECT runId FROM attraction_refresh_run WHERE outcome <> 'refused'"
                        + "  ORDER BY ranAt DESC, runId DESC LIMIT 1)",
                Integer.class);
        return rows.isEmpty() || rows.get(0) == null ? 0 : rows.get(0);
    }

    /**
     * 从最近一轮往回数「连续几轮整轮被拒」（design D8 的 {@code consecutiveRefusals}）。
     *
     * <p>数的是"最近是否一直在被拒"而非"历史上拒过几次"：一旦往回碰到某个 {@code runId} 有非拒行，链就断。
     * 每个 {@code runId} 一行、按其 {@code MAX(ranAt)} 从新到旧排；某轮 {@code anySuccess=1} 即停。
     * 这让"放宽预算重跑成功"立刻把计数归零（D4 的告警语义：连续拒写才要人看）。
     */
    public int consecutiveRefusals() {
        var rounds = jdbc.queryForList("SELECT MAX(CASE WHEN outcome <> 'refused' THEN 1 ELSE 0 END) AS anySuccess"
                + " FROM attraction_refresh_run GROUP BY runId ORDER BY MAX(ranAt) DESC, runId DESC", Integer.class);
        int streak = 0;
        for (Integer anySuccess : rounds) {
            if (anySuccess != null && anySuccess == 1) {
                break;
            }
            streak++;
        }
        return streak;
    }
}
