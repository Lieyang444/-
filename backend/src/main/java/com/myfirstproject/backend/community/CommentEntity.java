package com.myfirstproject.backend.community;

import java.time.Instant;

import com.myfirstproject.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * community spec R6：一行评论 = 一个（帖，作者，正文）三元组，线程形状只由
 * {@code parentCommentId} 一个可空列裁定——NULL 即顶层，非 NULL 即该评论的回复。
 * 不为此另开第二张表（design D1：同一语义两张表会让"哪张是事实源"变成人脑知识）。
 *
 * <p>字段叫 {@code content}、列名维持 V13 的 {@code bodyMd}（design D2 用户裁决保留列名）：
 * API 侧统一叫 content，映射靠 {@code @Column(name=...)}。列宽 MEDIUMTEXT 不动，
 * 2000 码点的业务上限由应用层判据管，不由列宽管。
 *
 * <p>{@code verified}（V13 的审核位）刻意<b>不映射</b>：本期没有任何读写方，而 dev 是
 * {@code ddl-auto=update}——多写一个映射就多一次把 TINYINT(1) 漂成 bit(1) 的机会。
 * schema 的事实源是 Flyway，实体只声明自己要碰的列（WaitlistEntity 同判例）。
 */
@Entity
@Table(name = "comments")
public class CommentEntity extends BaseEntity {

    @Column(name = "postId", nullable = false, columnDefinition = "CHAR(36)")
    private String postId;

    @Column(name = "userId", nullable = false, columnDefinition = "CHAR(36)")
    private String userId;

    @Column(name = "parentCommentId", columnDefinition = "CHAR(36)")
    private String parentCommentId;

    @Column(name = "bodyMd", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String content;

    @Column(name = "deletedAt", columnDefinition = "DATETIME(3)")
    private Instant deletedAt;

    public String getPostId() {
        return postId;
    }

    public void setPostId(String postId) {
        this.postId = postId;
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
