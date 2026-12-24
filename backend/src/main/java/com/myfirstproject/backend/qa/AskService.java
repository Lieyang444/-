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
 * <p>RAG/引用（1.5）与审核实装（2.1/2.2）在此挂接；1.3/1.4 阶段 citations 恒空数组、
 * 输入审核为直通端口（InputModeration 注释登记过渡态）。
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

    private final JdbcTemplate jdbc;
    private final LlmChatClient llm;
    private final SlidingWindowRateLimiter askLimiter;
    private final AskLocks locks;
    private final InputModeration inputModeration;
    private final Environment env;

    public AskService(JdbcTemplate jdbc, LlmChatClient llm,
            @Qualifier("askLimiter") SlidingWindowRateLimiter askLimiter,
            AskLocks locks, InputModeration inputModeration, Environment env) {
        this.jdbc = jdbc;
        this.llm = llm;
        this.askLimiter = askLimiter;
        this.locks = locks;
        this.inputModeration = inputModeration;
        this.env = env;
    }

    // ---- SSE 开启前：同步阶段（全部以封套错误退出；成功则持锁返回） ----

    public Prepared validateAndPrepare(String userId, String rawBody) {
        // 1) 限流 10/min/用户（S1.6；日配额 100/UTC-日在 tasks 2.5 追加于其后）
        askLimiter.tryAcquire(userId).ifPresent(retryAfter -> {
            throw new RateLimitedException("ASK_RATE_LIMITED", retryAfter,
                    "Too many questions. Please wait before asking again.");
        });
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
        // 5) 输入审核（S7.1；当前直通，见 InputModeration 过渡态登记）
        inputModeration.checkText(message);
        // 6) 会话归属（S1.5 防探测）+ 同会话并发（S1.4）+ imageId 归属（S5.2，端点在 2.3）
        String reqSession = body.hasNonNull("sessionId") ? body.get("sessionId").asString() : null;
        if (body.has("imageId") && !body.get("imageId").isNull()) {
            String imageId = body.get("imageId").asString();
            Integer mine = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM chat_images WHERE id = ? AND userId = ?", Integer.class, imageId, userId);
            if (mine == null || mine == 0) {
                throw new ApiException(HttpStatus.NOT_FOUND, "IMAGE_NOT_FOUND", "Image not found.");
            }
            // 2.3 实装：imageId 有效时该轮以 visionDescription 代图（S5.4）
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
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, createdAt) VALUES (?, ?, 'user', ?, ?)",
                    Uuid7.next(), sessionId, message, now);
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

            List<Map<String, String>> window = lastWindow(p.sessionId());
            long budgetMs = Long.parseLong(env.getProperty("app.ai.budget-ms", "15000"));
            String finishReason;
            try {
                if (!llm.isConfigured()) { // 未配置 = 首 token 前失败（S1.3 同分支，不开 5xx）
                    throw new LlmStreamException("LLM_UNAVAILABLE", "chat provider is not configured");
                }
                llm.stream(PromptBuilder.build(window), text -> {
                    if (firstTokenMs[0] < 0) {
                        firstTokenMs[0] = (System.nanoTime() - t0) / 1_000_000;
                    }
                    flushed.append(text);
                    s.delta(text);
                    if (System.nanoTime() - t0 > budgetMs * 1_000_000) {
                        throw new BudgetExceeded();
                    }
                });
                finishReason = "answered";
            } catch (BudgetExceeded e) {
                finishReason = "truncated"; // 已冲刷片段保留落库（S1.3）
            } catch (LlmStreamException e) {
                if (flushed.isEmpty() && !s.isBroken()) {
                    s.error(e.code(), e.code().equals("LLM_TIMEOUT")
                            ? "The answer took too long. Please try again."
                            : "The AI assistant is unavailable right now. Please try again later.", null);
                } else {
                    finishReason = "truncated"; // 流中失败：已冲刷部分保留（A-断流一致性对齐）
                    persistAndLog(p, flushed, firstTokenMs[0], finishReason, t0);
                    return;
                }
                persistFailure(p, e.code(), t0);
                return;
            }
            s.citations(List.of()); // 1.5 接入 RAG 后填充（S3.2 空数组不发 null）
            s.done(finishReason);
            persistAndLog(p, flushed, firstTokenMs[0], finishReason, t0);
        } finally {
            if (pinger != null) {
                pinger.shutdownNow();
            }
            locks.release(p.sessionId());
        }
    }

    /** S2.2 最近 10 条（含本轮 user；DATETIME(3)+UUIDv7 双键定序）→ 升序进 Prompt。 */
    private List<Map<String, String>> lastWindow(String sessionId) {
        List<Map<String, String>> rows = jdbc.query(
                "SELECT role, content FROM chat_messages WHERE sessionId = ?"
                        + " ORDER BY createdAt DESC, id DESC LIMIT ?",
                (rs, i) -> Map.of("role", rs.getString(1), "content", rs.getString(2)),
                sessionId, PromptBuilder.WINDOW_MESSAGES);
        java.util.Collections.reverse(rows); // DESC 取最近 → 升序进 Prompt
        return rows;
    }

    private void persistAndLog(Prepared p, StringBuilder flushed, long firstTokenMs, String finishReason, long t0) {
        int latencyMs = (int) ((System.nanoTime() - t0) / 1_000_000);
        if (!flushed.isEmpty()) {
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, truncated, createdAt)"
                            + " VALUES (?, ?, 'assistant', ?, ?, ?)",
                    p.assistantMessageId(), p.sessionId(), flushed.toString(),
                    "truncated".equals(finishReason) ? 1 : 0, LocalDateTime.now());
        }
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs, firstTokenMs,"
                        + " moderationFlag, offTopic, finishReason, createdAt) VALUES (?, ?, ?, NULL, ?, ?, 0, 0, ?, ?)",
                p.sessionId(), truncate500(p.message()), 0, latencyMs,
                firstTokenMs < 0 ? null : (int) firstTokenMs, finishReason, LocalDateTime.now());
    }

    private void persistFailure(Prepared p, String code, long t0) {
        // spec §2.3 钉 finishReason VARCHAR(16)：诊断值=流内 error.code 小写，防御性截断
        // （llm_unavailable/llm_timeout 均在宽内；未来更长的码不炸库）
        String reason = code.toLowerCase();
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs, firstTokenMs,"
                        + " moderationFlag, offTopic, finishReason, createdAt) VALUES (?, ?, 0, NULL, ?, NULL, 0, 0, ?, ?)",
                p.sessionId(), truncate500(p.message()), (int) ((System.nanoTime() - t0) / 1_000_000),
                reason.length() > 16 ? reason.substring(0, 16) : reason, LocalDateTime.now());
    }

    private static String truncate500(String s) {
        int end = s.offsetByCodePoints(0, Math.min(500, s.codePointCount(0, s.length())));
        return s.substring(0, end);
    }
}
