package com.myfirstproject.backend.post;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * spec R5 的写面只有一条原生 upsert——这不是偷懒，而是"一人一票"唯一的正确写法：
 * {@code INSERT ... ON DUPLICATE KEY UPDATE} 在<b>同一语句</b>里由主键裁决插还是改，
 * 所以"先查再写"那种两个并发都查到"没投过"、于是长出两行的窗口根本不存在。
 *
 * <p>本仓储<b>不做计数</b>：{@code upCount} 的聚合只在 {@link PostRepository#upCounts} 一处
 * （{@code ArticleCommentRepository} 同规矩）。两处定义同一个数，就迟早会有列表和详情不一致。
 */
public interface ArticleVoteRepository extends JpaRepository<ArticleVoteEntity, UserArticleId> {

    /** 改票只覆盖 value：createdAt 是首次投票时刻，不随改票刷新（V20 列注释）。 */
    @Modifying
    @Query(value = "INSERT INTO article_votes (userId, articleId, value, createdAt)"
            + " VALUES (:userId, :articleId, :value, :createdAt)"
            + " ON DUPLICATE KEY UPDATE value = VALUES(value)", nativeQuery = true)
    int upsert(@Param("userId") String userId, @Param("articleId") String articleId,
               @Param("value") String value, @Param("createdAt") Instant createdAt);

    /** 撤回：删 0 行也不报错——幂等性由"这条 DELETE 无所谓命中"表达，而不是由 affected rows 表达。 */
    @Modifying
    @Query(value = "DELETE FROM article_votes WHERE userId = :userId AND articleId = :articleId",
            nativeQuery = true)
    int withdraw(@Param("userId") String userId, @Param("articleId") String articleId);

    /** engagement 端点的 myVote 判据（单点主键查，不拉列表）。 */
    Optional<ArticleVoteEntity> findByUserIdAndArticleId(String userId, String articleId);
}
