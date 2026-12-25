package com.myfirstproject.backend.community;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;
import com.myfirstproject.backend.post.PageResult;

/**
 * community spec R9/R10 + design D2 的参与面封套。<b>写侧不回显整行</b>：投票只回
 * {@code {value}}、收藏只回 {@code {alreadyFavorited}}——写请求的应答的职责是
 * "服务端最终裁定成什么了"，不是把明细表搬给前端（那会让前端去信一个刚从自己请求里
 * 抄回来的时间戳）。计数与"我的状态"另有读面（R5 详情 / R10 engagement）。
 */
public final class EngagementResponse {

    private EngagementResponse() {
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

    /**
     * "我的收藏"投影：前五个键与 home R4 热帖流<b>逐键同名同口径</b>（excerpt 同 160 码点、
     * publishedAt 同 ISO 毫秒 UTC），追加一个 favoritedAt 表达"我什么时候收的"。
     * 同口径不是为了好看——前端同一张卡片组件要吃两个源，多一个别名就多一层适配。
     */
    @JsonPropertyOrder({"postId", "title", "excerpt", "replyCount", "publishedAt", "favoritedAt"})
    public record FavoriteItem(String postId, String title, String excerpt, int replyCount,
                               String publishedAt, String favoritedAt) {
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
    public static class FavoritePage extends BaseResponse {

        private final PageResult<FavoriteItem> data;

        public FavoritePage(PageResult<FavoriteItem> data) {
            super("OK", "success");
            this.data = data;
        }

        public PageResult<FavoriteItem> getData() {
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
