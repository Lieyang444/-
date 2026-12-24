package com.myfirstproject.backend.qa;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Prompt 组装（qa spec R2/S2.2 + R4/S4.4 双向锁定：模板即验收）。
 * 零 I/O 纯函数；窗口切片在调用方（SQL LIMIT 10），这里只做 system 前置与形状拼装。
 */
final class PromptBuilder {

    static final int WINDOW_MESSAGES = 10; // S2.2：最近 10 条，user/assistant 各算 1 条

    /** S4.4 三段式契约（定性结论→依据引用编号→分步操作）；语料块在 1.5 接入后追加。 */
    static final String SYSTEM = """
            You are the trip helper for visitors staying in China. \
            Answer using ONLY the provided context snippets, citing them as [1], [2], ... \
            If the context cannot support an answer, say plainly that you are not sure and suggest \
            where to ask instead — never invent facts.
            Always answer in exactly three parts:
            1) Conclusion: one direct sentence answering the question.
            2) Why: the evidence, citing sources like [1].
            3) Steps: short numbered actions the traveler can take now.""";

    private PromptBuilder() {
    }

    /** window = 该会话最近 ≤10 条消息（时间升序，含本轮提问）；无检索上下文时兼容旧入口。 */
    static List<Map<String, String>> build(List<Map<String, String>> window) {
        return build(window, null);
    }

    /** context = RAG 语料块（"[n] 标题: 片段" 每行一条，S3/S4.4 依据编号素材），置于窗口之前。 */
    static List<Map<String, String>> build(List<Map<String, String>> window, String context) {
        List<Map<String, String>> out = new ArrayList<>();
        out.add(Map.of("role", "system", "content", SYSTEM));
        if (context != null && !context.isBlank()) {
            out.add(Map.of("role", "system", "content", "Context snippets:\n" + context));
        }
        out.addAll(window);
        return out;
    }

    /** S2.1 隐式建档标题：去换行后截 60 码点（列宽 240 为 utf8mb4 存储宽限）。 */
    static String deriveTitle(String firstMessage) {
        String flat = firstMessage.replace("\r", "").replace("\n", "").strip(); // S2.1 去换行=剥除非折空格
        int end = flat.offsetByCodePoints(0, Math.min(60, flat.codePointCount(0, flat.length())));
        return flat.substring(0, end);
    }
}
