package com.myfirstproject.backend.community;

import java.util.List;
import java.util.regex.Pattern;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * design D7：评论/投票/收藏在碰自己的表之前，先按帖子状态裁决——{@code offline}、
 * 不存在、非法 id 形状三态给出与 {@code GET /api/v1/posts/{id}}（home S5.2）<b>字节一致</b>的
 * 404 POST_NOT_FOUND。复用同一个 code + 同一句固定文案（不回显 id），前端就只有一条分支，
 * 而"存在但下线"这件事也不会从参与面上被说出来。
 */
@Component
public class PostAccessGate {

    private static final Pattern UUID_SHAPE = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final JdbcTemplate jdbc;

    public PostAccessGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 形状先于查库：非法 id 连一次 SELECT 都不配，也不给任何"存在性"信号。 */
    public static boolean isUuidShape(String id) {
        return id != null && UUID_SHAPE.matcher(id).matches();
    }

    /** 不可寻址即抛，可寻址静默放行。 */
    public void requireReadable(String postId) {
        if (!isUuidShape(postId)) {
            throw notFound();
        }
        List<String> statuses = jdbc.queryForList("SELECT status FROM posts WHERE id = ?", String.class, postId);
        if (statuses.isEmpty() || "offline".equals(statuses.get(0))) {
            throw notFound();
        }
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "POST_NOT_FOUND", "Post not found.");
    }
}
