package com.myfirstproject.backend.todo;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * todo 三面成功的封套（{@code {code:"OK",message,data}}，架构 §3.3）：
 * 201 创建 / 200 单查 / 200 PATCH 共用 {@link Single}，200 列表走 {@link Page}。
 * 嵌套简名 {@code Single}/{@code Page} 与 community 各 Response 撞车是既定事实，
 * 全靠 {@code @Schema(name=...)} 钉住契约模型不合并（R12 快照门实测教训，design D7）。
 */
public final class TodoResponse {

    private TodoResponse() {
    }

    @Schema(name = "TodoSingleResponse")
    @JsonPropertyOrder({"code", "message", "data"})
    public static class Single extends BaseResponse {

        private final TodoView data;

        public Single(TodoView data) {
            super("OK", "success");
            this.data = data;
        }

        public TodoView getData() {
            return data;
        }
    }

    @Schema(name = "TodoListEnvelope")
    @JsonPropertyOrder({"code", "message", "data"})
    public static class Page extends BaseResponse {

        private final TodoListPage data;

        public Page(TodoListPage data) {
            super("OK", "success");
            this.data = data;
        }

        public TodoListPage getData() {
            return data;
        }
    }
}
