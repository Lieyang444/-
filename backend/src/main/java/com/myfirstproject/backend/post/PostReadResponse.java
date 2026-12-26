package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * spec R7：公开详情的响应（data = 十二键读面）。
 *
 * <p>与 {@link PostResponse} 分开，是因为 {@code GET /{id}} 与 {@code POST}/{@code PUT} 的回显
 * 从本期起<b>形状不同</b>（读面带计数、写回显不带，design D5）；共用一个类就得让 data 退化成
 * Object，把"键集恰好"这道防线交给运气。
 */
@JsonPropertyOrder({"code", "message", "data"})
public class PostReadResponse extends BaseResponse {

    private final PostReadDTO data;

    public PostReadResponse(PostReadDTO data) {
        super("OK", "success");
        this.data = data;
    }

    public PostReadDTO getData() {
        return data;
    }
}
