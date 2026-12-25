package com.myfirstproject.backend.community;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * R10 的收藏写面同样是"复合 PK 裁决"（design D3/D11）：收藏没有值，所以 upsert 的
 * UPDATE 侧写成 {@code createdAt = createdAt}——一个<b>刻意的空操作</b>，撞键即整条语句
 * 什么都不改。这保证了"重复收藏长不出第二行"这件事由数据库保证，而不是由"先查后写"保证。
 *
 * <p><b>但别拿这条语句的 affected-rows 当"是不是首次"的判据</b>：Connector/J 默认带
 * {@code CLIENT_FOUND_ROWS}（{@code useAffectedRows=false}），MySQL 因而在驱动侧报的是
 * <b>匹配行数</b>而非变化行数，插入与空操作撞键都返回 1——照"1=插入、0=重复"去分 201/200
 * 会永远得到 201（实现期实测，见 design.md D3 补注）。首次与否由 {@link #existsByUserIdAndPostId}
 * 的预读给出；即使两个并发首次都读到"没有"，本语句也只会留下一行，状态码最坏是都报 201。
 *
 * <p>不用 {@code INSERT IGNORE}：它把<b>外键违例</b>一并降级成 warning 并返回 0 行，
 * 等于用"表里少了一行"换掉一次本该暴露的 500。
 */
public interface FavoriteRepository extends JpaRepository<PostFavoriteEntity, UserPostId> {

    /** @return 1=本次真的长出新一行；0=这人早就收着了。 */
    @Modifying
    @Query(value = "INSERT INTO post_favorites (userId, postId, createdAt)"
            + " VALUES (:userId, :postId, :createdAt)"
            + " ON DUPLICATE KEY UPDATE createdAt = createdAt", nativeQuery = true)
    int favorIfAbsent(@Param("userId") String userId, @Param("postId") String postId,
                      @Param("createdAt") Instant createdAt);

    /** 取消收藏：删不到行也返回 0 而不报错——撤回的幂等性由 affected-rows 表达（S10.2）。 */
    @Modifying
    @Query(value = "DELETE FROM post_favorites WHERE userId = :userId AND postId = :postId", nativeQuery = true)
    int unfavorite(@Param("userId") String userId, @Param("postId") String postId);

    /** engagement 端点的 favorited 判据（单点主键查，不拉列表）。 */
    boolean existsByUserIdAndPostId(String userId, String postId);

    /**
     * 按帖批量聚合收藏数（列表 R12 / S12.9）：数的是<b>这个帖被多少人收藏</b>，与
     * {@link #existsByUserIdAndPostId} 的"我收没收藏"是两个问题，别复用。
     * 无收藏的 postId 不出行（{@link PostCount#orZero} 补 0）。走 fk_fav_post 自建索引。
     */
    @Query(value = "SELECT postId AS postId, COUNT(*) AS cnt FROM post_favorites"
            + " WHERE postId IN (:postIds) GROUP BY postId", nativeQuery = true)
    List<PostCount> selectCounts(@Param("postIds") Collection<String> postIds);

    /** 空集合直接给空 map：{@code IN ()} 是 MySQL 语法错误，而"本页没有帖"是合法状态。 */
    default Map<String, Long> countByPostIds(Collection<String> postIds) {
        return postIds.isEmpty() ? Map.of() : PostCount.asMap(selectCounts(postIds));
    }
}
