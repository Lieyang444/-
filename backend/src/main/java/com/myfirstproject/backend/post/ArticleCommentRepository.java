package com.myfirstproject.backend.post;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * spec R3 的两条读面写成对称形状：顶层是 {@code parentCommentId IS NULL}，回复是
 * {@code parentCommentId = :parentId}，其余（排除软删、排序、分页）共用同一口径。
 * 排序键 {@code createdAt ASC, id ASC}：DATETIME(3) 同毫秒写入是真会发生的，无第二键时分页会漂
 * （id 是 UUIDv7，时间有序，天然是同刻决胜位）。
 *
 * <p><b>本仓储不管计数</b>：R7 的三个计数只在 {@link PostRepository} 里有一条 SQL 的定义，
 * 这里若再写一份 COUNT，就长出"列表与详情的评论数各说一套"的第二个事实源（判例
 * {@code community/CommentRepository#TOP_LEVEL_FILTER} 的全部理由就是消灭那种并存）。
 */
public interface ArticleCommentRepository extends JpaRepository<ArticleCommentEntity, String> {

    Page<ArticleCommentEntity> findByArticleIdAndParentCommentIdIsNullAndDeletedAtIsNull(
            String articleId, Pageable pageable);

    Page<ArticleCommentEntity> findByParentCommentIdAndDeletedAtIsNull(
            String parentCommentId, Pageable pageable);

    /**
     * spec S2.3 回复目标合法性：必须"存在、未软删、属于同一篇文章"。三条一起判而不是分开查，
     * 是因为三种非法在契约里同码同字段（400 字段级而非 404，正是为了不说出
     * "这条评论存在但不属于本文"）。
     */
    @Query("select c from ArticleCommentEntity c"
            + " where c.id = :id and c.deletedAt is null and c.articleId = :articleId")
    List<ArticleCommentEntity> findActiveTarget(@Param("id") String id, @Param("articleId") String articleId);
}
