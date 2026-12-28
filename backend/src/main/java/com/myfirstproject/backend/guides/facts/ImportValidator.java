package com.myfirstproject.backend.guides.facts;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.guides.ContentFields;

/**
 * 候选事实导入的校验单源（add-attraction-fact-collection R13 S13.1–S13.3，design D2）。
 *
 * <p><b>纯函数</b>：不碰 Spring、不碰 JDBC、不读文件系统——快照读取与景点存在性经 {@link Ctx}
 * 注入，时钟亦然（否则"capturedAt ≤ now"这条断言会随 CI 时间抖动）。
 *
 * <p>值形状一律走 {@link ContentFields}：与 {@code AdminContentService} 写面是<b>同一段代码</b>，
 * 不是抄一份（tasks 1.3 的防复制要求）。这样"人工采纳一个候选"与"人工在 admin 手填同一字段"
 * 落在同一把尺子上，不存在候选侧更松的可能。
 *
 * <p>违例一次报全：本类<b>不抛异常</b>，返回 {@link Outcome}（已解析候选 + 全部违例）；
 * 是否 400、是否零写入由服务层在同一事务里裁决（S13.2 末句）。
 */
public final class ImportValidator {

    public static final int MAX_FACTS = 50;
    public static final int MAX_EVIDENCE_CP = 200;
    /** S13.3 值白名单（导入面）。注意 rating 只到候选为止——采纳面见 {@link #APPLY_WHITELIST}。 */
    public static final Set<String> FIELD_WHITELIST = Set.of(
            "nameEn", "nameZh", "description", "ticketPriceNote", "addressEn", "openHours", "rating", "sourceLinks");
    /** S14.8：rating 被 specs/spots R10 排行榜直接消费，未准用即不进采纳面（提交即 UNKNOWN_FIELD）。 */
    public static final Set<String> APPLY_WHITELIST = Set.of(
            "nameEn", "nameZh", "description", "ticketPriceNote", "addressEn", "openHours", "sourceLinks");
    public static final Set<String> SOURCE_KINDS = Set.of("official", "ota", "manual");
    /** S13.1 导入形状逐条的键集（表外键一律 UNKNOWN_FIELD）。 */
    public static final Set<String> FACT_FIELDS = Set.of("attractionId", "sourceKind", "sourceUrl", "sourceTitle",
            "capturedAt", "snapshotPath", "snapshotSha", "extractor", "fields");
    /** S13.2：每个字段只准 {value, evidence} 两键，多给即 UNKNOWN_FIELD（防"顺手塞置信度"式漂移）。 */
    public static final Set<String> ENTRY_FIELDS = Set.of("value", "evidence");
    /** ISO8601 毫秒 UTC 字面形（先按形状裁，再交给 Instant 解析，避免 "2026-1-1" 这类混进来）。 */
    public static final Pattern ISO_MILLIS_TEXT =
            Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z$");
    /** 文本闸口径＝R6 矩阵（AdminContentService 建/改景点用的同一批上限）。 */
    private static final Map<String, Integer> TEXT_CAPS = ContentFields.ATTRACT_TEXT_CAPS;
    private static final Pattern SHA_HEX = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern UUIDish = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final ObjectMapper OM = JsonMapper.builder().build();

    private ImportValidator() {
    }

    /** 外部世界只从这三个口子进来（存在性/内容/时钟），故本类可离线单测全矩阵。 */
    public interface Ctx {
        Optional<SnapshotStore.Snapshot> snapshot(String snapshotPath);

        boolean attractionExists(String attractionId);

        LocalDateTime now();
    }

    /**
     * 一条通过全部闸门的候选（id/createdAt/status 由服务层落库时赋值）。
     * {@code values}＝归一化后的值，{@code evidences}＝原文摘录；两者一起进 {@code payloadJson}，
     * 使"这条值是从快照哪句话来的"在库里就能回答（追责口径，design D6）。
     */
    public record Parsed(String attractionId, String sourceKind, String sourceUrl, String sourceTitle,
                         LocalDateTime capturedAt, String snapshotPath, String snapshotSha, String extractor,
                         Map<String, JsonNode> values, Map<String, String> evidences) {
    }

