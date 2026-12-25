package com.myfirstproject.backend.community;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * R9 的写面只有一条原生 upsert——这不是偷懒，而是"一人一票"唯一的正确写法（design D3）：
 * {@code INSERT ... ON DUPLICATE KEY UPDATE} 在<b>同一语句</b>里由主键裁决插还是改，
 * 所以"先查再写"那种两个并发都查到"没投过"、于是长出两行的窗口根本不存在。
 * 计数走 {@code GROUP BY value}（走 idx_vote_post），不落 posts 计数列——
 * 明细即事实源，也就没有"计数列与明细不一致"这类只能靠对账发现的问题。
 */
public interface VoteRepository extends JpaRepository<PostVoteEntity, UserPostId> {

    /** 改票只覆盖 value：createdAt 是首次投票时刻，不随改票刷新。 */
    @Modifying
    @Query(value = "INSERT INTO post_votes (userId, postId, value, createdAt)"
            + " VALUES (:userId, :postId, :value, :createdAt)"
            + " ON DUPLICATE KEY UPDATE value = VALUES(value)", nativeQuery = true)
    int upsert(@Param("userId") String userId, @Param("postId") String postId,
               @Param("value") String value, @Param("createdAt") Instant createdAt);

    @Modifying
    @Query(value = "DELETE FROM post_votes WHERE userId = :userId AND postId = :postId", nativeQuery = true)
    int withdraw(@Param("userId") String userId, @Param("postId") String postId);

    Optional<PostVoteEntity> findByUserIdAndPostId(String userId, String postId);

    /** 详情聚合（home R5 的 upCount/downCount）：一次查询拿两态，缺席的态由服务层补 0。 */
    @Query(value = "SELECT value AS value, COUNT(*) AS cnt FROM post_votes"
            + " WHERE postId = :postId GROUP BY value", nativeQuery = true)
    List<VoteTally> tally(@Param("postId") String postId);

    interface VoteTally {
        String getValue();

        long getCnt();
    }
}
