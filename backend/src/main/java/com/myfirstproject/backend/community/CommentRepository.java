package com.myfirstproject.backend.community;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * R7 的两条读面都写成"未软删 + 一个线程位"的对称形状：顶层是 {@code parentCommentId IS NULL}，
 * 回复是 {@code parentCommentId = :parentId}，其余（排序、分页、排除软删）共用同一口径。
 * 排序键 {@code createdAt ASC, id ASC}——DATETIME(3) 同毫秒写入是真会发生的，
 * 无第二键时分页游标会漂（id 是 UUIDv7，时间有序，天然是稳定的同刻决胜位）。
 */
public interface CommentRepository extends JpaRepository<CommentEntity, String> {

    Page<CommentEntity> findByPostIdAndParentCommentIdIsNullAndDeletedAtIsNull(
            String postId, Pageable pageable);

    Page<CommentEntity> findByParentCommentIdAndDeletedAtIsNull(String parentCommentId, Pageable pageable);

    /** 详情聚合（home R5 的 commentCount）：只数顶层未删，与 R7 顶层列表同口径。 */
    long countByPostIdAndParentCommentIdIsNullAndDeletedAtIsNull(String postId);

    /**
     * R6 回复目标合法性：必须"存在、未软删、属于同一帖"。三条一起判而不是分开查，
     * 是因为三种非法在契约里同码同字段（S6.3 用 400 而非 404，正是为了不说出
     * "这个评论 id 存在但不属于本帖"）。
     */
    @Query("select c from CommentEntity c where c.id = :id and c.deletedAt is null and c.postId = :postId")
    List<CommentEntity> findActiveTarget(@Param("id") String id, @Param("postId") String postId);
}
