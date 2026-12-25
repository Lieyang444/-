package com.myfirstproject.backend.community;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * community spec R2：waitlist 一行 = 一个愿意等的邮箱，除时间戳外不携带任何画像。
 * 不继承 BaseEntity：收集面按 spec 只有 createdAt（没有"改邮箱"这件事），
 * 硬套公共基类会让 dev 的 ddl-auto=update 给线上表补一个 spec 里没有的 updatedAt 列。
 * columnDefinition 与 V13 DDL 逐列对齐（PostEntity 同判例：让迁移器在既有列上让位）。
 */
@Entity
@Table(name = "community_waitlist")
public class WaitlistEntity {

    @Id
    @Column(columnDefinition = "CHAR(36)")
    private String id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false, updatable = false, columnDefinition = "DATETIME(3)")
    private Instant createdAt;

    @PrePersist
    void stampCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
