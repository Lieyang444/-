package com.myfirstproject.backend.post;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** spec R2：列表响应（data = 分页容器）。 */
@JsonPropertyOrder({"code", "message", "data"})
public class PostListResponse extends BaseResponse {

    private final PageResult<PostDTO> data;

    public PostListResponse(PageResult<PostDTO> data) {
        super("OK", "success");
        this.data = data;
    }

    public PageResult<PostDTO> getData() {
        return data;
    }
}
