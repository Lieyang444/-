package com.myfirstproject.backend.qa;

import java.io.OutputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.qa.LlmChatClient.LlmStreamException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * ask 编排（qa spec R1/R2/R8；判定顺序按 spec 头：限流 → MALFORMED → UNKNOWN_FIELD →
 * 输入审核 → 业务）。SSE 开启前的一切失败走 JSON 封套（同步抛给 GlobalExceptionHandler），
 * 开启后的失败走流内帧（§3.2/§3.3）。
 *
 * <p>审核管线（2.1/2.2）已实装：输入审非 PASS（命中/不可用/未配置）→ 400 MODERATION_REJECTED
 * （S7.1 fail-closed）；输出按句缓冲送审（S7.2），命中截停、审核宕机流内 error（S7.3）。
 * RAG/引用+兜底双轨（1.5/1.6）已接入：off_topic→无命中→生成 的判定序见 runStream。
 */
@Service
public class AskService {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final List<String> ALLOWED_FIELDS = List.of("sessionId", "message", "imageId");

    /** 已验证、已锁、已落库（SSE 未开启前的准备工作全部完成）的一次提问。 */
    public record Prepared(String userId, String sessionId, String assistantMessageId, String message) {
    }

    /** 15s 总预算耗尽：从 onText 回调中断上游读取，冲刷已收片段后 done{truncated}（S1.3）。 */
    static final class BudgetExceeded extends RuntimeException {
        BudgetExceeded() {
            super("generation budget exceeded", null, false, false);
        }
    }

    /** S7.2 输出审命中：从回调内截停生成；被拦句及之后不冲刷不落库（runStream 统一收尾）。 */
    static final class OutputFlagged extends RuntimeException {
        OutputFlagged() {
            super("output sentence flagged", null, false, false);
        }
    }

    /** S7.3 输出审不可用：句送审得 UNAVAILABLE，停止冲刷走流内 error。 */
    static final class ModerationDown extends RuntimeException {
        ModerationDown() {
            super("output moderation unavailable", null, false, false);
        }
    }

    /**
     * S7.2 按句缓冲：切句=终止符后跟空格（含尾随空格 → delta 拼接与 LLM 原始流逐字节一致，
     * A-断流一致性）；流末余段=最后一句（EOS 判例）。终止符中英混排并集。
     */
    static final class SentenceBuffer {
        private static final String TERMINATORS = ".!?…。！？";
        private final StringBuilder pending = new StringBuilder();

        java.util.List<String> accept(String text) {
            pending.append(text);
            java.util.List<String> out = new java.util.ArrayList<>();
            int start = 0;
            for (int i = 0; i < pending.length(); i++) {
                if (TERMINATORS.indexOf(pending.charAt(i)) >= 0
                        && i + 1 < pending.length() && pending.charAt(i + 1) == ' ') {
                    out.add(pending.substring(start, i + 2));
                    start = i + 2;
                    i++; // 尾随空格并入句内
                }
            }
            pending.delete(0, start);
            return out;
        }

        String finish() {
            String rest = pending.toString();
            pending.setLength(0);
            return rest;
        }
    }

    private final JdbcTemplate jdbc;
    private final LlmChatClient llm;
    private final SlidingWindowRateLimiter askLimiter;
    private final AskLocks locks;
    private final ModerationService moderation;
    private final RagSearchService rag;
    private final TopicGate topicGate;
    private final Environment env;

    public AskService(JdbcTemplate jdbc, LlmChatClient llm,
            @Qualifier("askLimiter") SlidingWindowRateLimiter askLimiter,
            AskLocks locks, ModerationService moderation,
            RagSearchService rag, TopicGate topicGate, Environment env) {
        this.jdbc = jdbc;
        this.llm = llm;
        this.askLimiter = askLimiter;
        this.locks = locks;
        this.moderation = moderation;
        this.rag = rag;
        this.topicGate = topicGate;
        this.env = env;
    }

    /** 引用卡解析结果：Hit + 现库标题/别名（S3.2 五字段的两半来源）。 */
    private record Cited(RagSearchService.Hit hit, String title, String slug) {
    }

