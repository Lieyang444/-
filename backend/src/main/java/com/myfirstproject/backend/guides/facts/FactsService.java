package com.myfirstproject.backend.guides.facts;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.IndexOutbox;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.guides.ContentFields;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 候选事实的三段式人工通道（add-attraction-fact-collection R13/R14）。
 *
 * <p>结构性事实：<b>本类没有任何一条路径能在无人点"采纳"的情况下改动
 * {@code attractions}/{@code attraction_guides}</b>——导入只写 {@code attraction_facts}
 * （status 恒 {@code pending}），采纳只按 {@code apply} 点名的列写，且从不碰
 * {@code status}/{@code publishedAt}（S14.2 零自动发布）。
 *
 * <p>三个方法各自单事务（S13.2 末句、S14.7）：违例即整批回滚，不留半条候选、不留半列值。
 * 索引侧只走既有 {@link IndexOutbox}（S14.5 零新路径），采纳不记 PV、不写 ai_query_log。
 */
@Service
public class FactsService {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final String NOT_FOUND_MSG = "Resource not found.";
    /** 采纳面写 attraction 列的映射（openHours 是 JSON 列，其余是文本列）。 */
    private static final Set<String> TEXT_COLUMNS =
            Set.of("nameEn", "nameZh", "description", "ticketPriceNote", "addressEn");

    private final JdbcTemplate jdbc;
    private final SnapshotStore store;
    private final IndexOutbox outbox;

    public FactsService(JdbcTemplate jdbc, SnapshotStore store, IndexOutbox outbox) {
        this.jdbc = jdbc;
        this.store = store;
        this.outbox = outbox;
    }

    // ===== import（R13）=====

    /**
     * S13.4：幂等判据是 {@code UNIQUE(snapshotSha)}——重跑同一快照返回 200 {@code inserted:0}，
     * 不是 409（"再跑一次"不是错误，报 409 会把作业逼成 try/except 吞异常）。
     * 同批内出现两条同快照也按 skipped 计（否则第二次撞 UNIQUE 直接 500）。
     */
    @Transactional
    public Map<String, Object> importFacts(JsonNode body) {
        ImportValidator.Outcome out = ImportValidator.validate(body, validatorCtx());
        if (out.hasErrors()) {
            throw invalid(out.errors());
        }
        LocalDateTime now = nowTs();
        Set<String> seen = new LinkedHashSet<>();
        int inserted = 0;
        int skipped = 0;
        for (ImportValidator.Parsed p : out.parsed()) {
            if (!seen.add(p.snapshotSha()) || alreadyStored(p.snapshotSha())) {
                skipped++;
                continue;
            }
            jdbc.update("INSERT INTO attraction_facts (id, attractionId, sourceKind, sourceUrl, sourceTitle,"
                            + " capturedAt, snapshotPath, snapshotSha, extractor, payloadJson, status,"
                            + " createdAt, updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?, 'pending', ?, ?)",
                    Uuid7.next(), p.attractionId(), p.sourceKind(), p.sourceUrl(), p.sourceTitle(),
                    Timestamp.valueOf(p.capturedAt()), p.snapshotPath(), p.snapshotSha(), p.extractor(),
                    payloadJson(p), Timestamp.valueOf(now), Timestamp.valueOf(now));
            inserted++;
        }
        // LinkedHashMap：响应键序即契约（ResponseShapeWhitelistTest 用 containsExactly 钉键序），
        // Map.of 的迭代序不保证，不能让契约门看 JDK 心情
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("inserted", inserted);
        view.put("skipped", skipped);
        return view;
    }

    private ImportValidator.Ctx validatorCtx() {
        return new ImportValidator.Ctx() {
            @Override
            public Optional<SnapshotStore.Snapshot> snapshot(String snapshotPath) {
                return store.read(snapshotPath);
            }

            @Override
            public boolean attractionExists(String attractionId) {
                return count("SELECT COUNT(*) FROM attractions WHERE id = ?", attractionId) > 0;
            }

            @Override
            public LocalDateTime now() {
                return nowTs();
            }
        };
    }

    /** payloadJson＝{字段:{value,evidence}}：值与"从快照哪句话抄来的"同存，追责不需翻作业日志。 */
    private static String payloadJson(ImportValidator.Parsed p) {
        ObjectNode root = OM.createObjectNode();
        for (Map.Entry<String, JsonNode> e : p.values().entrySet()) {
            ObjectNode entry = root.putObject(e.getKey());
            entry.set("value", e.getValue());
            entry.put("evidence", p.evidences().get(e.getKey()));
        }
        return root.toString();
    }

