package com.myfirstproject.backend.community;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;
import com.myfirstproject.backend.post.PageResult;

/**
 * community spec R6/R7 的成功封套：评论与回复共用<b>同一个</b>投影形状（design 端点表），
 * 前端一份渲染逻辑吃两处。
 *
 * <p>作者只投影 {@code authorId}（design D5）：全站没有 displayName/nickname 事实源，
 * 脱敏 email 会在前端造出第二个身份来源并与 auth R8 的响应边界对撞，故宁可不给。
 */
public final class CommentResponse {

    private CommentResponse() {
    }

    @JsonPropertyOrder({"id", "postId", "parentCommentId", "content", "authorId", "createdAt", "updatedAt"})
    public record Data(String id, String postId, String parentCommentId, String content, String authorId,
                       String createdAt, String updatedAt) {
    }

    /** 单条（POST 201 / 回复 201）。 */
    @JsonPropertyOrder({"code", "message", "data"})
    public static class Single extends BaseResponse {

        private final Data data;

        public Single(Data data) {
            super("OK", "success");
            this.data = data;
        }

        public Data getData() {
            return data;
        }
    }

    /** 分页（顶层列表 / 回复列表），封套 {list, total, page, size} 复用 articles 同形。 */
    @JsonPropertyOrder({"code", "message", "data"})
    public static class Page extends BaseResponse {

        private final PageResult<Data> data;

        public Page(PageResult<Data> data) {
            super("OK", "success");
            this.data = data;
        }

        public PageResult<Data> getData() {
            return data;
        }
    }
}
