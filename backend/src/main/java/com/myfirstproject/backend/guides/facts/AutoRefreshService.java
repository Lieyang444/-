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
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 自动采纳面（add-weekly-fact-auto-refresh §3.1/§3.2 / design D2·D7·D10）。
 *
 * <p><b>它不写 {@code attractions} 一个字节。</b>真写入全部交给 {@link FactsService#accept}——
 * 同一道白名单门、同一次 {@code ContentFields} 值形状核验、同一条 {@code IndexOutbox} 入队实现
 * （R7 S7.1 禁止复制第二套 {@code version++}）。本类只做人工面本来由"人"承担的三件事：
 * 挑字段（D2 白名单 + D7 值级 diff）、记账（{@link AttractionFieldHistory}）、
 * 落候选终态（D10 ④ 的 {@code auto_applied}/{@code auto_skipped}，仍经 {@link FactsService} 写）。
 *
 * <p>拒绝分支的判罚形状与 R14 人工面<b>逐字同形</b>（§3.4）：未知候选 404 {@code NOT_FOUND}
 * 同 S14.6、未对齐候选 400 {@code FACT_NOT_MATCHED} 同 S14.3、空 {@code ids} 400 同 S14.1。
 * 同一批候选先过自动面、剩下的进人工队列，两条通路对一个输入给两种码，运营就得记两套规则。
 * 未对齐候选是<b>等人的活</b>，所以它留在 {@code pending}——自动面无权把它判成任何终态。
 *
 * <p>两道门的判罚形状刻意不同：
 * <ul>
 *   <li>候选携带自动面白名单外的字段 ⇒ 整请求 400 {@code UNKNOWN_FIELD}，
 *       {@code fieldErrors[0].field} 点名<b>那个字段</b>（不是 {@code ids}）。
 *       自由文本未经 A4 审核进公开站是 Critical，"自动"不是它的例外通道（proposal 风险表第 3 行）。</li>
 *   <li>值与现值相同 ⇒ {@code applied:0} 且零入队、零历史。实测 {@code snapshotSha} 跨天必变
 *       （{@code docs/collect/runs/20261229T131042Z.md} §跨天对照），所以这里判的是<b>值</b>；
 *       判 sha 等于每周白付一遍重嵌成本（D10）。</li>
 * </ul>
 */
@Service
public class AutoRefreshService {

    /** D2：自动面只碰这四个结构化事实字段；{@code description}/{@code nameZh}/{@code nameEn}/{@code rating} 一律门外。 */
    static final Set<String> AUTO_FIELDS = Set.of("openHours", "ticketPriceNote", "addressEn", "sourceLinks");
    /** 历史与账本上"谁干的"——与人工面 {@code operator:<sub>} 一眼可分（D5）。 */
    static final String ACTOR = "auto:refresh";
    /**
     * 回滚写的历史行挂在 {@code rollback:<runId>} 下（§3.6）。为什么不复用原 runId：
     * {@link AttractionFieldHistory#byRun} 是"整轮还原"的唯一取数口，把还原行混进原轮次里，
     * 第二次回滚就会去还原"上一次还原"，值在两态之间来回跳而账上看不出来。分开命名之后，
     * 这次回滚自己也能被 {@code rollback:rollback:<runId>} 再撤掉——每一层都可撤销。
     */
    static final String ROLLBACK_PREFIX = "rollback:";
    /** {@code runId} 上限＝列宽 {@code VARCHAR(40)} 减前缀；越界的输入以前会变成 MySQL 报错（500）。 */
    static final int RUN_ID_MAX = 40 - ROLLBACK_PREFIX.length();

    /** 预算门（D4）属性名。每请求现读 {@code Environment}，判例同 {@code app.admin.user-ids}。 */
    static final String BUDGET_PER_ATTRACTION = "app.auto-refresh.budget.per-attraction-fields";
    static final String BUDGET_GLOBAL = "app.auto-refresh.budget.global-fields";
    /**
     * 临时默认＝<b>结构上界</b>，不是经验值：单景点一轮至多改完白名单这 4 个字段，一轮至多 20 席
     * （{@code docs/collect/README.md:86} 一期上限）× 4。所以现在它只拦"形状失控"（同一景点重复出现、
     * ids 里塞了别的轮的候选），不假装已经定过阈值。U2 的经验数值由 tasks §6.2 实测后写回，
     * 届期改的是配置默认值，不是这段代码。
     */
    static final int DEFAULT_BUDGET_PER_ATTRACTION = AUTO_FIELDS.size();
    static final int DEFAULT_BUDGET_GLOBAL = 20 * AUTO_FIELDS.size();

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;
    private final FactsService facts;
    private final AttractionFieldHistory history;
    private final AttractionRefreshRunLog runs;
    private final Environment env;

    public AutoRefreshService(JdbcTemplate jdbc, FactsService facts, AttractionFieldHistory history,
            AttractionRefreshRunLog runs, Environment env) {
        this.jdbc = jdbc;
        this.facts = facts;
        this.history = history;
        this.runs = runs;
        this.env = env;
    }

    /** 一条候选的处置计划：改哪几个字段、每个字段的改前/改后 canonical 值。 */
    private record Plan(String factId, String attractionId, List<String> apply, List<String> skipped,
            Map<String, String> prev, Map<String, String> next) {
    }

    /**
     * 一请求一轮：先出完整计划（含白名单门，任何一条越界即整请求 400 且零写入），
     * 再逐候选交给 {@link FactsService#accept} 落库。计划与落库分开是"整轮原子"的前提。
     */
    @Transactional
    public Map<String, Object> autoAccept(JsonNode body) {
        String runId = requireRunId(body);
        List<String> ids = requireIds(body);
        List<String> roster = rosterOf(body);   // null＝作业侧没传全名单（U4），与"传了空数组"分岔

        List<Plan> plans = new ArrayList<>();
        int applied = 0;
        int skipped = 0;
        for (String id : ids) {
            Plan p = planOf(id);
            plans.add(p);
            applied += p.apply().size();
            skipped += p.skipped().size();
        }
        requireWithinBudget(runId, plans);   // 越界 ⇒ 这里就抛，下面一行都还没写过

        for (Plan p : plans) {
            if (p.apply().isEmpty()) {
                // D7：一个字段都没变 ⇒ 不调 accept、不入队、不记历史。但按 D10 ④ 落 auto_skipped 终态，
                // 否则这条候选下周又带着一个新 sha 回到人工队列里。
                facts.markAutoSkipped(p.factId());
                continue;
            }
            facts.accept(p.factId(), acceptBody(p.apply()));
            facts.markAutoApplied(p.factId());   // accept 写的是 accepted，这里换成自动面终态
            LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
            for (String f : p.apply()) {
                history.record(p.attractionId(), f, p.prev().get(f), p.next().get(f), p.factId(), runId, ACTOR, at);
            }
        }
        recordRound(runId, plans, roster);

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("applied", applied);
        view.put("skipped", skipped);
        view.put("attractions", (int) plans.stream().filter(p -> !p.apply().isEmpty())
                .map(Plan::attractionId).distinct().count());
        return view;
    }

    /**
     * 只读状态面板（design D8 / tasks §3.7）：无人值守的 7 天节奏里，一句话回答"上一次成功是什么时候"。
     *
     * <p>键集死在这五个、零增删（{@code ResponseShapeWhitelistTest} 钉死）——放 diff / 候选明细进来，
     * 就把自动面反噬成人工 accept 的换皮（D8 明确不做的事）。空态给 {@code null}/0，绝不 500：
     * "从没跑过"是一个必须能被读出来的合法状态，不是异常。
     *
     * <p>{@code lastBudget} 是<strong>当前生效的全局预算</strong>，不是那一轮的历史快照——预算是活的配置、
     * 系统没为每轮存副本。这条口径随 §5.1 delta 写进正文，别让"上轮预算"四个字被读成审计台账。
     */
    public Map<String, Object> refreshStatus() {
        LocalDateTime last = runs.lastSuccessRanAt();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("lastSuccessRunAt", last == null ? null : last.toInstant(ZoneOffset.UTC).toString());
        view.put("daysSinceSuccess", last == null ? null
                : java.time.temporal.ChronoUnit.DAYS.between(last.toLocalDate(), LocalDate.now(ZoneOffset.UTC)));
        view.put("lastBudget", env.getProperty(BUDGET_GLOBAL, Integer.class, DEFAULT_BUDGET_GLOBAL));
        view.put("lastApplied", runs.appliedInLatestSuccessRound());
        view.put("consecutiveRefusals", runs.consecutiveRefusals());
        return view;
    }

    /**
     * 整轮回滚（tasks §3.6 / design D5）：把 {@code runId} 那一轮改过的字段按历史倒序还原回 {@code prevValue}。
     *
     * <p>它是 proposal 风险表第 1、2 行（源页改版一次污染多个公开景点 / 提错票价与开放时间）唯一的
     * 缓解措施，所以判据按"能不能收场"来定，不按"实现方便"来定：
     * <ul>
     *   <li><b>倒序出自 V30 的 {@code seq}</b>（{@link AttractionFieldHistory#byRun}）。同一字段在一轮里
     *       有两条不同 {@code prevValue} 时（同 runId 重跑就会出现），按 {@code id DESC} 倒序就是抛硬币，
     *       抛错就把字段停在中间值上。</li>
     *   <li><b>还原走 D7 同一条律</b>：现值已等于 {@code prevValue} ⇒ 不写、不入队、不记历史。
     *       所以二次回滚必然 {@code reverted:0}，钮多点几遍不会白付重嵌成本。</li>
     *   <li><b>还原后按 §3.5 那唯一一处判据入队</b>（{@link FactsService#enqueueIfPublished}）：
     *       向量库不同步回旧值，"库里对了、检索里还是错的"是比错值更难查的事故；draft 景点回滚
     *       则零入队（S7.1 末句在回滚侧同样成立，不得留成旁路）。</li>
     *   <li><b>每个被碰到的景点只入队一次</b>，与采纳面"按景点不按字段"同口径。</li>
     * </ul>
     *
     * <p>两条刻意不做：不写 {@code attraction_refresh_run}（回滚既不是"采到了"也不是"没采到"，
     * 写进去就把 D9 的 {@code zeroRunStreak} 算歪）、不回退 {@code lastVerifiedAt}（复核章是
     * "某时刻确实看过"的账，回滚不该让那次动作没发生）。代价如实登记：若那一轮之后人工又改过同一字段，
     * 回滚会覆盖那次改动——但覆盖前那份值先落进还原行的 {@code prevValue}，没有任何一次改动不可恢复。
     */
    @Transactional
    public Map<String, Object> rollback(JsonNode body) {
        String runId = requireRunId(body);
        List<AttractionFieldHistory.Entry> entries = history.byRun(runId);
        if (entries.isEmpty()) {
            // 与 S14.6 同形：拿不到可还原的历史就是"这个 runId 不存在"，不是"什么都不做也算成功"
            throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.");
        }
        String actor = "operator:" + AuthContext.require().sub();   // 回滚是人按的钮，账上要分得清
        String undoRunId = ROLLBACK_PREFIX + runId;
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);

        int reverted = 0;
        Set<String> touched = new LinkedHashSet<>();
        for (AttractionFieldHistory.Entry e : entries) {
            // prevValue 列是 JSON 列：MySQL 存进去就重新渲染（冒号后补空格、按键长排键序），读回来
            // 已经不是当初写入的那串 canonical。拿它直接和 currentCanonical 比就是"紧凑串 vs 带空格串"，
            // 恒不等 ⇒ 每次回滚都把每个字段再写一遍、再入一次队（D7 在这条路上形同不存在）。
            // 所以先解析、再按同一套 canonical 化，两侧同形才可比。NULL 专指"此前未填"。
            JsonNode prevNode = e.prevValue() == null ? null : OM.readTree(e.prevValue());
            String target = prevNode == null ? null : canonicalJson(prevNode);
            String current = currentCanonical(e.field(), e.attractionId());
            if (Objects.equals(current, target)) {
                continue;                                              // D7：已经是这个值了
            }
            writeRestored(e.field(), e.attractionId(), prevNode);
            history.record(e.attractionId(), e.field(), current, target, null, undoRunId, actor, at);
            reverted++;
            touched.add(e.attractionId());
        }
        for (String attractionId : touched) {
            facts.enqueueIfPublished(attractionId);
        }

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("reverted", reverted);
        return view;
    }

    /**
     * 该字段现在的 canonical 值，口径与 {@link #prevNext} <b>必须逐字一致</b>——两边的形不同，
     * D7 那条 {@code Objects.equals} 就恒为 false，"已经是旧值了就别再写一遍"会退化成每次都写。
     * 故 {@code sourceLinks} 走同一个 {@link #currentLinks}，空数组在两侧都算 {@code null}。
     */
    private String currentCanonical(String field, String attractionId) {
        if ("sourceLinks".equals(field)) {
            ArrayNode current = currentLinks(attractionId);
            return current.isEmpty() ? null : canonicalJson(current);
        }
        if ("openHours".equals(field)) {
            String raw = first("SELECT openHours FROM attractions WHERE id = ?", attractionId);
            return raw == null || raw.isBlank() ? null : canonicalJson(OM.readTree(raw));
        }
        String raw = first("SELECT " + field + " FROM attractions WHERE id = ?", attractionId);
        return raw == null ? null : canonicalJson(text(raw));
    }

    /**
     * 写回旧值。三种列三种形，这是 §3.6 里唯一不得不分叉的地方，逐条说明：
     * {@code openHours} 是 JSON 列，直接写 canonical JSON 文本（MySQL 自己定存储与渲染，还原前后
     * 同一渲染器 ⇒ 可比逐字节）；文本列存的是 {@code prevValue} 那层 JSON 字符串节点，要解码回裸文本；
     * {@code guide.sourceLinks} 是 <b>NOT NULL</b> 列，"此前未填"在这一列上的物化形态只能是空数组。
     */
    private void writeRestored(String field, String attractionId, JsonNode prev) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));
        if ("sourceLinks".equals(field)) {
            String guideId = first("SELECT id FROM attraction_guides WHERE attractionId = ?"
                    + " ORDER BY createdAt LIMIT 1", attractionId);
            if (guideId == null) {
                // guide 行被删过 ⇒ 这一列无处可落。不静默跳过：那等于回滚报成功而值没回去
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                        List.of(new FieldError("attractionId",
                                "This attraction has no guide row, so sourceLinks has nowhere to land.",
                                "FACT_NOT_MATCHED")));
            }
            jdbc.update("UPDATE attraction_guides SET sourceLinks = ?, updatedAt = ? WHERE id = ?",
                    prev == null ? "[]" : prev.toString(), now, guideId);
            return;
        }
        if ("openHours".equals(field)) {
            jdbc.update("UPDATE attractions SET openHours = ?, updatedAt = ? WHERE id = ?",
                    prev == null ? null : prev.toString(), now, attractionId);
            return;
        }
        // 文本列存的是 JSON 的字符串节点（带引号、带转义），必须解码回裸文本，否则票价前面会多一对引号
        jdbc.update("UPDATE attractions SET " + field + " = ?, updatedAt = ? WHERE id = ?",
                prev == null ? null : prev.asString(), now, attractionId);
    }

    /**
     * D4：预算门。放在<b>计划阶段之后、任何写入之前</b>——"整轮零写入"是靠这里根本还没写过东西
     * 保证的，事务回滚只是第二道保险。数值每请求现读（同 admin 白名单判例），故 §6.2 实测后
     * 改配置即可收紧，不必重启也不必改代码。
     */
    private void requireWithinBudget(String runId, List<Plan> plans) {
        int perAttraction = env.getProperty(BUDGET_PER_ATTRACTION, Integer.class, DEFAULT_BUDGET_PER_ATTRACTION);
        int global = env.getProperty(BUDGET_GLOBAL, Integer.class, DEFAULT_BUDGET_GLOBAL);
        Map<String, Integer> appliedByAttraction = appliedByAttraction(plans);
        int maxPer = appliedByAttraction.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        int total = appliedByAttraction.values().stream().mapToInt(Integer::intValue).sum();

        String scope = null;
        int budget = 0;
        int attempted = 0;
        if (maxPer > perAttraction) {
            scope = "perAttraction";
            budget = perAttraction;
            attempted = maxPer;
        } else if (total > global) {
            scope = "global";
            budget = global;
            attempted = total;
        }
        if (scope == null) {
            return;
        }
        // 拒写要留账：REQUIRES_NEW，否则这行跟着下面抛出的 409 一起回滚，D8 的"连续拒写次数"永远读到 0
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        for (String attractionId : appliedByAttraction.keySet()) {
            runs.recordRefusal(runId, attractionId, at, "budget-exceeded:" + scope,
                    runs.previousStreak(runId, attractionId));
        }
        throw new ApiException(HttpStatus.CONFLICT, "AUTO_REFRESH_BUDGET_EXCEEDED",
                "This round would change " + attempted + " field(s); the " + scope + " budget is " + budget + ".")
                .withData(Map.of("scope", scope, "budget", budget, "attempted", attempted));
    }

    /** 一轮里同一景点可能带来多条候选（多个来源），轮次表主键是「轮 × 景点」，故先按景点合计。 */
    private static Map<String, Integer> appliedByAttraction(List<Plan> plans) {
        Map<String, Integer> byAttraction = new LinkedHashMap<>();
        for (Plan p : plans) {
            byAttraction.merge(p.attractionId(), p.apply().size(), Integer::sum);
        }
        return byAttraction;
    }

    /**
     * D9 的状态源：每轮 × 每景点留一行，零产出也留。streak 数的是「连续几轮<b>没采到</b>」，
     * 不是「连续几轮没写」——本轮采到了、值一字未变（{@code unchanged}）说明源是活的，SHALL NOT 累加，
     * 否则一个常年不变的官方源会把好景点判成 {@code stale}。累加只发生在 {@code skipped}（本轮没产出候选）；
     * {@code refused} 原样结转，拒写既不是"采到了"也不是"没采到"。
     *
     * <p>{@code roster}（U4）＝本轮全名单：凡在 {@code roster} 而不在候选席里的景点，服务端补一行
     * {@code skipped}、{@code zeroRunStreak = 上一轮 streak + 1}。{@code roster == null}（作业侧没传）
     * 则<b>一行都不补</b>——把缺字段读成全席空手会凭空给每个未上报席位累加 streak，几轮后满屏假 stale。
     */
    private void recordRound(String runId, List<Plan> plans, List<String> roster) {
        LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
        Map<String, Integer> byAttraction = appliedByAttraction(plans);
        byAttraction.forEach((attractionId, n) -> runs.record(runId, attractionId, at,
                n > 0 ? AttractionRefreshRunLog.APPLIED : AttractionRefreshRunLog.UNCHANGED, null, n, 0));
        if (roster != null) {
            for (String attractionId : roster) {
                if (!byAttraction.containsKey(attractionId)) {
                    // 席位空手：本轮没拿到它的候选。streak 从上一轮结转 +1（previousStreak 已排除本 runId，重试不虚高）
                    runs.record(runId, attractionId, at, AttractionRefreshRunLog.SKIPPED, "no-candidate", 0,
                            runs.previousStreak(runId, attractionId) + 1);
                }
            }
        }
    }

    /** 读候选、过 D2 白名单门、逐字段与现值比 canonical。计划阶段不落任何写。 */
    private Plan planOf(String factId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, attractionId, payloadJson, sourceUrl, sourceTitle FROM attraction_facts WHERE id = ?",
                factId);
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found.");
        }
        Map<String, Object> r = rows.get(0);
        String attractionId = (String) r.get("attractionId");
        String sourceUrl = (String) r.get("sourceUrl");
        String sourceTitle = (String) r.get("sourceTitle");
        if (attractionId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new FieldError("attractionId",
                            "This candidate is not aligned to an attraction yet; align it manually first.",
                            "FACT_NOT_MATCHED")));
        }
        JsonNode payload = OM.readTree(String.valueOf(r.get("payloadJson")));

        List<String> apply = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Map<String, String> prev = new LinkedHashMap<>();
        Map<String, String> next = new LinkedHashMap<>();
        for (String field : payload.propertyNames()) {
            if (!AUTO_FIELDS.contains(field)) {
                // 短路：整请求拒，绝不"跳过越界字段继续写其余"——那等于把 A4 的否决权降级成日志
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + field + "' is not accepted.",
                        List.of(new FieldError(field, "Field '" + field + "' is not accepted.")));
            }
            JsonNode value = payload.path(field).path("value");
            String[] pn = prevNext(field, attractionId, value, sourceUrl, sourceTitle);
            if (Objects.equals(pn[0], pn[1])) {
                skipped.add(field);
            } else {
                apply.add(field);
                prev.put(field, pn[0]);
                next.put(field, pn[1]);
            }
        }
        return new Plan(factId, attractionId, apply, skipped, prev, next);
    }

    /** 复用人工面那套入参形状：apply 点名 + lastVerifiedAt（复核章只能盖在 guide 行上，故必给）。 */
    private static JsonNode acceptBody(List<String> apply) {
        var node = OM.createObjectNode();
        var arr = node.putArray("apply");
        apply.forEach(arr::add);
        node.put("lastVerifiedAt", LocalDate.now(ZoneOffset.UTC).toString());
        return node;
    }

    /**
     * 该字段的 {@code [改前 canonical, 改后 canonical]}，两边同形可比是 D7 成立的前提。
     * 列名恒出自 {@link #AUTO_FIELDS}（闭集，不可注入）；{@code null} 专指"该字段此前未填"。
     * sourceLinks 的"改后"按 {@link FactsService} 那条追加规则算（title 缺省取 host），
     * 本出处已在列里 ⇒ 两边相等 ⇒ 不写——否则每周往 guide.sourceLinks 里重复追加同一条。
     */
    private String[] prevNext(String field, String attractionId, JsonNode value, String sourceUrl,
            String sourceTitle) {
        if ("sourceLinks".equals(field)) {
            ArrayNode current = currentLinks(attractionId);
            for (JsonNode link : current) {
                if (sourceUrl.equals(link.path("url").asString())) {
                    return new String[] {canonicalJson(current), canonicalJson(current)};
                }
            }
            ArrayNode merged = OM.createArrayNode();
            current.forEach(merged::add);
            ObjectNode link = merged.addObject();
            link.put("title", sourceTitle == null || sourceTitle.isBlank() ? FactsService.host(sourceUrl) : sourceTitle);
            link.put("url", sourceUrl);
            return new String[] {current.isEmpty() ? null : canonicalJson(current), canonicalJson(merged)};
        }
        if ("openHours".equals(field)) {
            String raw = first("SELECT openHours FROM attractions WHERE id = ?", attractionId);
            return new String[] {raw == null || raw.isBlank() ? null : canonicalJson(OM.readTree(raw)),
                    canonicalJson(value)};
        }
        String raw = first("SELECT " + field + " FROM attractions WHERE id = ?", attractionId);
        return new String[] {raw == null ? null : canonicalJson(text(raw)), canonicalJson(text(value.asString()))};
    }

    /**
     * guide 行上现有的出处数组（无 guide 行 / 列为空 ⇒ 空数组）。取 guide 行的规则恒是
     * "最早建的那一行"（{@code ORDER BY createdAt LIMIT 1}），与 {@link #writeRestored} 写回的
     * 那一行同源——两侧各挑一行的话，一周里改 A 行、回滚写 B 行，值会去了别处。
     */
    private ArrayNode currentLinks(String attractionId) {
        String raw = first("SELECT sourceLinks FROM attraction_guides WHERE attractionId = ?"
                + " ORDER BY createdAt LIMIT 1", attractionId);
        ArrayNode current = OM.createArrayNode();
        if (raw != null && !raw.isBlank()) {
            JsonNode parsed = OM.readTree(raw);
            if (parsed.isArray()) {
                parsed.forEach(current::add);
            }
        }
        return current;
    }

    private String first(String sql, Object arg) {
        List<String> vals = jdbc.queryForList(sql, String.class, arg);
        return vals.isEmpty() ? null : vals.get(0);   // 列值可为 NULL：stream.findFirst 遇 null 元素直接 NPE
    }

    private static JsonNode text(String s) {
        ObjectNode holder = OM.createObjectNode();
        holder.put("v", s);
        return holder.get("v");   // 与 ImportValidator.textNode 同法（本仓 Jackson 3 无 getNodeFactory 用法判例）
    }

    /** 键排序后的紧凑 JSON：MySQL 的 JSON 列会规范化键序，逐字符比会周周判"变了"。 */
    private static String canonicalJson(JsonNode node) {
        return sort(node).toString();
    }

    private static JsonNode sort(JsonNode node) {
        if (node.isObject()) {
            var out = OM.createObjectNode();
            Map<String, JsonNode> sorted = new TreeMap<>();
            for (String k : node.propertyNames()) {
                sorted.put(k, node.path(k));
            }
            sorted.forEach((k, v) -> out.set(k, sort(v)));
            return out;
        }
        if (node.isArray()) {
            var out = OM.createArrayNode();
            node.forEach(v -> out.add(sort(v)));
            return out;
        }
        return node;
    }

    private static String requireRunId(JsonNode body) {
        JsonNode runId = body.get("runId");
        if (runId == null || !runId.isString() || runId.asString().isBlank()) {
            throw invalid(List.of(new FieldError("runId", "Must be the job's runId (see docs/collect/runs/).")));
        }
        String s = runId.asString();
        if (s.length() > RUN_ID_MAX) {
            // 列是 VARCHAR(40)，回滚还要在它前面挂 "rollback:" 前缀。裁在这儿，而不是让 MySQL 替你决定截断
            throw invalid(List.of(new FieldError("runId",
                    "runId must be at most " + RUN_ID_MAX + " characters.")));
        }
        return s;
    }

    private static List<String> requireIds(JsonNode body) {
        JsonNode ids = body.get("ids");
        if (ids == null || !ids.isArray()) {
            throw invalid(List.of(new FieldError("ids", "Must be an array of candidate ids.")));
        }
        List<String> out = new ArrayList<>();
        for (JsonNode n : ids) {
            if (!n.isString()) {
                throw invalid(List.of(new FieldError("ids", "ids must be an array of candidate ids.")));
            }
            out.add(n.asString());
        }
        if (out.isEmpty()) {
            // 与人工面 S14.1 同形：空数组是误用，不是"什么都不做"的成功
            throw invalid(List.of(new FieldError("ids", "At least one candidate id is required.")));
        }
        return out;
    }

    /**
     * {@code roster}＝本轮全名单（design U4 方案①）。关键是<b>三态不能塌成两态</b>：
     * <ul>
     *   <li>字段缺失 ⇒ {@code null}：作业侧没上报全名单，服务端 SHALL NOT 补任何 {@code skipped} 行。</li>
     *   <li>传了数组（含空数组）⇒ 列表：数组里没有候选的席位逐个补 {@code skipped}；空数组＝本轮谁都没来，
     *       但"没来"与"没报"是两回事，前者不写行、后者也不写行，语义差别留给调用方追责。</li>
     * </ul>
     * 元素必须是字符串 attractionId，否则 400；不校验景点存在性——轮次表对 {@code attractions}
     * 是软引用（V28 ③），写账不该反过来挡住采纳。
     */
    private static List<String> rosterOf(JsonNode body) {
        JsonNode roster = body.get("roster");
        if (roster == null || roster.isNull()) {
            return null;
        }
        if (!roster.isArray()) {
            throw invalid(List.of(new FieldError("roster",
                    "Must be an array of attraction ids, or omitted.")));
        }
        List<String> out = new ArrayList<>();
        for (JsonNode n : roster) {
            if (!n.isString()) {
                throw invalid(List.of(new FieldError("roster",
                        "roster must be an array of attraction ids.")));
            }
            out.add(n.asString());
        }
        return out;
    }

    private static ApiException invalid(List<FieldError> errs) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errs);
    }
}
