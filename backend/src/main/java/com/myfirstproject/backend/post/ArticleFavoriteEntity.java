package com.myfirstproject.backend.post;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * spec R6：一行 = "这个人收着这篇文章"。没有值、没有软删位——收藏只有"有"和"没有"两种状态，
 * 重复收藏撞主键，应用层把它映射成 200 幂等而不是 500。
 *
 * <p>{@code articleId} 上的 FK 是 RESTRICT：文章删除时由应用层在同一事务内先清明细
 * （{@code PostService#delete}，design D9），不靠 DDL 级联把用户存下的东西悄悄抹掉。
 * {@code columnDefinition} 与 V20 逐列对齐（{@code ArticleVoteEntity} 同判例）。
 */
@Entity
@Table(name = "article_favorites")
@IdClass(UserArticleId.class)
public class ArticleFavoriteEntity {

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String userId;

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String articleId;

    @Column(nullable = false, updatable = false, columnDefinition = "DATETIME(3)")
    private Instant createdAt;

    public String getUserId() {
        return userId;
    }

    public String getArticleId() {
        return articleId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
