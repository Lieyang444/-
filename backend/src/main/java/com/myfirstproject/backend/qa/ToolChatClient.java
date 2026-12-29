package com.myfirstproject.backend.qa;

import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.qa.LlmChatClient.LlmStreamException;

/**
 * 非流式 + 工具调用的对话客户端（articles R9 生成面、qa R10 对话侧 resolve pass）。
 *
 * <p>它与 {@link LlmChatClient} 是**并列**关系而不是扩展：那条流式腿的契约（SSE 帧协议、
 * {@code Consumer<String>} 回调、{@code List<Map<String,String>>} 消息形状）本 change 零改动，
 * 而工具调用需要嵌套的 {@code message.tool_calls} 数组——字符串值的 Map 装不下它。
 * 因此另开一条腿，共用同一端点与同一"已配置"判据（proposal Why 2 / design D1）。
 */
public interface ToolChatClient {

    /** 判据与流式客户端同源：{@code app.ai.chat.model} + {@code app.ai.chat.base-url} 齐备。 */
    boolean isConfigured();

    /**
     * 一次非流式补全。
     *
     * @param messages OpenAI chat 消息（可含 {@code role:"tool"} 与 {@code tool_calls}，故值是 Object）
     * @param tools    OpenAI function schema 列表；由调用方（AiToolRegistry）给出，客户端不关心内容
     * @throws LlmStreamException 未配置 / 供应商非 2xx / 响应不可解析 ⇒ LLM_UNAVAILABLE；超时 ⇒ LLM_TIMEOUT
     */
    Completion complete(List<Map<String, Object>> messages, List<Map<String, Object>> tools)
            throws LlmStreamException;

    /**
     * 一次补全的结果。
     *
     * @param content      文本终稿；模型转去要工具时为 null（OpenAI 形状即 content:null）
     * @param toolCalls    本轮要求的工具调用；<b>永不为 null</b>（S2.3：没回工具是常态出口，不是异常）
     * @param finishReason 供应商给的结束因（stop / tool_calls / length…），缺失为空串
     */
    record Completion(String content, List<ToolCall> toolCalls, String finishReason) {
    }

    /**
     * 一次工具调用请求。
     *
     * @param arguments 模型给的参数 **JSON 串原文**（不在客户端预先解析：解析失败要按 S4.5
     *                  返回"给模型看的错误 JSON"，而不是在传输层炸掉整轮）
     */
    record ToolCall(String id, String name, String arguments) {
    }
}
