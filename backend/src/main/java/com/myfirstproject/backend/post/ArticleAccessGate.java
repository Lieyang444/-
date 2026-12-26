package com.myfirstproject.backend.post;

import java.util.List;
import java.util.regex.Pattern;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * spec R2/R3 的文章门（照 {@code community/PostAccessGate} 形态）：评论/投票/收藏在碰自己的表之前，
 * 先按文章状态裁决——<b>draft</b>、不存在、非法 id 形状三态给出与
 * {@code GET /api/v1/articles/{id}} 字节一致的 404 {@code ARTICLE_NOT_FOUND}。
 *
 * <p>与 posts 侧的唯一语义差异是"可读"的判据：社区帖排除 {@code offline}，文章只放行
 * {@code published}（{@code PostService#getPublished} 同判据）。刻意用 JdbcTemplate 直查
 * 而不是注入 {@code PostRepository}：参与面只需要 status 一列，拉整个实体进来就把
 * "门"和"读面"耦合在同一份 DTO 演进上——门要长年不变，读面会加键。
 */
@Component
public class ArticleAccessGate {

    private static final Pattern UUID_SHAPE = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final JdbcTemplate jdbc;

    public ArticleAccessGate(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 形状先于查库：非法 id 连一次 SELECT 都不配，也不给任何"存在性"信号。 */
    public static boolean isUuidShape(String id) {
        return id != null && UUID_SHAPE.matcher(id).matches();
    }

    /** 不可寻址即抛，可寻址静默放行。 */
    public void requireReadable(String articleId) {
        if (!isUuidShape(articleId)) {
            throw notFound();
        }
        List<String> statuses = jdbc.queryForList("SELECT status FROM articles WHERE id = ?",
                String.class, articleId);
        if (statuses.isEmpty() || !"published".equals(statuses.get(0))) {
            throw notFound();
        }
    }

    /** 码与文案的<b>唯一持有处</b>：{@code PostService} 的详情门也调这里，两轨才可能字节同形。 */
    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "Article not found.");
    }
}
