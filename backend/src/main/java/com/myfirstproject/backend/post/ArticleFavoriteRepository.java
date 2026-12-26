package com.myfirstproject.backend.post;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * spec R6 的收藏写面同样是"复合 PK 裁决"：收藏没有值，所以 upsert 的 UPDATE 侧写成
 * {@code createdAt = createdAt}——一个<b>刻意的空操作</b>，撞键即整条语句什么都不改。
 * "重复收藏长不出第二行"因此由数据库保证，而不是由"先查后写"保证。
 *
 * <p><b>别拿这条语句的 affected-rows 当"是不是首次"的判据</b>：Connector/J 默认带
 * {@code CLIENT_FOUND_ROWS}（{@code useAffectedRows=false}），驱动侧报的是<b>匹配行数</b>
 * 而非变化行数，插入与空操作撞键都返回 1——照"1=插入、0=重复"分 201/200 会永远得到 201
 * （community 实现期实测，判例见 {@code community/FavoriteRepository} 类注）。首次与否由
 * {@link #existsByUserIdAndArticleId} 的预读给出；即使两个并发首次都读到"没有"，本语句也只
 * 会留下一行，状态码最坏是都报 201。
 *
 * <p>不用 {@code INSERT IGNORE}：它把<b>外键违例</b>一并降级成 warning 并返回 0 行，
 * 等于用"表里少了一行"换掉一次本该暴露的 500。
 */
public interface ArticleFavoriteRepository extends JpaRepository<ArticleFavoriteEntity, UserArticleId> {

    @Modifying
    @Query(value = "INSERT INTO article_favorites (userId, articleId, createdAt)"
            + " VALUES (:userId, :articleId, :createdAt)"
            + " ON DUPLICATE KEY UPDATE createdAt = createdAt", nativeQuery = true)
    int favorIfAbsent(@Param("userId") String userId, @Param("articleId") String articleId,
                      @Param("createdAt") Instant createdAt);

    /** 取消收藏：删不到行也返回 0 而不报错（撤回幂等，spec S6.2）。 */
    @Modifying
    @Query(value = "DELETE FROM article_favorites WHERE userId = :userId AND articleId = :articleId",
            nativeQuery = true)
    int unfavorite(@Param("userId") String userId, @Param("articleId") String articleId);

    /** engagement 端点的 favorited 判据，与"被多少人收藏"（{@link PostRepository#favoriteCounts}）是两个问题。 */
    boolean existsByUserIdAndArticleId(String userId, String articleId);
}
