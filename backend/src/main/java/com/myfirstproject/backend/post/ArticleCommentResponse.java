package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * spec R2/R3 的成功封套：评论与回复共用<b>同一个</b>七键投影（前端一份渲染逻辑吃两处），
 * 分页容器复用 articles 自己的 {@link PageResult}（{@code {list,total,page,size}}）。
 *
 * <p>作者只投影 {@code authorId}：全站没有 displayName/nickname 事实源，脱敏 email 会在前端
 * 造出第二个身份来源并与 auth R8 的响应边界对撞，故宁可不给（community D5 同判例）。
 */
public final class ArticleCommentResponse {

    private ArticleCommentResponse() {
    }

    @JsonPropertyOrder({"id", "articleId", "parentCommentId", "content", "authorId", "createdAt", "updatedAt"})
    public record Data(String id, String articleId, String parentCommentId, String content, String authorId,
                       String createdAt, String updatedAt) {
    }

    /** 单条（POST 201）。 */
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

    /** 分页（顶层列表 / 回复列表）。 */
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
