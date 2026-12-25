package com.myfirstproject.backend.post;

import java.util.List;

import com.myfirstproject.backend.common.BaseEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * spec R1：PostEntity 继承 BaseEntity，业务字段 authorId/title/content(Markdown)/coverImage/tags(JSON)/status。
 * 表名 articles——V5 的 posts 表与 GET /api/v1/posts/{id} 已被 home 社区帖占用，且其
 * ENUM('open','resolved','offline') 语义不可调和（见 V12 注释）。
 * authorId 直存 FK 值、不挂对象图：加载用户实体对 DTO 毫无必要，也与 R2「禁止返回 Entity」同向。
 */
@Entity
@Table(name = "articles")
public class PostEntity extends BaseEntity {

    @Column(nullable = false, length = 36)
    private String authorId;

    @Column(nullable = false, length = 200)
    private String title;

    // dev 为 ddl-auto=update（2026-12-25 裁决）：实体与 V12 DDL 必须逐列严格对齐，否则 update
    // 每次启动都会按"实体默认"ALTER 改表——实测首轮把 MEDIUMTEXT 削成 varchar(255)、ENUM 削成
    // varchar(16)。columnDefinition 让迁移器让位（DDL 事实源仍是 Flyway/V12，这里只是声明对齐）。
    @Column(nullable = false, columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(length = 500)
    private String coverImage;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> tags;

    @Column(nullable = false, columnDefinition = "ENUM('draft','published') DEFAULT 'draft'")
    private PostStatus status;

    public String getAuthorId() {
        return authorId;
    }

    public void setAuthorId(String authorId) {
        this.authorId = authorId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getCoverImage() {
        return coverImage;
    }

    public void setCoverImage(String coverImage) {
        this.coverImage = coverImage;
    }

    public List<String> getTags() {
        return tags;
    }

    public void setTags(List<String> tags) {
        this.tags = tags;
    }

    public PostStatus getStatus() {
        return status;
    }

    public void setStatus(PostStatus status) {
        this.status = status;
    }
}
