package com.myfirstproject.backend.guides.index;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 景点事实卡装配（guides S7.6，expand-rag-knowledge-base tasks 2.1）。
 *
 * <p>为什么不直拼：`attractions` 一行里混着名称、JSON 的 {@code openHours}/{@code transport}、
 * 票价串与短导语，异构字段直切成块正是归档裁决 D6 说的"噪声 chunk"（D6 的结论是景点本体不入
 * 索引，其立论前提——景点行只有名称+空壳字段——已被 published 35 个的覆盖率实测推翻：
 * ticketPriceNote 35/35、transport 34/35、description 34/35、openHours 24/35，见该 change design §0）。
 * 本轮的回应是<b>改装配口径而非推翻结论</b>：每个字段渲染成一行 {@code 字段名: 值} 的自含语义行，
 * JSON 数组展开成可读行，单个 chunk 内不再混装异构字段。
 *
 * <p>口径固定（顺序即口径，测试逐行钉死）：名称 → 城市 → 开放时间 → 到达方式 → 票价 → 短导语 → 地址；
 * <b>NULL/空字段整行跳过</b>（覆盖率不到 100%，留空行等于给语料塞无信息行）。到达方式每项一行
 * ——一条 chunk 里出现两种交通方式是常态，压成一行会让"地铁怎么到"和"公交怎么到"互相污染。
 */
public final class AttractionFactCard {

    private final ObjectMapper om;

    public AttractionFactCard(ObjectMapper om) {
        this.om = om;
    }

    /** 行式事实卡文本；{@code row} 为 attractions 单行（列名即键）。 */
    public String render(Map<String, Object> row) {
        List<String> lines = new ArrayList<>();
        String nameEn = str(row.get("nameEn"));
        String nameZh = str(row.get("nameZh"));
        if (nameEn != null) {
            lines.add("# " + (nameZh == null ? nameEn : nameEn + "（" + nameZh + "）"));
        }
        addLine(lines, "City", str(row.get("cityCode")));
        String open = openHoursLine(str(row.get("openHours")));
        if (open != null) {
            lines.add(open);
        }
        lines.addAll(transportLines(str(row.get("transport"))));
        addLine(lines, "Ticket", str(row.get("ticketPriceNote")));
        addLine(lines, "About", str(row.get("description")));
        addLine(lines, "Address", str(row.get("addressEn")));
        return String.join("\n", lines);
    }

    /** {@code [{day,open,close}]}（≤7，guides R6）→ 单行 {@code Open: Mon 06:00–23:00 · Sun …}。 */
    private String openHoursLine(String json) {
        List<String> parts = new ArrayList<>();
        for (JsonNode e : array(json)) {
            String day = text(e, "day");
            String open = text(e, "open");
            String close = text(e, "close");
            if (day == null && open == null && close == null) {
                continue;
            }
            String hours = (open == null || close == null) ? null : open + "–" + close;
            parts.add(day == null ? hours : (hours == null ? day : day + " " + hours));
        }
        parts.removeIf(java.util.Objects::isNull);
        return parts.isEmpty() ? null : "Open: " + String.join(" · ", parts);
    }

    /** {@code [{mode,line,station,note}]}（≤6，V9）→ 每项一行 {@code Getting in: metro Line 9 → Stn, note}。 */
    private List<String> transportLines(String json) {
        List<String> out = new ArrayList<>();
        for (JsonNode e : array(json)) {
            String mode = text(e, "mode");
            String line = text(e, "line");
            String station = text(e, "station");
            String note = text(e, "note");
            String head = join(" ", mode, line);
            if (head == null && station == null && note == null) {
                continue;   // 整项空 ⇒ 整行跳过
            }
            String value = head == null ? "" : head;
            if (station != null) {
                value = value.isEmpty() ? station : value + " → " + station;
            }
            if (note != null) {
                value = value.isEmpty() ? note : value + ", " + note;
            }
            out.add("Getting in: " + value);
        }
        return out;
    }

    private Iterable<JsonNode> array(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        JsonNode node = om.readTree(json);
        return node.isArray() ? node : List.of();
    }

    private static void addLine(List<String> lines, String label, String value) {
        if (value != null) {
            lines.add(label + ": " + value);
        }
    }

    private static JsonNode child(JsonNode e, String key) {
        JsonNode v = e.get(key);
        return v == null || v.isNull() ? null : v;
    }

    private static String text(JsonNode e, String key) {
        JsonNode v = child(e, key);
        if (v == null) {
            return null;
        }
        String s = v.asString(null);
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String join(String sep, String... parts) {
        List<String> kept = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                kept.add(p.trim());
            }
        }
        return kept.isEmpty() ? null : String.join(sep, kept);
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
