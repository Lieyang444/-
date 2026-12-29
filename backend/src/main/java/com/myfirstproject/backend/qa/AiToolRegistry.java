package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.guides.GuidesService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * specs/qa R10 S10.1：对话侧工具注册表——本仓"Function Calling Bean"的正确形状。
 *
 * <p>schema 与按名分派实现同源一个 Bean：{@link #schemas()} 交给 {@link ToolChatClient} 发给供应商，
 * {@link #invoke(String, String)} 由对话主链路在 resolve pass 里按模型给的名字回调。本仓不引 Spring AI
 * （{@code openspec/project.md:27}、{@code docs/architecture.md:16}），故"注册"= 手写 schema + 分派表。
 * 代价如实承认：schema 不是注解推导出来的，新增工具要同时改 schema 与实现——这条代价由
 * {@code AttractionToolsTest#s10_1_schemaNameSetEqualsImplementationNameSet} 钉住（两边名字集不等即红）。
 *
 * <p>两把工具都是<b>只读</b>：列表侧复用 {@code GuidesService.list}（该方法本就无 PV），详情侧用
 * {@code GuidesService.toolFact}（不记 PV 的紧凑投影）。绝不调 {@code detail}/{@code card}——它们在方法体内
 * 无条件记页浏览，模型每查一次就给运营统计灌一次水（design D5）。
 */
@Component
public class AiToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(AiToolRegistry.class);
    private static final ObjectMapper OM = JsonMapper.builder().build();

    /** 注册表里"有实现"的名字集——与 {@link #schemas()} 的名字集相等由用例钉（S10.1）。 */
    private static final Set<String> IMPLEMENTED = Set.of("search_attractions", "get_attraction");
    /** {@code limit} 的上界与缺省值：一次工具命中最多给模型 5 张卡片（S10.4 越界夹到 5）。 */
    private static final int MAX_LIMIT = 5;
    private static final int DEFAULT_LIMIT = 5;

    private final GuidesService guides;

    public AiToolRegistry(GuidesService guides) {
        this.guides = guides;
    }

    /** OpenAI function schema 数组（顺序稳定，便于 diff 与快照）。 */
    public List<Map<String, Object>> schemas() {
        return List.of(
                function("search_attractions",
                        "Search published tourist attractions in China. Returns an array of at most 5 compact"
                                + " cards (slug, nameEn, cityCode, ticketPriceNote, tags, stale) newest-guide-first."
                                + " Read-only: this never records a page view.",
                        ordered("cityCode", ordered("type", "string",
                                        "description", "City code such as CN-BJ (Beijing), CN-SH (Shanghai),"
                                                + " CN-XA (Xi'an). Omit to search all cities."),
                                "tag", ordered("type", "string",
                                        "description", "Tag slug filter, e.g. landmarks, temples, family, views."),
                                "keyword", ordered("type", "string",
                                        "description", "Case-insensitive substring of the English attraction name."),
                                "limit", ordered("type", "integer",
                                        "description", "Maximum results, 1-5. Values outside the range fall back to 5.")),
                        List.of()),
                function("get_attraction",
                        "Fetch the verified facts for ONE published attraction by slug: opening hours, transport,"
                                + " ticket price note and short intro. Read-only: this never records a page view."
                                + " Returns an error object when the slug is unknown or not published.",
                        ordered("slug", ordered("type", "string",
                                "description", "Attraction slug, e.g. forbidden-city.")),
                        List.of("slug")));
    }

    /** 分派表覆盖的名字集（供契约用例与 {@link #invoke} 自检同源）。 */
    public Set<String> implementedNames() {
        return IMPLEMENTED;
    }

    /**
     * 按名分派，并把"模型用错工具"折成给模型看的错误结果（S10.6）。
     *
     * <p>三类用法错误 SHALL NOT 冒泡：名字未知、{@code arguments} 非法 JSON、参数取值/形状不合法
     * （后者含服务层已有的 {@code CITY_UNKNOWN} / {@code TAG_UNKNOWN} 与"查不到"，原码回灌比另造一套码更准）。
     * 这里<b>不</b>兜 {@code RuntimeException}：数据库坏了不是模型的错，往上抛由 resolve pass（§5）按
     * "本轮无工具素材"降级——把基础设施故障咽进工具层，只会让它以"查不到"的形态骗过模型。
     */
    public String invoke(String name, String argumentsJson) {
        String result;
        boolean ok = true;
        long started = System.nanoTime();
        try {
            JsonNode args = readArguments(argumentsJson);
            result = switch (name == null ? "" : name) {
                case "search_attractions" -> searchAttractions(args);
                case "get_attraction" -> getAttraction(args);
                default -> throw new ToolUsageException("TOOL_UNKNOWN",
                        "Unknown tool '" + name + "'. Available tools: "
                                + String.join(", ", IMPLEMENTED.stream().sorted().toList()) + ".");
            };
        } catch (ApiException e) {
            ok = false;
            result = errorJson(e.code(), e.getMessage());
        } catch (ToolUsageException e) {
            ok = false;
            result = errorJson(e.code, e.getMessage());
        } catch (JacksonException e) {
            ok = false;
            result = errorJson("TOOL_ARGS_INVALID", "arguments is not valid JSON.");  // 不回显解析细节
        }
        log.info("ai_tool name={} ok={} ms={}", name, ok, (System.nanoTime() - started) / 1_000_000); // S10.2：零落库，审计只走 slf4j
        return result;
    }

    // ===== 工具一：search_attractions =====

    /**
     * 复用公开列表读法（{@code GuidesService.list} 默认游标轨，本就无 PV、无鉴权、无限流耦合）。
     * 条目形状即列表卡片（S1.1 契约形状），本工具不裁字段也不加字段：模型要的 slug/nameEn/cityCode/tags 都在其中，
     * 新造一套投影就多一份口径漂移（与 D5 给 {@code toolFact} 记的是同一笔债，不重复借）。
     */
    private String searchAttractions(JsonNode args) {
        String city = stringArg(args, "cityCode");
        String tag = stringArg(args, "tag");
        String keyword = stringArg(args, "keyword");
        int limit = intArg(args, "limit");
        List<?> items = (List<?>) guides.list(city, tag, null, null, null, null, null).get("items");

        List<Object> out = new ArrayList<>();
        for (Object item : items) {
            if (out.size() >= limit) {
                break;   // 夹到 ≤5：模型要 500 条也只给 5 条（token 成本护栏在工具侧收口）
            }
            if (matchesKeyword(item, keyword)) {
                out.add(item);
            }
        }
        return write(out);
    }

    /** keyword 只做 nameEn 子串（大小写不敏感）——不发明全文检索：简介/攻略正文一律不参与匹配。 */
    private static boolean matchesKeyword(Object item, String keyword) {
        if (keyword == null) {
            return true;
        }
        Object nameEn = item instanceof Map<?, ?> m ? m.get("nameEn") : null;
        return nameEn != null && nameEn.toString().toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT));
    }

    // ===== 工具二：get_attraction =====

    private String getAttraction(JsonNode args) {
        String slug = stringArg(args, "slug");
        if (slug == null) {
            throw new ToolUsageException("TOOL_ARGS_INVALID", "Missing required argument 'slug'.");
        }
        return write(guides.toolFact(slug));
    }

    // ===== 小工具 =====

    private static JsonNode readArguments(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return OM.createObjectNode();
        }
        return OM.readTree(argumentsJson);
    }

    /** 字符串参数：缺席/JSON null ⇒ null（不过滤）；在场但类型不对 ⇒ 用法错误，不静默丢弃。 */
    private static String stringArg(JsonNode args, String field) {
        JsonNode n = args.path(field);
        if (n.isMissingNode() || n.isNull()) {
            return null;
        }
        if (!n.isString() || n.asString().isBlank()) {
            throw new ToolUsageException("TOOL_ARGS_INVALID", "Argument '" + field + "' must be a non-empty string.");
        }
        return n.asString();
    }

    /** 整数参数：缺席 ⇒ 缺省 5；越界（&lt;1 或 &gt;5）⇒ 回落 5；非整数 ⇒ 用法错误。 */
    private static int intArg(JsonNode args, String field) {
        JsonNode n = args.path(field);
        if (n.isMissingNode() || n.isNull()) {
            return DEFAULT_LIMIT;
        }
        if (!n.isIntegralNumber()) {
            throw new ToolUsageException("TOOL_ARGS_INVALID", "Argument '" + field + "' must be an integer.");
        }
        int v = n.asInt();
        return v < 1 || v > MAX_LIMIT ? DEFAULT_LIMIT : v;
    }

    /** 错误结果只有一个形状：{@code {"error":...,"code":...}}（模型只需一句人话 + 一枚可分诊的码）。 */
    private static String errorJson(String code, String message) {
        return write(ordered("error", message == null ? "Tool call failed." : message, "code", code));
    }

    /** 工具用法错误（模型侧可自愈），与"基础设施坏了"刻意分开——后者必须往上冒。 */
    private static final class ToolUsageException extends RuntimeException {
        final String code;

        ToolUsageException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static String write(Object value) {
        try {
            return OM.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 有序 map——schema 是发给供应商的文本，键序稳定才可读、可 diff。 */
    private static Map<String, Object> ordered(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> function(String name, String description, Map<String, Object> properties,
                                                List<String> required) {
        return ordered("type", "function", "function", ordered(
                "name", name,
                "description", description,
                "parameters", ordered("type", "object", "properties", properties, "required", required)));
    }
}
