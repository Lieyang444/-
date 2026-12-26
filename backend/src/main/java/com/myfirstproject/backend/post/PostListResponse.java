package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** spec R2/R7：列表响应（data = 分页容器，项为十二键读面）。 */
@JsonPropertyOrder({"code", "message", "data"})
public class PostListResponse extends BaseResponse {

    private final PageResult<PostReadDTO> data;

    public PostListResponse(PageResult<PostReadDTO> data) {
        super("OK", "success");
        this.data = data;
    }

    public PageResult<PostReadDTO> getData() {
        return data;
    }
}
