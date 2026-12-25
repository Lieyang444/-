package com.myfirstproject.backend.common;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

/**
 * spec 后端 CRUD R1：实体公共列——CHAR(36) UUIDv7 主键（值由服务层经 {@link Uuid7} 赋，
 * 时间有序防页分裂，不依赖生成器）+ UTC DATETIME(3) 双时间戳（createdAt 只写一次，
 * updatedAt 每次 UPDATE 刷新）。schema 事实源仍是 Flyway（ddl-auto=none），注解只是映射声明。
 */
@MappedSuperclass
public abstract class BaseEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    void stampCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void stampUpdate() {
        updatedAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
