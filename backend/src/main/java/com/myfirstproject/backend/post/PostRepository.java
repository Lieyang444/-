package com.myfirstproject.backend.post;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 三层架构·持久层：查询全部经 service；排序（createdAt desc, id desc）由 Pageable 给出，命中 idx_status_created。 */
public interface PostRepository extends JpaRepository<PostEntity, String> {

    Page<PostEntity> findByStatus(PostStatus status, Pageable pageable);

    /**
     * 赞的取值字面量：SQL 谓词与服务层共用这一个常量（判例 {@code community/VoteRepository#VALUE_UP}）。
     * 踩数不外露（spec R7），故没有任何一处把 {@code 'down'} 数给读面。
     */
    String VALUE_UP = "up";

    /**
     * spec R7 三条批量聚合（列表页禁 N+1）：一页一次 {@code IN (:articleIds) GROUP BY articleId}。
     *
     * <p><b>三条 SQL 的谓词就是口径本身</b>，单篇详情也走它们（传一个 id 的集合）——两个数
     * 对不上只能由"两份 WHERE 的存在"诞生，所以这里刻意不给详情另写标量版。评论数只数
     * 顶层未删（{@code parentCommentId IS NULL AND deletedAt IS NULL}），与 R3 顶层列表逐条件同谓词；
     * 收藏数是全量行数。无明细的文章<b>不出行</b>，补 0 由 {@link ArticleCount#orZero} 负责。
     */
    @Query(value = "SELECT articleId AS articleId, COUNT(*) AS cnt FROM article_comments"
            + " WHERE articleId IN (:articleIds) AND parentCommentId IS NULL AND deletedAt IS NULL"
            + " GROUP BY articleId", nativeQuery = true)
    List<ArticleCount> selectTopLevelCommentCounts(@Param("articleIds") Collection<String> articleIds);

    @Query(value = "SELECT articleId AS articleId, COUNT(*) AS cnt FROM article_votes"
            + " WHERE articleId IN (:articleIds) AND value = '" + VALUE_UP + "' GROUP BY articleId",
            nativeQuery = true)
    List<ArticleCount> selectUpCounts(@Param("articleIds") Collection<String> articleIds);

    @Query(value = "SELECT articleId AS articleId, COUNT(*) AS cnt FROM article_favorites"
            + " WHERE articleId IN (:articleIds) GROUP BY articleId", nativeQuery = true)
    List<ArticleCount> selectFavoriteCounts(@Param("articleIds") Collection<String> articleIds);

    /**
     * 空 id 集合直接给空 map：{@code IN ()} 是 MySQL 语法错误，而"本页没有文章""这篇没参与面"
     * 都是合法状态（spec S7.4；判例 {@code community/FeedAggregateTest#emptyIdSetShortCircuits}）。
     */
    default Map<String, Long> commentCounts(Collection<String> articleIds) {
        return articleIds.isEmpty() ? Map.of() : ArticleCount.asMap(selectTopLevelCommentCounts(articleIds));
    }

    default Map<String, Long> upCounts(Collection<String> articleIds) {
        return articleIds.isEmpty() ? Map.of() : ArticleCount.asMap(selectUpCounts(articleIds));
    }

    default Map<String, Long> favoriteCounts(Collection<String> articleIds) {
        return articleIds.isEmpty() ? Map.of() : ArticleCount.asMap(selectFavoriteCounts(articleIds));
    }
}