    /** 兜底双轨模板（S4.1/S4.2 预设话术；英文服务端定稿，前端展示层 i18n key 在 20-7 登记）。 */
    static final String NOT_SURE_TEXT =
            "I'm not sure about that one — our travel guide library doesn't cover it yet. "
            + "The related cards below are worth a look, and you can also ask a real traveler "
            + "in the community forum.";
    static final String OFF_TOPIC_TEXT =
            "I can only help with travel in China — routes, visas, transport, payments and "
            + "attractions like that. Ask me anything about your trip!";

    // ---- SSE 开启前：同步阶段（全部以封套错误退出；成功则持锁返回） ----

    public Prepared validateAndPrepare(String userId, String rawBody) {
        long tEnter = System.nanoTime(); // 拒绝留痕的 latency 基准（审核 400 路径唯一消费者）
        // 1) 限流 10/min/用户（S1.6）
        askLimiter.tryAcquire(userId).ifPresent(retryAfter -> {
            throw new RateLimitedException("ASK_RATE_LIMITED", retryAfter,
                    "Too many questions. Please wait before asking again.");
        });
        // 1b) 日配额 100/UTC-日（S1.6/tasks 2.5）。计数源=user 消息行：输入审拒绝不建消息，
        //     天然不计配额（失败重试不吃额度）。灰带：createdAt 存服务器本地时间、判窗按
        //     UTC 日首——部署假设服务器 TZ=UTC（20-8 归档登记）。
        int dailyQuota = Integer.parseInt(env.getProperty("app.ai.daily-quota", "100"));
        java.time.LocalDate utcToday = java.time.LocalDate.now(java.time.ZoneOffset.UTC);
        Integer usedToday = jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_messages cm JOIN chat_sessions cs ON cs.id = cm.sessionId"
                        + " WHERE cs.userId = ? AND cm.role = 'user' AND cm.createdAt >= ?",
                Integer.class, userId, utcToday.atStartOfDay());
        if (usedToday != null && usedToday >= dailyQuota) {
            long retrySec = java.time.Duration.between(
                    java.time.Instant.now(), utcToday.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC))
                    .getSeconds();
            throw new RateLimitedException("ASK_QUOTA_EXCEEDED", Math.max(1, retrySec),
                    "You've reached your daily question limit. Please come back tomorrow.");
        }
        // 2) MALFORMED
        JsonNode body;
        try {
            body = OM.readTree(rawBody);
        } catch (RuntimeException e) {
            body = null;
        }
        if (body == null || !body.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST",
                    "Request body is missing or not readable.");
        }
        // 3) UNKNOWN_FIELD（S8.3）
        for (String name : (Iterable<String>) body.propertyNames()::iterator) {
            if (!ALLOWED_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        // 4) message 校验（S1.2：3–2000 码点）
        JsonNode msg = body.path("message");
        if (!msg.isString() || msg.asString().codePointCount(0, msg.asString().length()) < 3
                || msg.asString().codePointCount(0, msg.asString().length()) > 2000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Field 'message' must be a string of 3 to 2000 characters.",
                    List.of(new ApiException.FieldError("message", "Must be 3 to 2000 characters.")));
        }
        String message = msg.asString();
        // 5) 输入审核（S7.1 fail-closed：命中/不可用/未配置 → 同码 400 固定文案，不附细节，
        //    SSE 未开启前以封套退出；会话/消息不落库）
        if (moderation.moderate(message) != ModerationService.Verdict.PASS) {
            // 观测全量落（§2 表头含失败）：拒绝也留痕——建表注释专意为此预留 sessionId NULL 态；
            // 命中与"审不了"同码同痕（moderationFlag=1），诊断区分留待供应商码接入
            jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs,"
                            + " firstTokenMs, moderationFlag, offTopic, finishReason, createdAt)"
                            + " VALUES (NULL, ?, 0, NULL, ?, NULL, 1, 0, 'rejected', ?)",
                    truncate500(message),
                    (int) ((System.nanoTime() - tEnter) / 1_000_000), LocalDateTime.now());
            throw new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_REJECTED",
                    "Sorry, we can't answer this question. Please ask about your trip in China.");
        }
        // 6) 会话归属（S1.5 防探测）+ 同会话并发（S1.4）+ imageId 归属/时效（S5.2）
        String reqSession = body.hasNonNull("sessionId") ? body.get("sessionId").asString() : null;
        String imageId = body.hasNonNull("imageId") ? body.get("imageId").asString() : null;
        if (imageId != null) {
            // 过期=与不存在/他人同码（S5.2 到期失效；TTL 清理滞后不给探测面）
            Integer mine = jdbc.queryForObject("SELECT COUNT(*) FROM chat_images"
                            + " WHERE id = ? AND userId = ? AND expiresAt > ?",
                    Integer.class, imageId, userId, LocalDateTime.now());
            if (mine == null || mine == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "Image not found.");
            }
        }
        boolean newSession = reqSession == null;
        String sessionId = newSession ? Uuid7.next() : reqSession;
        if (!newSession) {
            List<String> owners = jdbc.query("SELECT userId FROM chat_sessions WHERE id = ?",
                    (rs, i) -> rs.getString(1), sessionId);
            if (owners.isEmpty() || !owners.get(0).equals(userId)) {
                throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session not found.");
            }
        }
        if (!locks.acquire(sessionId)) {
            throw new ApiException(HttpStatus.CONFLICT, "ASK_IN_PROGRESS",
                    "Another answer is still streaming in this session.");
        }
        // 7) 隐式建档 + user 消息落库（S2.1/S2.2：全量落库先于取窗）
        try {
            LocalDateTime now = LocalDateTime.now();
            if (newSession) {
                jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                        sessionId, userId, PromptBuilder.deriveTitle(message), now, now);
            } else {
                jdbc.update("UPDATE chat_sessions SET updatedAt = ? WHERE id = ?", now, sessionId);
            }
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, imageId, createdAt)"
                            + " VALUES (?, ?, 'user', ?, ?, ?)",
                    Uuid7.next(), sessionId, message, imageId, now);
        } catch (RuntimeException e) {
            locks.release(sessionId);
            throw e;
        }
        return new Prepared(userId, sessionId, Uuid7.next(), message);
    }

    // ---- SSE 开启后：流内阶段（异常一律转帧，绝不再改状态码） ----

    public void runStream(Prepared p, OutputStream out) {
        AskStream s = new AskStream(out);
        long t0 = System.nanoTime();
        StringBuilder flushed = new StringBuilder();
        long[] firstTokenMs = {-1};
        ScheduledExecutorService pinger = null;
        try {
            s.meta(p.sessionId(), p.assistantMessageId());
            long pingMs = Long.parseLong(env.getProperty("app.ai.ping-ms", "15000"));
            pinger = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ask-ping");
                t.setDaemon(true);
                return t;
            });
            pinger.scheduleAtFixedRate(s::ping, pingMs, pingMs, TimeUnit.MILLISECONDS);

            // 兜底双轨判定序（S4.2→S4.1→生成）：越界在检索之前（零 RAG 零生成），
            // 无命中在生成之前（LLM 永不见无据可依的提问，编造面=0）
            if (topicGate.isOffTopic(p.message())) {
                templateAnswer(s, p, OFF_TOPIC_TEXT, List.of(), "off_topic", null, 1, t0);
                return;
            }
            RagSearchService.Result res = rag.search(p.message());
            List<Cited> cited = resolveCitations(CitationComposer.answerCitations(res.ranked()));
            if (cited.isEmpty()) {
                templateAnswer(s, p, NOT_SURE_TEXT,
                        resolveCitations(CitationComposer.fallbackCards(res.ranked())),
                        "fallback", res.topScore(), 0, t0);
                return;
            }
            Window win = lastWindow(p.sessionId());
            List<Map<String, String>> window = win.rows();
            boolean ctxCut = win.truncated(); // S2.6：随 done 帧申报，不落库、不改装配结果
            long budgetMs = Long.parseLong(env.getProperty("app.ai.budget-ms", "15000"));
            String finishReason;
            SentenceBuffer sentences = new SentenceBuffer();
            try {
                if (!llm.isConfigured()) { // 未配置 = 首 token 前失败（S1.3 同分支，不开 5xx）
                    throw new LlmStreamException("LLM_UNAVAILABLE", "chat provider is not configured");
                }
                // S7.2：delta 只承载送审通过的整句；裁决②的首 token 只承担第一句审核延迟
                llm.stream(PromptBuilder.build(window, contextOf(cited)), text -> {
                    for (String sentence : sentences.accept(text)) {
                        flushSentence(s, flushed, firstTokenMs, t0, sentence);
                    }
                    if (System.nanoTime() - t0 > budgetMs * 1_000_000) {
                        throw new BudgetExceeded();
                    }
                });
                String tail = sentences.finish(); // 流末无终止符余段 = 最后一句，同样先审后发
                if (!tail.isEmpty()) {
                    flushSentence(s, flushed, firstTokenMs, t0, tail);
                }
                finishReason = "answered";
            } catch (BudgetExceeded e) {
                finishReason = "truncated"; // 已冲刷(=已审)片段保留落库（S1.3）；未审余段丢弃（S7.2）
            } catch (OutputFlagged e) {
                s.moderated("OUTPUT_MODERATED"); // S7.2：已冲刷即已审（逐句即时下发），补发 moderated+done
                s.done("moderated", ctxCut);
                persistCut(p, flushed, firstTokenMs[0], "moderated", t0, res, cited, 1, 1);
                return;
            } catch (ModerationDown e) {
                if (!s.isBroken()) { // S7.3：停止冲刷→流内 error 后关闭（无 done）；已冲刷保留 moderated=false
                    s.error("MODERATION_UNAVAILABLE",
                            "Content moderation is unavailable. Please try again later.", null);
                }
                persistCut(p, flushed, firstTokenMs[0], "moderation_unavailable", t0, res, cited, 0, 0);
                return;
            } catch (LlmStreamException e) {
                if (flushed.isEmpty() && !s.isBroken()) {
                    s.error(e.code(), e.code().equals("LLM_TIMEOUT")
                            ? "The answer took too long. Please try again."
                            : "The AI assistant is unavailable right now. Please try again later.", null);
                } else {
                    finishReason = "truncated"; // 流中失败：已冲刷部分保留（A-断流一致性对齐）
                    persistAndLog(p, flushed, firstTokenMs[0], finishReason, t0, res, cited);
                    return;
                }
                persistFailure(p, e.code(), t0, res);
                return;
            }
            s.citations(itemsOf(cited)); // 帧序 meta→delta*→citations→done（§3.2；delta=过审整句，S7.2）
            s.done(finishReason, ctxCut);
            persistAndLog(p, flushed, firstTokenMs[0], finishReason, t0, res, cited);
        } finally {
            if (pinger != null) {
                pinger.shutdownNow();
            }
            locks.release(p.sessionId());
        }
    }

    /** S7.2 整句出口：送审 PASS 才 delta+落库缓冲；REJECTED/UNAVAILABLE 抛控制流截停。 */
    private void flushSentence(AskStream s, StringBuilder flushed, long[] firstTokenMs, long t0, String sentence) {
        ModerationService.Verdict v = moderation.moderate(sentence);
        if (v == ModerationService.Verdict.REJECTED) {
            throw new OutputFlagged();
        }
        if (v != ModerationService.Verdict.PASS) {
            throw new ModerationDown();
        }
        if (firstTokenMs[0] < 0) { // 首可见 token=首个过审句冲刷（裁决②口径，观测对齐用户体感）
            firstTokenMs[0] = (System.nanoTime() - t0) / 1_000_000;
        }
        flushed.append(sentence);
        s.delta(sentence);
    }

    /**
     * S7.2/S7.3 截停收尾：落库文本=已冲刷（已审）文本；本轮未发 citations 帧 → 落库 '[]'
     * 与流一致（A-三方对照只对发出过帧的路径成立）。finishReason 由 logQuery 截到 VARCHAR(16)。
     */
    private void persistCut(Prepared p, StringBuilder flushed, long firstTokenMs, String finishReason,
            long t0, RagSearchService.Result res, List<Cited> cited, int moderationFlag, int moderated) {
        if (!flushed.isEmpty()) {
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, citations, truncated,"
                            + " moderated, createdAt) VALUES (?, ?, 'assistant', ?, '[]', 1, ?, ?)",
                    p.assistantMessageId(), p.sessionId(), flushed.toString(), moderated, LocalDateTime.now());
        }
        logQuery(p, (int) ((System.nanoTime() - t0) / 1_000_000),
                firstTokenMs < 0 ? null : (int) firstTokenMs,
                cited.isEmpty() ? 0 : 1, res.topScore(), finishReason, 0, moderationFlag);
    }

    /**
     * 窗口装配结果 + 申报位：`truncated` 只为 S2.6 如实申报——多取 1 条，第 11 条存在即证明
     * 有消息被丢弃，装配进 Prompt 的行数不变。
     */
    private record Window(List<Map<String, String>> rows, boolean truncated) {
    }

    /**
     * S2.2 最近 10 条（含本轮 user；DATETIME(3)+UUIDv7 双键定序）→ 升序进 Prompt。
     * S5.4：挂图轮以 visionDescription 代图（图片本体永不进 prompt），往轮同样成立。
     */
    private Window lastWindow(String sessionId) {
        List<Map<String, String>> rows = jdbc.query(
                "SELECT cm.role, cm.content, ci.visionDescription FROM chat_messages cm"
                        + " LEFT JOIN chat_images ci ON ci.id = cm.imageId"
                        + " WHERE cm.sessionId = ? ORDER BY cm.createdAt DESC, cm.id DESC LIMIT ?",
                (rs, i) -> {
                    String vd = rs.getString(3);
                    return Map.of("role", rs.getString(1), "content", vd == null
                            ? rs.getString(2)
                            : rs.getString(2) + "\n[uploaded image description]: " + vd);
                },
                sessionId, PromptBuilder.WINDOW_MESSAGES + 1);
        boolean truncated = rows.size() > PromptBuilder.WINDOW_MESSAGES;
        if (truncated) {
            rows = new java.util.ArrayList<>(rows.subList(0, PromptBuilder.WINDOW_MESSAGES));
        }
        java.util.Collections.reverse(rows); // DESC 取最近 → 升序进 Prompt
        return new Window(rows, truncated);
    }

    /**
     * 兜底轨道统一出口（S4.1/S4.2）：模板 delta → citations（卡片池可为空）→ done → 落库。
     * 登记：模板话术为服务端预设文案、非 LLM 输出，不经 S7.2 输出审（送审对象=生成内容；
     * 输入侧已在 S7.1 审过提问）→ moderationFlag=0。
     */
    private void templateAnswer(AskStream s, Prepared p, String text, List<Cited> cards,
            String finishReason, Double topScore, int offTopic, long t0) {
        s.delta(text);
        s.citations(itemsOf(cards));
        s.done(finishReason, false); // 兜底轨不装配窗口（S2.2 只作用于 LLM Prompt）→ 恒无裁剪可申报
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, citations, truncated, createdAt)"
                        + " VALUES (?, ?, 'assistant', ?, ?, 0, ?)",
                p.assistantMessageId(), p.sessionId(), text, citationsJson(cards), LocalDateTime.now());
        logQuery(p, (int) ((System.nanoTime() - t0) / 1_000_000), null, 0, topScore, finishReason, offTopic, 0);
    }

    private void persistAndLog(Prepared p, StringBuilder flushed, long firstTokenMs, String finishReason,
            long t0, RagSearchService.Result res, List<Cited> cited) {
        if (!flushed.isEmpty()) {
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, citations, truncated, createdAt)"
                            + " VALUES (?, ?, 'assistant', ?, ?, ?, ?)",
                    p.assistantMessageId(), p.sessionId(), flushed.toString(), citationsJson(cited),
                    "truncated".equals(finishReason) ? 1 : 0, LocalDateTime.now());
        }
        logQuery(p, (int) ((System.nanoTime() - t0) / 1_000_000),
                firstTokenMs < 0 ? null : (int) firstTokenMs,
                cited.isEmpty() ? 0 : 1, res.topScore(), finishReason, 0, 0);
    }

    private void persistFailure(Prepared p, String code, long t0, RagSearchService.Result res) {
        // 诊断值=流内 error.code 小写（llm_unavailable/llm_timeout 均在 VARCHAR(16) 宽内，截断在 logQuery）
        logQuery(p, (int) ((System.nanoTime() - t0) / 1_000_000), null,
                CitationComposer.answerCitations(res.ranked()).isEmpty() ? 0 : 1,
                res.topScore(), code.toLowerCase(), 0, 0);
    }

    private void logQuery(Prepared p, int latencyMs, Integer firstTokenMs, int hit,
            Double topScore, String finishReason, int offTopic, int moderationFlag) {
        // spec §2.3 钉 finishReason VARCHAR(16)：防御性截断（moderation_unavailable→16 字符内）
        String reason = finishReason.length() > 16 ? finishReason.substring(0, 16) : finishReason;
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs, firstTokenMs,"
                        + " moderationFlag, offTopic, finishReason, createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                p.sessionId(), truncate500(p.message()), hit, topScore, latencyMs, firstTokenMs,
                moderationFlag, offTopic, reason, LocalDateTime.now());
    }

    /**
     * 标题/定位符按现库解析（S3.2 引用五字段）；文档在索引后已被物理清理 → 跳过该条：
     * 本轮引用不发幻影（历史落库快照不回改、前端 404 灰卡是 S3.3 的另一半）。
     *
     * <p>来源值域是四类（S3.1，expand-rag-knowledge-base）。这里刻意逐类查而不是 UNION 一把：
     * 漏一类的后果是「分数照样命中、引用静默少一条」，逐类一段 SQL 才让漏写在 diff 里看得见。
     */
    private List<Cited> resolveCitations(List<RagSearchService.Hit> hits) {
        if (hits.isEmpty()) {
            return List.of();
        }
        Map<String, String[]> meta = new java.util.HashMap<>(); // sourceId → [title, 对外定位符]
        for (String type : List.of("guide", "card", "attraction", "article")) {
            List<String> ids = hits.stream().filter(h -> h.sourceType().equals(type))
                    .map(RagSearchService.Hit::sourceId).toList();
            if (ids.isEmpty()) {
                continue;
            }
            String sql = metaSql(type, String.join(",", java.util.Collections.nCopies(ids.size(), "?")));
            if (sql == null) {
                continue; // 值域外的历史行：宁可不引用，也不猜一张卡
            }
            jdbc.query(sql, rs -> { // 块 lambda：表达式体会歧义 ResultSetExtractor/RowCallbackHandler（7.x 判例）
                meta.put(rs.getString(1), new String[] {rs.getString(2), rs.getString(3)});
            }, ids.toArray());
        }
        List<Cited> out = new java.util.ArrayList<>();
        for (var h : hits) {
            String[] ts = meta.get(h.sourceId());
            if (ts != null) {
                out.add(new Cited(h, ts[0], ts[1]));
            }
        }
        return out;
    }

    /**
     * 每类来源一段「id → 标题 + 对外定位符」的三列查询（列序恒为 id, title, 定位符）。
     *
     * <p>{@code article} 的第三列给 {@code id}：{@code articles} 根本没有 slug 列
     * （specs/articles §1 明文一期不做 slug，对外详情路径就是 {@code /articles/{id}}）。
     * S3.1 里 {@code slug} 字段的语义是<b>对外定位符</b>，不是列名承诺——前端据此拼 href，
     * 拿 id 填这一位比再造一个假 slug 更诚实。
     */
    private static String metaSql(String type, String ph) {
        return switch (type) {
            case "guide" -> "SELECT g.id, a.nameEn, a.slug FROM attraction_guides g"
                    + " JOIN attractions a ON a.id = g.attractionId WHERE g.id IN (" + ph + ")";
            case "card" -> "SELECT id, title, slug FROM scene_cards WHERE id IN (" + ph + ")";
            case "attraction" -> "SELECT id, nameEn, slug FROM attractions WHERE id IN (" + ph + ")";
            case "article" -> "SELECT id, title, id FROM articles WHERE id IN (" + ph + ")";
            default -> null;
        };
    }

    private static List<Map<String, Object>> itemsOf(List<Cited> cited) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (Cited c : cited) {
            out.add(Map.of("sourceType", c.hit().sourceType(), "sourceId", c.hit().sourceId(),
                    "title", c.title(), "slug", c.slug(),
                    "score", Math.round(c.hit().score() * 10000) / 10000.0));
        }
        return out;
    }

    /** 语料块编号与 citations 数组下标对齐（[n] ↔ citations[n-1]，S4.4 依据段）。 */
    private static String contextOf(List<Cited> cited) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cited.size(); i++) {
            Cited c = cited.get(i);
            sb.append('[').append(i + 1).append("] ").append(c.title()).append(": ")
                    .append(c.hit().chunkText()).append('\n');
        }
        return sb.toString();
    }

    private static String citationsJson(List<Cited> cited) {
        return OM.writeValueAsString(itemsOf(cited));
    }

    private static String truncate500(String s) {
        int end = s.offsetByCodePoints(0, Math.min(500, s.codePointCount(0, s.length())));
        return s.substring(0, end);
    }
}
