package com.myfirstproject.backend.community;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * community spec R10：一行 = "这个人收着这个帖"。没有值、没有软删位——收藏这件事
 * 只有"有"和"没有"两种状态，重复收藏撞主键（应用层把它映射成 200 幂等，而不是 500）。
 *
 * <p>{@code idx_fav_user(userId, createdAt)} 是"我的收藏"按收藏时刻倒序分页的读键；
 * 帖子下线时收藏行<b>不删</b>（我们不改写用户存下的东西），只在读时 JOIN 过滤（design D11）。
 */
@Entity
@Table(name = "post_favorites")
@IdClass(UserPostId.class)
public class PostFavoriteEntity {

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String userId;

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String postId;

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

    public Instant getCreatedAt() {
        return createdAt;
    }
}
