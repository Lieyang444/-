package com.myfirstproject.backend.post;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/**
 * spec R5：一行 = "这个人对这篇文章的一次表态"，赞与踩是<b>同一行</b>的两种取值。
 * 复合主键 {@code (userId, articleId)} 即一人一票的事实源：改票是这一行的 {@code value}
 * 被覆盖，不是删了再插，因此没有"票短暂消失"的中间态，并发也长不出第二行。
 *
 * <p>{@code createdAt} 语义是<b>首次</b>投票时刻、改票不刷新（V20 列注释），故 {@code updatable
 * = false}，而改票一律走 {@link ArticleVoteRepository#upsert} 的原生语句而非实体 save。
 * {@code columnDefinition} 与 V20 DDL 逐列对齐，让 dev 的 {@code ddl-auto=update} 在既有列上让位。
 * 与 {@code PostVoteEntity} 无关：两轨的表、键、门都是两套（V20 头注释）。
 */
@Entity
@Table(name = "article_votes")
@IdClass(UserArticleId.class)
public class ArticleVoteEntity {

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String userId;

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String articleId;

    @Column(nullable = false, columnDefinition = "ENUM('up','down')")
    private String value;

    @Column(nullable = false, updatable = false, columnDefinition = "DATETIME(3)")
    private Instant createdAt;

    public String getUserId() {
        return userId;
    }

    public String getArticleId() {
        return articleId;
    }

    public String getValue() {
        return value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
