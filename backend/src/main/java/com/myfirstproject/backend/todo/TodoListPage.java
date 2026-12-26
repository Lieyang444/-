package com.myfirstproject.backend.todo;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 列表容器<b>恰两键</b> {@code {items,nextCursor}}（spec §3.4）——刻意没有 {@code total}：
 * keyset 分页不承诺跨页快照，给了计数就有人拿它推算页数并依赖推算结果（design D13）。
 * {@code nextCursor} 到底为 {@code null}（显式 null 优于空串/缺键，PostsFeedResponse 同立场）。
 */
@Schema(name = "TodoListPage")
@JsonPropertyOrder({"items", "nextCursor"})
public record TodoListPage(List<TodoView> items, String nextCursor) {
}