    public record Outcome(List<Parsed> parsed, List<FieldError> errors) {
        public boolean hasErrors() {
            return !errors.isEmpty();
        }
    }

    /**
     * @param body 已过 MALFORMED/UNKNOWN_FIELD 顶层分诊的请求体（白名单只剩 {@code facts}）
     */
    public static Outcome validate(JsonNode body, Ctx ctx) {
        List<FieldError> errs = new ArrayList<>();
        List<Parsed> parsed = new ArrayList<>();
        JsonNode facts = body.get("facts");
        if (facts == null || !facts.isArray()) {
            errs.add(new FieldError("facts", "Must be an array of candidate facts."));
            return new Outcome(List.of(), errs);
        }
        if (facts.isEmpty()) {
            errs.add(new FieldError("facts", "At least one candidate fact is required."));
            return new Outcome(List.of(), errs);
        }
        if (facts.size() > MAX_FACTS) {
            // 与 replaceImages 的 TOO_MANY_IMAGES 同形：整体超限只报 items 级，逐条再报是噪声
            errs.add(new FieldError("facts", "At most " + MAX_FACTS + " candidate facts are accepted.",
                    "TOO_MANY_FACTS"));
            return new Outcome(List.of(), errs);
        }
        Map<String, Optional<SnapshotStore.Snapshot>> cache = new LinkedHashMap<>();
        for (int i = 0; i < facts.size(); i++) {
            Parsed p = validateOne(facts.get(i), "facts[" + i + "]", ctx, cache, errs);
            if (p != null) {
                parsed.add(p);
            }
        }
        return new Outcome(parsed, errs);
    }

    private static Parsed validateOne(JsonNode fact, String path, Ctx ctx,
                                      Map<String, Optional<SnapshotStore.Snapshot>> cache, List<FieldError> errs) {
        if (!fact.isObject()) {
            errs.add(new FieldError(path, "Each candidate fact must be an object."));
            return null;
        }
        int before = errs.size();
        unknownKeys(fact, path, FACT_FIELDS, errs);

        String attractionId = optText(fact, "attractionId", path, 36, errs);
        if (attractionId != null && !UUIDish.matcher(attractionId).matches()) {
            errs.add(new FieldError(path + ".attractionId", "attractionId must be a UUID.", "FACT_NOT_MATCHED"));
            attractionId = null;
        } else if (attractionId != null && !ctx.attractionExists(attractionId)) {
            // S14.3 的"绝不模糊匹配"在导入面就先把门：给错了 id 不许静默挂空
            errs.add(new FieldError(path + ".attractionId", "No such attraction.", "FACT_NOT_MATCHED"));
            attractionId = null;
        }

        String sourceKind = optText(fact, "sourceKind", path, 20, errs);
        if (sourceKind == null) {
            errs.add(new FieldError(path + ".sourceKind", "This field is required.", "UNKNOWN_FIELD"));
        } else if (!SOURCE_KINDS.contains(sourceKind)) {
            errs.add(new FieldError(path + ".sourceKind", "sourceKind must be official, ota or manual.",
                    "UNKNOWN_FIELD"));
        }

        String sourceUrl = optText(fact, "sourceUrl", path, 500, errs);
        if (sourceUrl == null) {
            errs.add(new FieldError(path + ".sourceUrl", "This field is required."));
        } else if (!sourceUrl.startsWith("https://")) {
            errs.add(new FieldError(path + ".sourceUrl", "Source URL must be an https URL."));
        }
        String sourceTitle = optText(fact, "sourceTitle", path, 120, errs);
        String snapshotPath = optText(fact, "snapshotPath", path, 255, errs);
        if (snapshotPath == null) {
            errs.add(new FieldError(path + ".snapshotPath", "This field is required."));
        }
        String snapshotSha = optText(fact, "snapshotSha", path, 64, errs);
        if (snapshotSha == null) {
            errs.add(new FieldError(path + ".snapshotSha", "This field is required."));
        } else if (!SHA_HEX.matcher(snapshotSha).matches()) {
            errs.add(new FieldError(path + ".snapshotSha", "snapshotSha must be 64 lowercase hex digits."));
        }
        String extractor = optText(fact, "extractor", path, 60, errs);
        if (extractor == null) {
            errs.add(new FieldError(path + ".extractor", "This field is required."));
        }
        LocalDateTime capturedAt = capturedAtOrErr(fact, path, ctx, errs);

        SnapshotStore.Snapshot snapshot = null;
        if (snapshotPath != null && snapshotSha != null && snapshotPath.indexOf('\0') < 0) {
            Optional<SnapshotStore.Snapshot> found =
                    cache.computeIfAbsent(snapshotPath, ctx::snapshot);
            if (found.isEmpty()) {
                errs.add(new FieldError(path + ".snapshotSha",
                        "Snapshot file is missing or unreadable under docs/collect/snapshots."));
            } else if (!found.get().sha256().equals(snapshotSha)) {
                errs.add(new FieldError(path + ".snapshotSha",
                        "Snapshot content does not match snapshotSha."));
            } else {
                snapshot = found.get();
            }
        }

        Map<String, JsonNode> values = new LinkedHashMap<>();
        Map<String, String> evidences = new LinkedHashMap<>();
        validateFields(fact, path, snapshot, values, evidences, errs);
        if (!errs.isEmpty() && errs.size() > before) {
            return null;
        }
        return new Parsed(attractionId, sourceKind, sourceUrl, sourceTitle, capturedAt,
                snapshotPath, snapshotSha, extractor, values, evidences);
    }