    private boolean alreadyStored(String snapshotSha) {
        return count("SELECT COUNT(*) FROM attraction_facts WHERE snapshotSha = ?", snapshotSha) > 0;
    }

    private int count(String sql, Object arg) {
        Integer n = jdbc.queryForObject(sql, Integer.class, arg);
        return n == null ? 0 : n;
    }

    // ===== accept（R14）=====

    /**
     * 逐字段采纳。三点值得写明：
     * <ol>
     *   <li>{@code apply:[]} 与"表外名"是<b>两种</b>判罚：空数组是误用（VALIDATION_FAILED），
     *       表外名（含未准用的 {@code rating}）是白名单外（UNKNOWN_FIELD，S14.8）——后者短路在前，
     *       与全局判定序 MALFORMED → UNKNOWN_FIELD → 字段校验 同形。</li>
     *   <li>{@code lastVerifiedAt} 只能落在 {@code attraction_guides}（该列 NOT NULL 且只在 guide 行上），
     *       故没有 guide 行的景点<b>无处盖复核章</b> → 按"事实无处可落"复用 {@code FACT_NOT_MATCHED}，
     *       绝不凭空造一行 bodyMd 来容纳它。</li>
     *   <li>写侧按候选里存的<b>归一化值</b>再过一次 {@link ContentFields}（S14.7 的"写侧被拒则全回滚"），
     *       这样库里被手工改过的脏值也过不去。</li>
     * </ol>
     */
    @Transactional
    public Map<String, Object> accept(String id, JsonNode body) {
        Candidate row = load(id);
        if (!"pending".equals(row.status())) {
            throw stateConflict();
        }
        List<String> apply = parseApplyNames(body, row);
        List<FieldError> errs = new ArrayList<>();
        LocalDate verified = ContentFields.dateOrErr(body, "lastVerifiedAt", errs, todayUtc());
        if (verified == null) {
            // 列 NOT NULL：缺日期就写不出"谁在什么时候确认的"，静默补今天＝伪造复核时间，故必输入
            errs.add(new FieldError("lastVerifiedAt", "This field is required."));
        }
        if (row.attractionId() == null) {
            errs.add(new FieldError("attractionId",
                    "This candidate is not aligned to an attraction yet; align it manually first.",
                    "FACT_NOT_MATCHED"));
        } else if (count("SELECT COUNT(*) FROM attractions WHERE id = ?", row.attractionId()) == 0) {
            errs.add(new FieldError("attractionId", "The aligned attraction no longer exists.", "FACT_NOT_MATCHED"));
        }
        String guideId = row.attractionId() == null ? null : jdbc.queryForList(
                "SELECT id FROM attraction_guides WHERE attractionId = ?", String.class, row.attractionId())
                .stream().findFirst().orElse(null);
        if (row.attractionId() != null && guideId == null) {
            errs.add(new FieldError("attractionId",
                    "This attraction has no guide row, so lastVerifiedAt has nowhere to land.",
                    "FACT_NOT_MATCHED"));
        }
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }

        ObjectNode shape = OM.createObjectNode();
        for (String f : apply) {
            if (!"sourceLinks".equals(f)) {
                shape.set(f, row.values().get(f));
            }
        }
        List<FieldError> shapeErrs = new ArrayList<>();
        for (String f : apply) {
            if ("openHours".equals(f)) {
                ContentFields.openHoursJson(shape, shapeErrs);
            } else if (!"sourceLinks".equals(f)) {
                ContentFields.textOrErr(shape, f, ContentFields.ATTRACT_TEXT_CAPS.get(f), true, shapeErrs);
            }
        }
        if (!shapeErrs.isEmpty()) {
            throw invalid(shapeErrs);
        }

        writeAttractionColumns(row.attractionId(), apply, row);
        String mergedLinks = apply.contains("sourceLinks") ? mergedSourceLinks(guideId, row) : null;
        jdbc.update("UPDATE attraction_guides SET lastVerifiedAt = ?"
                        + (mergedLinks == null ? "" : ", sourceLinks = ?") + ", updatedAt = ? WHERE id = ?",
                mergedLinks == null
                        ? new Object[] {java.sql.Date.valueOf(verified), Timestamp.valueOf(nowTs()), guideId}
                        : new Object[] {java.sql.Date.valueOf(verified), mergedLinks,
                                Timestamp.valueOf(nowTs()), guideId});
        enqueueIfPublished(row.attractionId());

