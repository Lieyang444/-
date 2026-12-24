package com.myfirstproject.backend.embed;

import java.util.List;

/**
 * 文本嵌入客户端（guides R7 / ai-assistant S3 共用）。一期由向量列走应用层余弦，
 * 故返回裸 float[]（维度由模型决定，写入 doc_embeddings.embedding JSON）。
 *
 * <p>契约（spec S7.3/S7.4）：
 * <ul>
 *   <li>{@link #isConfigured()} 每调用现读 Environment——`AI_EMBED_MODEL` 未配置时返回 false，
 *       消费者据此进入"积压不报错、配置就绪后自动排空"分支（S7.4）。</li>
 *   <li>{@link #embed(List)} 任何非成功（网络/非 2xx/解析失败）一律抛异常，交由消费者
 *       做单文档退避重试（S7.3），永不向上冒泡为 HTTP 5xx。</li>
 * </ul>
 */
public interface EmbeddingClient {

    boolean isConfigured();

    /** 与入参等长、按序对齐的向量列表；实现须保证 size 一致，否则视为失败抛异常。 */
    List<float[]> embed(List<String> texts);
}
