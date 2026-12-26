package com.myfirstproject.backend.post;

import java.time.Instant;

import com.myfirstproject.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * spec R2：一行评论 = 一个（文章，作者，正文）三元组，线程形状只由 {@code parentCommentId}
 * 一个可空列裁定（NULL 即顶层）。与 {@code community/CommentEntity} 同形，两处刻意不同：
 *
 * <ul>
 *   <li><b>列名就是 {@code content}</b>。posts 侧因为 V13 已有 {@code bodyMd} 才需要
 *       {@code @Column(name="bodyMd")} 映射（那是用户裁决保留的历史列名）；V20 新建表时直接
 *       把列叫成 content，别再照抄那句映射——照抄会得到一个不存在的列。</li>
 *   <li>{@code verified}（V20 的审核位）刻意<b>不映射</b>：本期没有任何读写方，而 dev 是
 *       {@code ddl-auto=update}，多一个映射就多一次把 TINYINT(1) 漂成 bit(1) 的机会。
 *       schema 事实源是 Flyway，实体只声明自己要碰的列。</li>
 * </ul>
 */
@Entity
@Table(name = "article_comments")
public class ArticleCommentEntity extends BaseEntity {

    @Column(name = "articleId", nullable = false, columnDefinition = "CHAR(36)")
    private String articleId;

    @Column(name = "userId", nullable = false, columnDefinition = "CHAR(36)")
    private String userId;

    @Column(name = "parentCommentId", columnDefinition = "CHAR(36)")
    private String parentCommentId;

    @Column(name = "content", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(name = "deletedAt", columnDefinition = "DATETIME(3)")
    private Instant deletedAt;

    public String getArticleId() {
        return articleId;
    }

    public void setArticleId(String articleId) {
        this.articleId = articleId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getParentCommentId() {
        return parentCommentId;
    }

    public void setParentCommentId(String parentCommentId) {
        this.parentCommentId = parentCommentId;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }
}
