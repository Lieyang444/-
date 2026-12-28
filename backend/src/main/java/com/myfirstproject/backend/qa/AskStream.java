package com.myfirstproject.backend.qa;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * SSE 帧写入器（qa spec §3.2 定版：每事件一行 `data: <json>` + 空行；`: ping` 注释帧）。
 * 不用 SseEmitter 判例登记：帧格式必须逐字节可契约（含 `data: ` 空格与注释帧），且流中
 * 已冲刷文本在断流时必须与落库一致（A-断流一致性）——自持 OutputStream 才可控。
 * 每帧即 flush（BFF/代理不缓冲的前提）。客户端断开（IOException）后静默吞掉：
 * 落库照常（S1.3 部分答案保留），生成侧由调用方在下一个 token 处感知。
 */
final class AskStream {

    private static final ObjectMapper OM = JsonMapper.builder().build();

    private final OutputStream out;
    private volatile boolean broken;

    AskStream(OutputStream out) {
        this.out = out;
    }

    boolean isBroken() {
        return broken;
    }

    synchronized void meta(String sessionId, String messageId) {
        frame(Map.of("event", "meta", "sessionId", sessionId, "messageId", messageId));
    }

    synchronized void delta(String text) {
        frame(Map.of("event", "delta", "text", text));
    }

    synchronized void citations(List<Map<String, Object>> items) {
        frame(Map.of("event", "citations", "items", items)); // 空数组不发 null（S3.2）
    }

    /**
     * S2.6：`contextTruncated` 如实申报"本轮装配 Prompt 时确有消息被 S2.2 的 10 条窗口丢弃"。
     * 恒发布尔（不发 null、不发缺字段）——§3.2 禁未知字段，也禁接收侧猜缺省。
     */
    synchronized void done(String finishReason, boolean contextTruncated) {
        frame(Map.of("event", "done", "finishReason", finishReason, "contextTruncated", contextTruncated));
    }

    synchronized void moderated(String reasonCode) {
        frame(Map.of("event", "moderated", "reasonCode", reasonCode));
    }

    synchronized void error(String code, String message, String traceId) {
        // 流内 error 帧 = §3.3 封套同形（traceId 可空；供应商报文绝不进帧，S7.4）
        java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("event", "error");
        m.put("code", code);
        m.put("message", message);
        if (traceId != null) {
            m.put("traceId", traceId);
        }
        frame(m);
    }

    synchronized void ping() {
        write(": ping\n\n");
    }

    private void frame(Map<String, Object> payload) {
        write("data: " + OM.writeValueAsString(payload) + "\n\n");
    }

    private void write(String s) {
        if (broken) {
            return;
        }
        try {
            out.write(s.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            broken = true; // 客户端断开：帧停发，业务照常收尾（断流一致性）
        }
    }
}
