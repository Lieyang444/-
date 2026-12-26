package com.myfirstproject.backend.todo;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * todo spec §3.1 的实体投影：<b>恰七键</b>，{@code userId} 从不上线（归属是服务端信息，
 * 出现在响应里就是隐私泄漏面）。时间串由 {@link TodoService} 用固定 formatter 产出
 * （恒含毫秒的 ISO 8601 UTC），这里只搬运不再格式化。
 *
 * <p>{@code @Schema(name=...)} 是 R12 契约门的教训位：springdoc 按类简名建模型，
 * 钉名防同名合并（design D7）。
 */
@Schema(name = "TodoView")
@JsonPropertyOrder({"id", "title", "notes", "done", "version", "createdAt", "updatedAt"})
public record TodoView(String id, String title, String notes, boolean done, long version,
                       String createdAt, String updatedAt) {
}