    /** S13.2/S13.3：逐字段 {value, evidence}；证据必须是快照正文子串，值形状走 ContentFields。 */
    private static void validateFields(JsonNode fact, String path, SnapshotStore.Snapshot snapshot,
                                       Map<String, JsonNode> values, Map<String, String> evidences,
                                       List<FieldError> errs) {
        JsonNode fields = fact.get("fields");
        if (fields == null || !fields.isObject()) {
            errs.add(new FieldError(path + ".fields", "Must be an object of {field: {value, evidence}} entries."));
            return;
        }
        if (fields.isEmpty()) {
            errs.add(new FieldError(path + ".fields", "At least one field entry is required."));
            return;
        }
        for (String key : new LinkedHashSet<>(fields.propertyNames())) {
            String ep = path + ".fields." + key;
            if (!FIELD_WHITELIST.contains(key)) {
                errs.add(new FieldError(ep, "Field 'fields." + key + "' is not accepted.", "UNKNOWN_FIELD"));
                continue;
            }
            JsonNode entry = fields.get(key);
            if (!entry.isObject()) {
                errs.add(new FieldError(ep, "Each field needs a {value, evidence} object."));
                continue;
            }
            unknownKeys(entry, ep, ENTRY_FIELDS, errs);
            JsonNode value = entry.get("value");
            if (value == null || value.isNull()) {
                errs.add(new FieldError(ep + ".value", "This field is required."));
                continue;
            }
            String evidence = optText(entry, "evidence", ep, MAX_EVIDENCE_CP, errs);
            if (evidence == null) {
                errs.add(new FieldError(ep + ".evidence", "Evidence is required: a verbatim quote from the snapshot."));
                continue;
            }
            if (evidence.codePointCount(0, evidence.length()) > MAX_EVIDENCE_CP) {
                continue;
            }
            if (snapshot != null && !snapshot.text().contains(evidence)) {
                errs.add(new FieldError(ep + ".evidence",
                        "Evidence must appear verbatim in the snapshot referenced by snapshotPath."));
                continue;
            }
            JsonNode normalized = validateValue(key, value, ep, errs);
            if (normalized != null) {
                values.put(key, normalized);
                evidences.put(key, evidence);
            }
        }
    }

