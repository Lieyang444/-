package com.myfirstproject.backend.community;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * community spec R9：一行 = "这个人对这个帖的一次表态"，赞与踩是<b>同一行</b>的两种取值。
 * 复合主键 {@code (userId, postId)} 即一人一票的事实源（design D3）：改票是这一行的
 * {@code value} 被覆盖，不是删了再插，因此没有"票短暂消失"的中间态，并发也长不出第二行。
 *
 * <p>{@code createdAt} 语义是<b>首次</b>投票时刻，改票不刷新（V14 列注释）——所以它
 * {@code updatable = false}，而改票走原生 upsert 而不是实体 save。
 * {@code columnDefinition} 与 V14 DDL 逐列对齐，让 {@code ddl-auto=update} 在既有列上让位
 * （PostEntity 同判例）。
 */
@Entity
@Table(name = "post_votes")
@IdClass(UserPostId.class)
public class PostVoteEntity {

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String userId;

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String postId;

    @Column(nullable = false, columnDefinition = "ENUM('up','down')")
    private String value;

    @Column(nullable = false, updatable = false, columnDefinition = "DATETIME(3)")
    private Instant createdAt;

    @PrePersist
    void stampCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getUserId() {
        return userId;
    }

    public String getPostId() {
        return postId;
    }

    public String getValue() {
        return value;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