        LocalDateTime now = nowTs();
        jdbc.update("UPDATE attraction_facts SET status = 'accepted', appliedFields = ?, appliedAt = ?,"
                        + " decidedBy = ?, updatedAt = ? WHERE id = ?",
                OM.writeValueAsString(apply), Timestamp.valueOf(now), AuthContext.require().sub(),
                Timestamp.valueOf(now), id);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", id);
        view.put("status", "accepted");
        view.put("applied", apply);
        return view;
    }

    /**
     * S7.1 末句的唯一判据所在：draft/offline 态内容 SHALL NOT 产生任何 {@code index_outbox} 行。
     *
     * <p>§3.5 之前采纳面是<b>无条件</b>入队的，于是库里存在一处 draft 零泄漏口径的旁路：给草稿景点
     * 写一次事实 ⇒ 消费者把这份尚未发布的正文嵌进 {@code doc_embeddings}、从此可被检索引用。
     * 判据写成这一个方法，是因为 §3.6 的<b>回滚</b>也要入队（还原后的旧值同样得同步回向量库）——
     * D3 禁的是"口径复制成两套"，不是"多一个调用方"；调用方多一个而判据只有一个，才是可审的形态。
     *
     * <p>{@code op} 恒为 {@code UPSERT}、{@code version} 单调 +1 的口径在 {@link IndexOutbox} 里：
     * 全仓对 {@code index_outbox} 的 INSERT 语句只许出现在那一处（{@code AutoRefreshOutboxTest}
     * 用源码扫描钉死，它按字面匹配，连注释也算——所以这里刻意不把那条 SQL 原样抄一遍）。
     */
    public void enqueueIfPublished(String attractionId) {
        if ("published".equals(jdbc.queryForObject("SELECT status FROM attractions WHERE id = ?",
                String.class, attractionId))) {
            outbox.enqueue("attraction", attractionId, "UPSERT");
        }
    }

    /** 白名单裁决（UNKNOWN_FIELD 短路）＋"候选里必须真有这个值"（VALIDATION_FAILED，S14.1）。 */
    private static List<String> parseApplyNames(JsonNode body, Candidate row) {
        JsonNode apply = body.get("apply");
        if (apply == null || !apply.isArray()) {
            throw invalid(List.of(new FieldError("apply", "Must be an array of field names.")));
        }
        if (apply.isEmpty()) {
            // S14.1：空数组必为误用。把它读成"整行覆盖"＝一次无人签名的批量改写，绝不采纳此解释
            throw invalid(List.of(new FieldError("apply", "At least one field name is required.")));
        }
        List<String> names = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (JsonNode n : apply) {
            if (!n.isString()) {
                throw invalid(List.of(new FieldError("apply", "apply must be an array of field names.")));
            }
            String f = n.asString();
            if (!ImportValidator.APPLY_WHITELIST.contains(f)) {
                rejected.add(f);
            } else if (!names.contains(f)) {
                names.add(f);
            }
        }
        if (!rejected.isEmpty()) {
            String f = rejected.get(0);
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + f + "' is not accepted.",
                    List.of(new FieldError("apply", "Field '" + f + "' is not accepted.")));
        }
        List<FieldError> absent = new ArrayList<>();
        for (String f : names) {
            if (!row.values().containsKey(f)) {
                absent.add(new FieldError(f, "The candidate carries no value for this field."));
            }
        }
        if (!absent.isEmpty()) {
            throw invalid(absent);
        }
        return names;
    }

    /** 只写 apply 点名的列；列名恒出自 APPLY_WHITELIST（不可注入），updatedAt 单点补齐。 */
    private void writeAttractionColumns(String attractionId, List<String> apply, Candidate row) {
        List<String> sets = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (String f : apply) {
            JsonNode v = row.values().get(f);
            if ("openHours".equals(f)) {
                sets.add("openHours = ?");
                args.add(v.toString());
            } else if (TEXT_COLUMNS.contains(f)) {
                sets.add(f + " = ?");
                args.add(v.asString());
            }
        }
        if (sets.isEmpty()) {
            return;
        }
        args.add(Timestamp.valueOf(nowTs()));
        args.add(attractionId);
        jdbc.update("UPDATE attractions SET " + String.join(", ", sets) + ", updatedAt = ? WHERE id = ?",
                args.toArray());
    }

    /** S14.4：出处以 {title: sourceTitle|host, url: sourceUrl} 追加，条数/前缀仍走同一条 0–5 规则。 */
    private String mergedSourceLinks(String guideId, Candidate row) {
        String current = jdbc.queryForObject(
                "SELECT sourceLinks FROM attraction_guides WHERE id = ?", String.class, guideId);
        ArrayNode merged = OM.createArrayNode();
        if (current != null && !current.isBlank()) {
            JsonNode parsed = OM.readTree(current);
            if (parsed.isArray()) {
                parsed.forEach(merged::add);
            }
        }
        ObjectNode link = merged.addObject();
        link.put("title", row.sourceTitle() == null || row.sourceTitle().isBlank()
                ? host(row.sourceUrl()) : row.sourceTitle());
        link.put("url", row.sourceUrl());
        ObjectNode wrapper = OM.createObjectNode();
        wrapper.set("sourceLinks", merged);
        List<FieldError> errs = new ArrayList<>();
        ContentFields.sourceLinksJson(wrapper, errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        return merged.toString();
    }

    static String host(String url) {
        String s = url.replaceFirst("^https?://", "");
        int slash = s.indexOf('/');
        return slash < 0 ? s : s.substring(0, slash);
    }

    // ===== 自动面终态（add-weekly-fact-auto-refresh D10 ④）=====

    /**
     * 自动采纳落 {@code auto_applied}。{@link #accept} 刚把这行写成 {@code accepted}——自动面复用
     * 人工面那条实现是刻意的（同一道白名单门、同一次形状核验、同一条 outbox 入队），这里只把
     * "谁裁的"从"某个 operator 点了采纳"改成"作业裁的"，好让自动量不混进人工统计。
     *
     * <p>{@code updatedAt} 刻意不再盖第二次：accept 里那一次就是这行最后的改动时刻，
     * 再盖一次就有两个"这行什么时候定的"答案。
     */
    @Transactional
    public void markAutoApplied(String id) {
        jdbc.update("UPDATE attraction_facts SET status = 'auto_applied' WHERE id = ?", id);
    }

    /**
     * 值未变的候选落 {@code auto_skipped}：D7 让它零写入，但 D10 ④ 要它落终态——7 天节奏下
     * {@code snapshotSha} 逐周必变（实测：故宫同一页只差一行天气），留在 {@code pending} 就是
     * 每周 ~19 行、一年 ~250 行运营噪声。
     *
     * <p>{@code appliedFields} / {@code appliedAt} / {@code decidedBy} 一律不填：它没应用过任何字段，
     * 也没有任何人做过裁决。给自动终态伪造一个人的签名，等于把审计痕迹变成谎言（D5）。
     */
    @Transactional
    public void markAutoSkipped(String id) {
        jdbc.update("UPDATE attraction_facts SET status = 'auto_skipped', updatedAt = ? WHERE id = ?",
                Timestamp.valueOf(nowTs()), id);
    }

    // ===== reject（S14.6）=====

    /** 驳回对业务表与 outbox 零影响：本方法只 UPDATE 候选自己。 */
    @Transactional
    public Map<String, Object> reject(String id, JsonNode body) {
        Candidate row = load(id);
        if (!"pending".equals(row.status())) {
            throw stateConflict();
        }
        List<FieldError> errs = new ArrayList<>();
        String reason = ContentFields.textOrErr(body, "reason", 200, true, errs);
        if (!errs.isEmpty()) {
            throw invalid(errs);
        }
        LocalDateTime now = nowTs();
        jdbc.update("UPDATE attraction_facts SET status = 'rejected', rejectReason = ?, decidedBy = ?,"
                        + " updatedAt = ? WHERE id = ?",
                reason, AuthContext.require().sub(), Timestamp.valueOf(now), id);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", id);
        view.put("status", "rejected");
        view.put("reason", reason);
        return view;
    }

    // ===== 底座 =====

    /** 候选行＋已归一化的值表（payloadJson 反解，accept 只认这份，不回头读快照）。 */
    private record Candidate(String id, String attractionId, String status, String sourceUrl,
                             String sourceTitle, Map<String, JsonNode> values) {
    }

    private Candidate load(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, attractionId, status, sourceUrl, sourceTitle, payloadJson FROM attraction_facts"
                        + " WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw notFound();
        }
        Map<String, Object> r = rows.get(0);
        JsonNode payload = OM.readTree(String.valueOf(r.get("payloadJson")));
        Map<String, JsonNode> values = new LinkedHashMap<>();
        for (String key : payload.propertyNames()) {
            values.put(key, payload.path(key).path("value"));
        }
        return new Candidate((String) r.get("id"), (String) r.get("attractionId"), (String) r.get("status"),
                (String) r.get("sourceUrl"), (String) r.get("sourceTitle"), values);
    }

    private static LocalDateTime nowTs() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static LocalDate todayUtc() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static ApiException invalid(List<FieldError> errs) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errs);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", NOT_FOUND_MSG);
    }

    private static ApiException stateConflict() {
        return new ApiException(HttpStatus.CONFLICT, "FACT_STATE_CONFLICT",
                "This candidate has already been decided.");
    }
}
