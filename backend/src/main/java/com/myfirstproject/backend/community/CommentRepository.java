package com.myfirstproject.backend.community;

import java.util.Collection;
import java.util.List;
import java.util.Map;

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
 *
 * <p>评论数只有一条聚合（{@link #TOP_LEVEL_FILTER}），详情按单帖调、列表按整页调，
 * 两者共用同一 {@code WHERE} 因而必然同值。
 */
public interface CommentRepository extends JpaRepository<CommentEntity, String> {

    Page<CommentEntity> findByPostIdAndParentCommentIdIsNullAndDeletedAtIsNull(
            String postId, Pageable pageable);

    Page<CommentEntity> findByParentCommentIdAndDeletedAtIsNull(String parentCommentId, Pageable pageable);

    /**
     * "顶层且未软删"这条谓词的唯一持有处（design D5）：详情 R5 的单帖 commentCount 与列表 R12 的
     * 批量 commentCount 都从这里出。曾经它是 derived query 的方法名、批量版另写一份 WHERE，
     * 那等于同一语义两份定义——迟早一个改了另一个没改，症状是"列表说 3 条、详情说 2 条"，
     * 而这种偏差只能靠人工对账发现。
     */
    String TOP_LEVEL_FILTER = "parentCommentId IS NULL AND deletedAt IS NULL";

    /**
     * 按帖批量聚合评论数（列表 R12 / S12.9）：一页一次，不逐帖一枪。
     * 无评论的 postId <b>不出行</b>（{@link PostCount#orZero} 负责补 0）。
     */
    @Query(value = "SELECT postId AS postId, COUNT(*) AS cnt FROM comments"
            + " WHERE postId IN (:postIds) AND " + TOP_LEVEL_FILTER + " GROUP BY postId", nativeQuery = true)
    List<PostCount> selectTopLevelCounts(@Param("postIds") Collection<String> postIds);

    /**
     * {@link #selectTopLevelCounts} 的调用面包装：空集合直接给空 map。
     * 这层包装不是糖——{@code IN ()} 在 MySQL 里是语法错误，而"本页一条都没有"是合法状态，
     * 让每个调用方各自记得短路，等于把一次 500 挂在未来的某次改动上。
     */
    default Map<String, Long> countTopLevelByPostIds(Collection<String> postIds) {
        return postIds.isEmpty() ? Map.of() : PostCount.asMap(selectTopLevelCounts(postIds));
    }

    /**
     * R6 回复目标合法性：必须"存在、未软删、属于同一帖"。三条一起判而不是分开查，
     * 是因为三种非法在契约里同码同字段（S6.3 用 400 而非 404，正是为了不说出
     * "这个评论 id 存在但不属于本帖"）。
     */
    @Query("select c from CommentEntity c where c.id = :id and c.deletedAt is null and c.postId = :postId")
    List<CommentEntity> findActiveTarget(@Param("id") String id, @Param("postId") String postId);
}
