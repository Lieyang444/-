package com.myfirstproject.backend.community;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * community spec R12 的成功封套：{@code data} 为 {@code {list,total,page,size,nextCursor}} 恰五键。
 *
 * <p>两种分页模式共用一个形状，靠 {@code page} 是不是 {@code null} 让响应<b>自己声明</b>模式——
 * 客户端拿到 {@code page=null} 就知道本次是游标位，不必回头查自己发过什么参数。
 * {@code nextCursor} 到底时为 {@code null}（不是空串、不是缺键）：空串会被当成"有一个空游标"，
 * 缺键则逼每个客户端写 {@code ??}，两者都不如一个显式的 null 诚实。
 *
 * <p>{@code @Schema(name=...)} 不是装饰：springdoc 按<b>类简名</b>建模型，而
 * {@code CommentResponse} 里已经躺着同名 {@code Page}/{@code Data}。不加钉时快照门实测把
 * 三方（评论分页两处 + 本列表）并成一个 {@code Page}、{@code data} 指向评论项 {@code Data}，
 * 三个端点的文档形全错。简名撞车只在契约层咬人，运行时序列化无恙——所以只能靠这道门盯。
 */
public final class PostsFeedResponse {

    private PostsFeedResponse() {
    }

    /**
     * 列表项恰七键。刻意<b>不含</b>：
     * {@code replyCount}（V5 静态种子列，与实时 {@code commentCount} 并排等于让读者挑一个错的去读）、
     * {@code downCount}（列表不是表决页）、{@code authorType}（详情才需要的作者面）、
     * {@code bodyMd}（列表不搬运全文）。
     */
    @Schema(name = "PostsFeedItem")
    @JsonPropertyOrder({"postId", "title", "excerpt", "publishedAt", "commentCount", "upCount", "favoriteCount"})
    public record Item(String postId, String title, String excerpt, String publishedAt,
                       long commentCount, long upCount, long favoriteCount) {
    }

    /** {@code page} 用包装类型：游标模式下它是 null，而 {@code int} 只能拿 0 撒谎。 */
    @Schema(name = "PostsFeedData")
    @JsonPropertyOrder({"list", "total", "page", "size", "nextCursor"})
    public record Data(List<Item> list, long total, Integer page, int size, String nextCursor) {
    }

    @Schema(name = "PostsFeedPage")
    @JsonPropertyOrder({"code", "message", "data"})
    public static class Page extends BaseResponse {

        private final Data data;

        public Page(Data data) {
            super("OK", "success");
            this.data = data;
        }

        public Data getData() {
            return data;
        }
    }
}
