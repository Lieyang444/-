package com.myfirstproject.backend.post;

import java.io.Serializable;
import java.util.Objects;

/**
 * {@code article_votes} 与 {@code article_favorites} 没有单列 id——"一人一票""一人一收藏"的
 * 事实源就是这对键（照 {@code community/UserPostId} 同法，V20 两表列名同形同名同型）。
 *
 * <p>刻意<b>不</b>与 community 侧共用一个 IdClass：那边的字段叫 {@code postId}，硬要用 JPA
 * 共用就得让文章表接受一个叫 postId 的属性，等于把"两套表勿混"（V20 头注释）这条边界抹掉。
 * 不继承 {@code BaseEntity}：硬套 {@code @MappedSuperclass} 会让 dev 的 {@code ddl-auto=update}
 * 给线上表补出一个 spec 里没有的 id 列。
 */
public class UserArticleId implements Serializable {

    private String userId;
    private String articleId;

    public UserArticleId() {
    }

    public UserArticleId(String userId, String articleId) {
        this.userId = userId;
        this.articleId = articleId;
    }

    public String getUserId() {
        return userId;
    }

    public String getArticleId() {
        return articleId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UserArticleId other)) {
            return false;
        }
        return Objects.equals(userId, other.userId) && Objects.equals(articleId, other.articleId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, articleId);
    }
}