    /** 值形状唯一入口：文本/开放时间/出处走 ContentFields（＝admin 写面同一方法），rating 按 S13.3 字面范围。 */
    private static JsonNode validateValue(String key, JsonNode value, String ep, List<FieldError> errs) {
        ObjectNode wrapper = OM.createObjectNode();
        wrapper.set(key, value);
        List<FieldError> sub = new ArrayList<>();
        switch (key) {
            case "openHours": {
                String json = ContentFields.openHoursJson(wrapper, sub);
                return settled(json == null ? null : OM.readTree(json), sub, ep, errs);
            }
            case "sourceLinks": {
                String json = ContentFields.sourceLinksJson(wrapper, sub);
                return settled(json == null ? null : OM.readTree(json), sub, ep, errs);
            }
            case "rating": {
                // R6 写面无 rating（分值由 V24 种子人工给），故这是 S13.3 唯一无处可复用的一条；
                // 采纳面另有一道 S14.8 门（未准用即 UNKNOWN_FIELD）。
                if (!value.isNumber() && !(value.isString() && isDecimal(value.asText()))) {
                    sub.add(new FieldError(key, "Rating must be a number."));
                } else {
                    double d = value.isNumber() ? value.asDouble() : Double.parseDouble(value.asText());
                    if (d < 0.0 || d > 9.9) {
                        sub.add(new FieldError(key, "Rating must be within 0.0..9.9."));
                    }
                }
                return settled(sub.isEmpty() ? wrapper.get(key) : null, sub, ep, errs);
            }
            default: {
                String s = ContentFields.textOrErr(wrapper, key, TEXT_CAPS.get(key), true, sub);
                return settled(s == null ? null : textNode(s), sub, ep, errs);
            }
        }
    }

    private static JsonNode settled(JsonNode ok, List<FieldError> sub, String ep, List<FieldError> errs) {
        for (FieldError e : sub) {
            errs.add(new FieldError(ep, e.message(), e.code()));
        }
        return ok;
    }

    /** ISO8601 毫秒 UTC（与 AdminContentService 的 ISO_MILLIS 输出同形）且 ≤ now。 */
    private static LocalDateTime capturedAtOrErr(JsonNode fact, String path, Ctx ctx, List<FieldError> errs) {
        JsonNode v = fact.get("capturedAt");
        if (v == null || v.isNull()) {
            errs.add(new FieldError(path + ".capturedAt", "This field is required."));
            return null;
        }
        if (!v.isString() || !ISO_MILLIS_TEXT.matcher(v.asText()).matches()) {
            errs.add(new FieldError(path + ".capturedAt", "capturedAt must be ISO8601 UTC with milliseconds."));
            return null;
        }
        try {
            LocalDateTime at = LocalDateTime.ofInstant(Instant.parse(v.asText()), ZoneOffset.UTC);
            if (at.isAfter(ctx.now())) {
                errs.add(new FieldError(path + ".capturedAt", "capturedAt must not be in the future."));
            }
            return at;
        } catch (DateTimeParseException e) {
            errs.add(new FieldError(path + ".capturedAt", "capturedAt must be ISO8601 UTC with milliseconds."));
            return null;
        }
    }

    /** 缺省即 null（不报错）；给了就必须是字符串且不越界——错误键加到调用点路径下。 */
    private static String optText(JsonNode node, String field, String path, int maxCp, List<FieldError> errs) {
        if (!node.hasNonNull(field)) {
            return null;
        }
        ObjectNode wrapper = OM.createObjectNode();
        wrapper.set(field, node.get(field));
        List<FieldError> sub = new ArrayList<>();
        String s = ContentFields.textOrErr(wrapper, field, maxCp, false, sub);
        for (FieldError e : sub) {
            errs.add(new FieldError(path + "." + e.field(), e.message(), e.code()));
        }
        return s;
    }

    private static void unknownKeys(JsonNode node, String path, Set<String> allowed, List<FieldError> errs) {
        for (String key : node.propertyNames()) {
            if (!allowed.contains(key)) {
                errs.add(new FieldError(path + "." + key, "Field '" + key + "' is not accepted.", "UNKNOWN_FIELD"));
            }
        }
    }

    private static boolean isDecimal(String s) {
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 归一化后的文本值（strip 控制字符的结果，与 admin 写面入库的值一字不差）。 */
    private static JsonNode textNode(String s) {
        ObjectNode holder = OM.createObjectNode();
        holder.put("v", s);
        return holder.get("v");
    }
}
