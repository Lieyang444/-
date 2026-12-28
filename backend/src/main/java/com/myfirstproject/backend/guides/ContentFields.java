package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException.FieldError;

/**
 * 字段形状校验的单源（add-attraction-fact-collection tasks 1.3）。
 *
 * <p>提自 {@link AdminContentService}（R6 写面），语义逐字不变：admin 写面与候选事实导入
 * （R13 S13.3「值形状复用 R6 校验矩阵」）必须走<b>同一个方法</b>，否则「人工审过的候选」
 * 与「admin 手写的值」会出现两套宽严不一的闸——这是本文件存在的唯一理由。
 * 新调用方（guides.facts）一律经此入口，不得复制粘贴校验逻辑。
 */
public final class ContentFields {

    public static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    public static final Set<String> DAYS = Set.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");
    /**
     * R6 景点文本列上限（与 {@code AdminContentService} 建/改景点调用 {@code textOrErr} 时传的数字
     * 同源，边界由 ImportValidatorTest 钉住）。候选导入与候选采纳都查这张表，不再各自抄一遍数字。
     */
    public static final Map<String, Integer> ATTRACT_TEXT_CAPS = Map.of(
            "nameEn", 120, "nameZh", 120, "description", 300, "ticketPriceNote", 200, "addressEn", 255);

    private ContentFields() {
    }

    /**
     * 文本闸：strip 控制字符后按码点计量（spec 头注）。
     * 裁决登记：strip 豁免 \n/\t——"输入仅 strip 控制字符"若含换行，"正文 Markdown 原样存储"即不可满足
     * （Markdown 无换行不成立）；\r 一并剥除（换行统一 LF 口径）。required=必须给且非空。
     */
    public static String textOrErr(JsonNode body, String field, int maxCp, boolean required, List<FieldError> errs) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            if (required) {
                errs.add(new FieldError(field, "This field is required."));
            }
            return null;
        }
        if (!v.isTextual()) {
            errs.add(new FieldError(field, "This field must be a string."));
            return null;
        }
        String s = v.asText().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
        int cp = s.codePointCount(0, s.length());
        if (cp > maxCp || (required && cp == 0)) {
            errs.add(new FieldError(field, "Length or format is out of bounds."));
        }
        return s;
    }

    /** R6：YYYY-MM-DD 且 ≤ today（未来拒）；缺省语义（POST 置今天）在调用处。 */
    public static LocalDate dateOrErr(JsonNode body, String field, List<FieldError> errs) {
        return dateOrErr(body, field, errs, LocalDate.now(ZoneOffset.UTC));
    }

    /** 同上，但"今天"由调用方给（离线作业/测试注入时钟，避免用例跨 UTC 零点抖动）。 */
    public static LocalDate dateOrErr(JsonNode body, String field, List<FieldError> errs, LocalDate today) {
        JsonNode v = body.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isTextual()) {
            errs.add(new FieldError(field, "This field must be a string."));
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(v.asText());
            if (d.isAfter(today)) {
                errs.add(new FieldError(field, "Date must not be in the future."));
            }
            return d;
        } catch (java.time.format.DateTimeParseException e) {
            errs.add(new FieldError(field, "Date must be YYYY-MM-DD."));
            return null;
        }
    }

    /** 开放时间：≤7 项（按星期），每项 {day∈Mon..Sun, open/close=HH:mm}。缺省允许（NULL 列）。 */
    public static String openHoursJson(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("openHours");
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > 7) {
            errs.add(new FieldError("openHours", "Must be an array of at most 7 day windows."));
            return null;
        }
        for (JsonNode item : v) {
            JsonNode day = item.get("day");
            JsonNode open = item.get("open");
            JsonNode close = item.get("close");
            boolean ok = item.isObject() && day != null && day.isTextual() && DAYS.contains(day.asText())
                    && open != null && open.isTextual() && HH_MM.matcher(open.asText()).matches()
                    && close != null && close.isTextual() && HH_MM.matcher(close.asText()).matches();
            if (!ok) {
                errs.add(new FieldError("openHours", "Each window needs day Mon..Sun and HH:mm open/close."));
                return null;
            }
        }
        return v.toString();
    }

    /** 写入面只管形状（≤5 条、https 前缀、题长）；"≥1 条"是发布闸门的活（S5.5，draft 可空装）。 */
    public static String sourceLinksJson(JsonNode body, List<FieldError> errs) {
        JsonNode v = body.get("sourceLinks");
        if (v == null || v.isNull()) {
            return null;
        }
        if (!v.isArray() || v.size() > 5) {
            errs.add(new FieldError("sourceLinks", "Must be an array of at most 5 links."));
            return null;
        }
        for (JsonNode item : v) {
            JsonNode title = item.get("title");
            JsonNode url = item.get("url");
            boolean ok = item.isObject() && title != null && title.isTextual()
                    && title.asText().codePointCount(0, title.asText().length()) <= 80
                    && url != null && url.isTextual() && url.asText().startsWith("https://");
            if (!ok) {
                errs.add(new FieldError("sourceLinks", "Each link needs title<=80 and an https URL."));
                return null;
            }
        }
        return v.toString();
    }
}
