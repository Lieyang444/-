package com.myfirstproject.backend.community;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

    /**
     * 赞的取值字面量：SQL 谓词（{@link #selectUpCounts}）与服务层分组（{@link VoteService#counts}）
     * 共用这一个常量，改列的 ENUM 定义时至少有一个人多的地方要一起改。
     */
    String VALUE_UP = "up";

    /** 详情聚合（home R5 的 upCount/downCount）：一次查询拿两态，缺席的态由服务层补 0。 */
    @Query(value = "SELECT value AS value, COUNT(*) AS cnt FROM post_votes"
            + " WHERE postId = :postId GROUP BY value", nativeQuery = true)
    List<VoteTally> tally(@Param("postId") String postId);

    /**
     * 按帖批量聚合点赞数（列表 R12 / S12.9）：一页一次；无 up 票的 postId <b>不出行</b>。
     *
     * <p>它与 {@link #tally} 是两条 SQL 而不是一条，理由不在性能而在<b>需求形状不同</b>：
     * 详情要 up 与 down 两个数（{@code GROUP BY value}），列表只要 up（踩数不外露）。
     * 用一条"分组含 value 的批量版"服务两边，就得在应用层丢掉一半行——省下的是一条 SQL 定义，
     * 换来的是每个调用方都要记得过滤。两条的口径一致性由 {@code FeedAggregateTest} 拿
     * 同一批数据断言"批量 up 数 == 详情 upCount"钉住，而不是靠注释里的一句"记得同步改"。
     */
    @Query(value = "SELECT postId AS postId, COUNT(*) AS cnt FROM post_votes"
            + " WHERE postId IN (:postIds) AND value = '" + VALUE_UP + "' GROUP BY postId", nativeQuery = true)
    List<PostCount> selectUpCounts(@Param("postIds") Collection<String> postIds);

    /** 空集合直接给空 map：{@code IN ()} 是 MySQL 语法错误，而"本页没有帖"是合法状态。 */
    default Map<String, Long> upCountByPostIds(Collection<String> postIds) {
        return postIds.isEmpty() ? Map.of() : PostCount.asMap(selectUpCounts(postIds));
    }

    interface VoteTally {
        String getValue();

        long getCnt();
    }
}
