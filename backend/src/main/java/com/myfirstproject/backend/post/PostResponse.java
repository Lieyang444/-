package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** spec R2：详情/创建/更新的响应（data = 单条 PostDTO）。 */
@JsonPropertyOrder({"code", "message", "data"})
public class PostResponse extends BaseResponse {

    private final PostDTO data;

    public PostResponse(PostDTO data) {
        super("OK", "success");
        this.data = data;
    }

    public PostDTO getData() {
        return data;
    }
}
