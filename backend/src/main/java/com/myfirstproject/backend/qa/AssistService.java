package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;
import com.myfirstproject.backend.qa.LlmChatClient.LlmStreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * articles R9 发帖 AI 写作辅助（{@code POST /api/v1/ai/assist}）。
 *
 * <p><b>纯无状态是本能力的硬门</b>（S9.7）：本类 SHALL NOT 写任何业务表——既不建 {@code articles} 行，
 * 也不写 {@code ai_query_log}（那张表是问答能力的观测面，日配额计数也长在上面，混入 assist 即污染，
 * design D8）。调用审计只有下面那行 slf4j。
 *
 * <p>产物是"给人看的建议"，不是"可以自动提交的内容"：采纳门由前端承担（S9.9）。
 */
@Service
public class AssistService {

    private static final Logger log = LoggerFactory.getLogger(AssistService.class);
    private static final ObjectMapper OM = JsonMapper.builder().build();

    /** kind 的四值域（S9.2：四种形状各自固定，不存在按 kind 混合的键集）。 */
    static final List<String> KINDS = List.of("title", "tags", "polish", "summary");

    /** 单条标题上限：与 R1 的 title 上限同值（200 码点），S9.1 的产出侧守卫按它裁。 */
    static final int TITLE_MAX_CODEPOINTS = 200;

    /**
     * 摘要上限：与标题同值。200 不是新拍的数——它是仓里已有两个同值判例的重合点
     * （本类 {@link #TITLE_MAX_CODEPOINTS} 与 {@code search} S3.4 的 200 码点摘要口径）。
     * 超限走 502 而不是截断回传：{@link #titlesData} 的注释已写明截断会产出半句话，摘要半句更糟。
     */
    static final int SUMMARY_MAX_CODEPOINTS = 200;

    /** polish 的产出容差：输出上限 = 输入上限 + 本值（S9.4）。 */
    static final int POLISH_TOLERANCE_CODEPOINTS = 200;

