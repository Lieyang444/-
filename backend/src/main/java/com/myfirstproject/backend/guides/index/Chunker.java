package com.myfirstproject.backend.guides.index;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 切块（guides S7.1）：目标 800 码点、重叠 100、按标题边界优先。
 *
 * <p>算法裁决登记（spec 只给参数，形状是实现职责）：
 * ① 标题行（^#{1,6} ）优先作切点，小节贪心拼合到 ≤800 码点；
 * ② 重叠 100 只作用于超长小节的内部滑窗（窗 800、步进 700）——标题对齐的
 * 干净边界再叠 100 码点尾巴纯属复制噪声，"标题边界优先"即隐含边界不需重叠；
 * ③ 码点口径（非 UTF-16 长度），emoji/生僻字不劈叉；④ 空白正文 → 空列表
 * （发布闸门保证不会出现，防御分支）。
 */
public final class Chunker {

    static final int TARGET = 800;
    static final int OVERLAP = 100;
    private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6} ");

    private Chunker() {
    }

    public static List<String> chunks(String md) {
        String text = md == null ? "" : md.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> units = new ArrayList<>();
        for (String section : sections(text)) {
            if (cpLen(section) <= TARGET) {
                units.add(section);
            } else {
                units.addAll(window(section));
            }
        }
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String unit : units) {
            if (cpLen(cur.toString()) > 0 && cpLen(cur.toString()) + 2 + cpLen(unit) > TARGET) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) {
                cur.append("\n\n");
            }
            cur.append(unit);
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    /** 标题行开新节；首个标题之前的前言独立成节。 */
    private static List<String> sections(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = HEADING.matcher(text);
        List<Integer> starts = new ArrayList<>();
        while (m.find()) {
            starts.add(m.start());
        }
        if (starts.isEmpty()) {
            out.add(text);
            return out;
        }
        if (starts.get(0) > 0) {
            String pre = text.substring(0, starts.get(0)).strip();
            if (!pre.isEmpty()) {
                out.add(pre);
            }
        }
        for (int i = 0; i < starts.size(); i++) {
            int to = (i + 1 < starts.size()) ? starts.get(i + 1) : text.length();
            String sec = text.substring(starts.get(i), to).strip();
            if (!sec.isEmpty()) {
                out.add(sec);
            }
        }
        return out;
    }

    /** 超长小节滑窗：窗 800 码点、步进 700（= 重叠 100 码点）。 */
    private static List<String> window(String section) {
        List<String> out = new ArrayList<>();
        int len = cpLen(section);
        int start = 0;
        while (start < len) {
            int end = Math.min(start + TARGET, len);
            out.add(section.substring(
                    section.offsetByCodePoints(0, start),
                    section.offsetByCodePoints(0, end)));
            if (end >= len) {
                break;
            }
            start = end - OVERLAP;
        }
        return out;
    }

    private static int cpLen(String s) {
        return s.codePointCount(0, s.length());
    }
}
