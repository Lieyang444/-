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
}
