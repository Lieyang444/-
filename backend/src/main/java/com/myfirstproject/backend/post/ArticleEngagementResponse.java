package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * spec R5/R6 的参与面封套。<b>写侧不回显整行</b>：投票只回 {@code {value}}、收藏只回
 * {@code {alreadyFavorited}}——写请求的应答的职责是"服务端最终裁定成什么了"，不是把明细表
 * 搬给前端。计数在详情读面（R7 十二键），"我的状态"另有带 Bearer 的 engagement 端点。
 *
 * <p>形状与 {@code community/EngagementResponse} 逐键同名，但<b>类型不复用</b>：两轨的
 * {@code data} 里将来会长出各自的东西（文章侧下期可能有"我的文章收藏列表"），
 * 共用一个封套等于让一次 articles 的加键去动社区帖的契约。
 */
public final class ArticleEngagementResponse {

    private ArticleEngagementResponse() {
    }

    @JsonPropertyOrder({"value"})
    public record VoteData(String value) {
    }

    @JsonPropertyOrder({"alreadyFavorited"})
    public record FavoriteData(boolean alreadyFavorited) {
    }

    @JsonPropertyOrder({"myVote", "favorited"})
    public record EngagementData(String myVote, boolean favorited) {
    }

    @JsonPropertyOrder({"code", "message", "data"})
    public static class Vote extends BaseResponse {

        private final VoteData data;

        public Vote(VoteData data) {
            super("OK", "success");
            this.data = data;
        }

        public VoteData getData() {
            return data;
        }
    }

    @JsonPropertyOrder({"code", "message", "data"})
    public static class Favorite extends BaseResponse {

        private final FavoriteData data;

        public Favorite(FavoriteData data) {
            super("OK", "success");
            this.data = data;
        }

        public FavoriteData getData() {
            return data;
        }
    }

    @JsonPropertyOrder({"code", "message", "data"})
    public static class Engagement extends BaseResponse {

        private final EngagementData data;

        public Engagement(EngagementData data) {
            super("OK", "success");
            this.data = data;
        }

        public EngagementData getData() {
            return data;
        }
    }
}