    /** 请求体字段白名单（S9.3）：未登记键 ⇒ 400 UNKNOWN_FIELD，判定先于业务校验（ask 判例）。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("kind", "title", "content");

    private final ToolChatClient llm;
    private final ModerationService moderation;
    private final SlidingWindowRateLimiter aiAssistLimiter;
    private final JdbcTemplate jdbc;
    private final Environment env;

    public AssistService(ToolChatClient llm, ModerationService moderation,
                         @Qualifier("aiAssistLimiter") SlidingWindowRateLimiter aiAssistLimiter,
                         JdbcTemplate jdbc, Environment env) {
        this.llm = llm;
        this.moderation = moderation;
        this.aiAssistLimiter = aiAssistLimiter;
        this.jdbc = jdbc;
        this.env = env;
    }

    public Map<String, Object> assist(String userId, String rawBody) {
        // 0) 专属桶（S9.6）：不借 article-* 也不借 authWriteLimiter——润色多点几下不该吃掉他发帖的额度。
        //    代码序第一位（ask 同判例）：被限流的人不该先吃到一次审核或生成的成本。
        //    键 `u:<sub>`（articles S9.6）：与全站 per-user 桶同一键形空间，裸 sub 会在运维视角串成两个桶。
        aiAssistLimiter.tryAcquire("u:" + userId).ifPresent(retryAfter -> {
            throw new RateLimitedException(retryAfter); // 码=RATE_LIMITED，429 必带 Retry-After
        });
        // 1) MALFORMED（ask 同判例：读不动的 body 不进业务，也不进生成）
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
        // 2) UNKNOWN_FIELD：白名单先于业务校验（AskService:169-175 判例）。多带的键不是"没看见就好"——
        //    今天静默忽略，明天就有人拿 model 试图指定供应商（S9.3 钉的就是这一层）。
        for (String name : body.propertyNames()) {
            if (!ALLOWED_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD",
                        "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        // 3) kind 四值裁决（先于任何业务校验：kind 不合法时连"正文多长"都无意义）
        //    文案由 KINDS 现拼而非再抄一遍字面量：值域扩到第四值时，"只列三个合法值"的
        //    错误提示本身就是错的（S9.3 要求逐一点名四个取值）。
        String kind = text(body.path("kind"));
        if (!KINDS.contains(kind)) {
            String values = String.join(", ", KINDS);
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Field 'kind' must be one of " + values + ".",
                    List.of(new ApiException.FieldError("kind", "Must be one of: " + values + ".")));
        }
        String title = text(body.path("title"));
        String content = text(body.path("content"));
        // 4) 正文（四 kind 共同的必需输入）：缺失/纯空白/超上限都拒在生成之前。
        //    超上限尤其不能"截一半送去"——润色被截尾等于把用户的文章悄悄改短（S9.3）
        int maxContent = maxContentCodepoints();
        if (content.isEmpty() || content.codePointCount(0, content.length()) > maxContent) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Field 'content' must be a non-empty string of at most " + maxContent + " characters.",
                    List.of(new ApiException.FieldError("content",
                            "Must be 1 to " + maxContent + " characters.")));
        }

        long t0 = System.nanoTime();
        // 5) 输入审（R7 同源 fail-closed，一次调用）：正文是用户自己写的，里面可能已有违规内容
        ModerationService.Verdict input = moderation.moderate(
                title.isEmpty() ? content : title + "\n" + content);
        if (input != ModerationService.Verdict.PASS) {
            throw moderationFailed(input, "input");
        }

        String generated = generate(kind, title, content);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", kind);
        data.putAll(switch (kind) {
            case "title" -> titlesData(generated);
            case "tags" -> tagsData(generated);
            case "summary" -> summaryData(generated);
            default -> polishData(generated);
        });

        // 6) 输出审：生成物是机器新写的文本，"输入过了审"推不出它可以免审（design D7）
        String suggested = suggestionText(data);
        if (!suggested.isEmpty()) {
            ModerationService.Verdict output = moderation.moderate(suggested);
            if (output != ModerationService.Verdict.PASS) {
                throw moderationFailed(output, "output");
            }
        }

        log.info("ai_assist kind={} user={} chars={} ms={}", kind, userId, content.length(),
                (System.nanoTime() - t0) / 1_000_000);
        return data;
    }

    /**
     * 审核裁决的出口：REJECTED=400（内容问题，用户能改），UNAVAILABLE=503（审核端点问题，
     * 用户改不了）。两者不合并、也不顶包 LLM_UNAVAILABLE——顶包会把运维指向好好的 chat 端点。
     * 两侧都用固定文案：被裁文本回显即泄漏（S9.5）。
     */
    private ApiException moderationFailed(ModerationService.Verdict verdict, String side) {
        log.warn("ai_assist moderation verdict={} side={}", verdict, side);
        return verdict == ModerationService.Verdict.REJECTED
                ? new ApiException(HttpStatus.BAD_REQUEST, "MODERATION_REJECTED",
                        "This content can't be processed. Please revise it and try again.")
                : new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MODERATION_UNAVAILABLE",
                        "Content review is unavailable right now. Please try again later.");
    }

    /**
     * 要送审的生成物文本（空产出＝没东西可审，不空跑一次调用）。
     *
     * <p>四个产物键（{@code titles}/{@code tags}/{@code content}/{@code summary}）必须全部出现在这里：
     * 少一个键不是"少审一段"，而是把 {@code null} 变成字符串 {@code "null"} 送去审核——审核当然放行，
     * 于是那一 kind 拿到了一张免审通行证（S9.5 末句）。新增 kind 时同步本处。
     */
    private static String suggestionText(Map<String, Object> data) {
        Object value = data.containsKey("titles") ? data.get("titles")
                : data.containsKey("tags") ? data.get("tags")
                : data.containsKey("summary") ? data.get("summary") : data.get("content");
        return value instanceof List<?> list
                ? String.join("\n", list.stream().map(String::valueOf).toList())
                : String.valueOf(value);
    }

    // ---- 生成 ----

    private String generate(String kind, String title, String content) {
        if (!llm.isConfigured()) {
            // assist 没有"不用 AI 也能给"的第二轨（兜底轨属 ask 专有不适用，design 边界表）⇒ 如实 502
            throw new ApiException(HttpStatus.BAD_GATEWAY, "LLM_UNAVAILABLE",
                    "The AI writing assistant is unavailable right now. Please try again later.");
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt(kind)),
                Map.of("role", "user", "content", userPrompt(kind, title, content)));
        try {
            String text = llm.complete(messages, List.of()).content();
            if (text == null || text.isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "LLM_UNAVAILABLE",
                        "The AI writing assistant returned nothing usable. Please try again.");
            }
            return text.trim();
        } catch (LlmStreamException e) {
            // 超时保留 LLM_TIMEOUT、其余 LLM_UNAVAILABLE：两侧都是 502，但运维定位需要区分（§6.3 登记）
            throw new ApiException(HttpStatus.BAD_GATEWAY, e.code(),
                    "The AI writing assistant is unavailable right now. Please try again later.");
        }
    }

    /** title/tags 要的是 JSON 数组，polish/summary 要的是纯文本——不给"解释一下"留口子。 */
    private String systemPrompt(String kind) {
        return switch (kind) {
            case "title" -> "You title travel articles about China. Reply with ONLY a JSON array of at most "
                    + maxTitles() + " title strings in the same language as the article. "
                    + "Each title must be under " + titleMaxCodepoints()
                    + " characters, must be true to the article, and must not use emoji or hashtags. "
                    + "No text outside the array.";
            case "tags" -> "You tag travel articles about China. Reply with ONLY a JSON array of at most "
                    + maxTags() + " strings, each copied VERBATIM from this allowed list: "
                    + tagDictionary() + ". Choose only tags the article actually supports; "
                    + "if none fit, reply with exactly []. No text outside the array.";
            case "summary" -> "You summarize travel articles about China. Reply with ONLY the summary text "
                    + "in the same language as the article, at most " + summaryMaxCodepoints()
                    + " characters. Use no facts that are not in the article. Reply with a single paragraph: "
                    + "no headings, no bullet list, no preamble such as \"Here is\".";
            default -> "You polish travel articles about China. Rewrite the article for clarity in the "
                    + "same language. Change no facts and add no facts. Keep the Markdown structure "
                    + "(headings, lists, links) as it is. Reply with ONLY the polished article text.";
        };
    }

    private String userPrompt(String kind, String title, String content) {
        if ((kind.equals("tags") || kind.equals("summary")) && !title.isEmpty()) {
            return "Title: " + title + "\n\nArticle:\n" + content; // title 在这两腿可选，带上比丢掉好
        }
        return kind.equals("title") ? "Article:\n" + content : content;
    }

    // ---- 产出侧守卫（离开服务端之前判完，S9.1） ----

    private Map<String, Object> titlesData(String generated) {
        List<String> titles = new ArrayList<>();
        for (JsonNode node : parseArray(generated)) {
            String t = node.isString() ? node.asString().trim() : "";
            if (t.isEmpty() || t.codePointCount(0, t.length()) > titleMaxCodepoints()) {
                continue; // 越界条丢弃：截断回传会产出半句话，采纳后被自家表单拒收
            }
            titles.add(t);
            if (titles.size() == maxTitles()) {
                break;
            }
        }
        if (titles.isEmpty()) {
            // 一条不剩＝生成物不可用（不是"用户运气不好"）：回 200 带空数组会让表单显示"没建议"，
            // 把供应商故障伪装成正常结果（S9.4）
            throw unavailable("no usable title candidate");
        }
        return Map.of("titles", titles);
    }

    private Map<String, Object> tagsData(String generated) {
        Map<String, String> dictionary = tagDictionaryByName();
        List<String> tags = new ArrayList<>();
        for (JsonNode node : parseArray(generated)) {
            String t = node.isString() ? node.asString().trim() : "";
            String canonical = dictionary.get(t.toLowerCase(java.util.Locale.ROOT));
            if (canonical == null || tags.contains(canonical)) {
                continue; // 字典外 ⇒ 丢弃（不是 400：模型的越界不该算用户的错，且发出去就是筛不到的死值，D9）
            }
            tags.add(canonical); // 回传字典拼法：articles 面直接 join 展示，模型随手写的小写会显示成脏串
            if (tags.size() == maxTags()) {
                break;
            }
        }
        return Map.of("tags", tags); // 全丢也是 200 + 空数组：诚实的空，服务端不自造标签补位（S9.8）
    }

    private Map<String, Object> polishData(String generated) {
        // 润色的容差=输入上限 +200：模型可以补几个连接词，但不允许把文章写成两篇
        //（超限说明它开始自由发挥，事实面已不可信，S9.4）
        int ceiling = maxContentCodepoints() + POLISH_TOLERANCE_CODEPOINTS;
        if (generated.codePointCount(0, generated.length()) > ceiling) {
            throw unavailable("polished output exceeds " + ceiling + " codepoints");
        }
        return Map.of("content", generated);
    }

    /**
     * 摘要的产出守卫：整段超上限即整段不可用（S9.4）。
     * 这里没有"截到 200 码点"这条路——截断产物读起来像一句完整的话，作者把它贴到站外摘要位时
     * 看不出少了什么，比收到一个明确的 502 更坏（与 {@link #titlesData} 的丢弃理由同源）。
     */
    private Map<String, Object> summaryData(String generated) {
        if (generated.codePointCount(0, generated.length()) > summaryMaxCodepoints()) {
            throw unavailable("summary output exceeds " + summaryMaxCodepoints() + " codepoints");
        }
        return Map.of("summary", generated);
    }

    /** 生成物不可用的统一出口：原因只进日志，响应里只有固定文案（S9.4 不回显生成内容）。 */
    private ApiException unavailable(String reason) {
        log.warn("ai_assist unusable output: {}", reason);
        return new ApiException(HttpStatus.BAD_GATEWAY, "LLM_UNAVAILABLE",
                "The AI writing assistant didn't produce anything usable. Please try again.");
    }

    /**
     * 模型被要求回 JSON 数组，但没有强制手段：能读出数组就用（含 {@code {"titles":[…]}} 这种
     * 多包一层的常见写法），读不出来当空产出处理。SHALL NOT 把原文当建议回传。
     */
    private static List<JsonNode> parseArray(String generated) {
        JsonNode node;
        try {
            node = OM.readTree(stripFence(generated));
        } catch (RuntimeException e) {
            return List.of();
        }
        if (node.isArray()) {
            List<JsonNode> out = new ArrayList<>();
            node.forEach(out::add);
            return out;
        }
        JsonNode inner = node.path("titles").isMissingNode() ? node.path("tags") : node.path("titles");
        if (inner.isArray()) {
            List<JsonNode> out = new ArrayList<>();
            inner.forEach(out::add);
            return out;
        }
        return List.of();
    }

    /** ```json 围栏是常见写法，剥掉它不算纵容——剥完仍解析失败就走空产出。 */
    private static String stripFence(String raw) {
        String s = raw.strip();
        if (s.startsWith("```")) {
            int firstBreak = s.indexOf('\n');
            if (firstBreak > 0) {
                s = s.substring(firstBreak + 1);
            }
            if (s.strip().endsWith("```")) {
                s = s.strip().substring(0, s.strip().length() - 3);
            }
        }
        return s.strip();
    }

    // ---- 取值域与护栏常量 ----

    /**
     * 标签字典：{@code name 的小写 → 字典拼法}。prompt 里的可选清单与产出侧的过滤器读同一份数据，
     * 两处各查各的会漂移成"prompt 允许但服务端丢弃"（S9.8 第三态要求新增一行字典就能被推荐）。
     */
    private Map<String, String> tagDictionaryByName() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : jdbc.queryForList("SELECT name FROM tags ORDER BY name", String.class)) {
            out.put(name.toLowerCase(java.util.Locale.ROOT), name);
        }
        return out;
    }

    private String tagDictionary() {
        return String.join(", ", tagDictionaryByName().values());
    }

    int maxTitles() {
        return env.getProperty("app.ai.assist.titles", Integer.class, 3);
    }

    /** 输入正文上限（S9.3）：与前端 lib/ai-assist.ts 的 MAX_CONTENT_CODEPOINTS 同值，各拦一侧。 */
    int maxContentCodepoints() {
        return env.getProperty("app.ai.assist.max-content-codepoints", Integer.class, 8000);
    }

    int maxTags() {
        return env.getProperty("app.ai.assist.tags", Integer.class, 5);
    }

    int titleMaxCodepoints() {
        return TITLE_MAX_CODEPOINTS;
    }

    /** 摘要上限：与标题同为常量，不开放成配置键（本 change 不新增配置面，proposal 影响面）。 */
    int summaryMaxCodepoints() {
        return SUMMARY_MAX_CODEPOINTS;
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString().trim() : "";
    }
}
