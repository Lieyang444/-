package com.myfirstproject.backend.qa;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * LLM 流式对话客户端（qa spec R1；OpenAI 兼容协议——proposal 裁决③实施口径见其登记段）。
 * messages 形状即 OpenAI chat 语义 [{role,content},…]；onText 每增量回调一次。
 * 首 token 前一切失败统一抛 {@link LlmStreamException}(LLM_UNAVAILABLE)（S1.3）；
 * 客户端不自动重试（S8.2 防重复计费）。
 */
public interface LlmChatClient {

    /** 判据同 embed 判例：model+base-url 齐备；每调用现读 Environment（运行中补配免重启）。 */
    boolean isConfigured();

    void stream(List<Map<String, String>> messages, Consumer<String> onText) throws LlmStreamException;

    /** 流式调用失败：code ∈ LLM_UNAVAILABLE / LLM_TIMEOUT（qa spec §3.3 流内 error 帧码表）。 */
    class LlmStreamException extends Exception {
        private final String code;

        public LlmStreamException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
