package com.myfirstproject.backend.community;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.myfirstproject.backend.post.BaseResponse;

/**
 * community spec R2 成功封套：data 只有一个布尔——收集面没有任何值得回显的东西。
 * email 刻意不回显（请求里本来就有，回显只会把它多写进一份日志/缓存），
 * 键集由 ResponseShapeWhitelistTest 钉死。
 */
@JsonPropertyOrder({"code", "message", "data"})
public class WaitlistResponse extends BaseResponse {

    /** data 载荷：是否已在名单上（true=重复提交，走 200 幂等）。 */
    @JsonPropertyOrder({"alreadyOnList"})
    public record Data(boolean alreadyOnList) {
    }

    private final Data data;

    public WaitlistResponse(boolean alreadyOnList) {
        super("OK", "success");
        this.data = new Data(alreadyOnList);
    }

    public Data getData() {
        return data;
    }
}
