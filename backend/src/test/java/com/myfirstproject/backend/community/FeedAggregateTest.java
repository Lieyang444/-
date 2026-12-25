package com.myfirstproject.backend.community;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-post-list-stats-pagination tasks 2.3/2.4：三张参与面表的<b>按帖批量聚合</b>。
 *
 * <p>这一层存在的唯一理由是 S12.9：一页 100 条若逐帖调详情用的单帖聚合，就是 300 枪 SQL，
 * 会把 120/min 的公开读桶当场打穿。批量版把等号换成 {@code IN} 后必须回答两个问题，
 * 本文件就是钉这两个问题的：
 * <ol>
 *   <li><b>口径不漂</b>——列表说 3 条评论、详情说 2 条，是只能靠对账发现的 bug。故每个用例都把
 *       批量结果与单帖读面（{@link CommentService#countTopLevel} / {@link VoteService#counts}）
 *       放在一起断言，而不是各写一份"我以为的口径"。</li>
 *   <li><b>无记录即缺席</b>——没票/没收藏/没评论的 postId 在返回 map 里<b>没有这个键</b>，
 *       补 0 是服务层的事（{@code getOrDefault}）。聚合行里长出不了 0，若在 SQL 里造 0
 *       就得给三张表各补一份"本页 id 全集"的行生成，那是三份 LEFT JOIN 的复杂度换一个 map.get。</li>
 * </ol>
 */
class FeedAggregateTest extends AbstractIntegrationTest {

    @Autowired
    private CommentRepository commentRepo;

    @Autowired
    private VoteRepository voteRepo;

    @Autowired
    private FavoriteRepository favoriteRepo;

    @Autowired
    private CommentService commentService;

    @Autowired
    private VoteService voteService;

    private int seq;

    private String user() throws Exception {
        seq++;
        var r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"agg-" + seq + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("user").path("id").asString();
    }

    private String post() {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', 'open', 0, ?, ?, ?)", id, now, now, now);
        return id;
    }

    private void comment(String postId, String userId, String parentId, boolean deleted) {
        jdbc.update("INSERT INTO comments (id, postId, userId, parentCommentId, bodyMd, createdAt, updatedAt,"
                + " deletedAt) VALUES (?, ?, ?, ?, 'b', ?, ?, ?)",
                UUID.randomUUID().toString(), postId, userId, parentId,
                Instant.now(), Instant.now(), deleted ? Instant.now() : null);
    }

    private void vote(String postId, String userId, String value) {
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, ?, ?)",
                userId, postId, value, Instant.now());
    }

    private void favorite(String postId, String userId) {
        jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt) VALUES (?, ?, ?)",
                userId, postId, Instant.now());
    }

    private static Collection<String> ids(String... values) {
        Set<String> set = new LinkedHashSet<>();
        for (String v : values) {
            set.add(v);
        }
        return set;
    }

    @Test
    @DisplayName("评论批量聚合：只数顶层未删（回复与软删不入），且与单帖口径逐字相等")
    void commentsCountTopLevelOnly() throws Exception {
        String a = post();
        String b = post();
        String c = post();   // 一条评论都没有
        String u1 = user();
        String u2 = user();

        comment(a, u1, null, false);
        comment(a, u2, null, false);
        String topLevel = jdbc.queryForObject(
                "SELECT id FROM comments WHERE postId = ? AND parentCommentId IS NULL AND deletedAt IS NULL"
                        + " ORDER BY createdAt LIMIT 1",
                String.class, a);
        comment(a, u1, topLevel, false);        // 回复：不计入顶层评论数
        comment(a, u2, null, true);             // 软删：不计入
        comment(b, u1, null, false);

        Map<String, Long> counts = commentRepo.countTopLevelByPostIds(ids(a, b, c));

        assertThat(counts).containsEntry(a, 2L).containsEntry(b, 1L);
        assertThat(counts).doesNotContainKey(c);
        // 口径钉子：批量与单帖是同一个数，否则列表与详情迟早互相打脸
        assertThat(counts.get(a)).isEqualTo(commentService.countTopLevel(a));
        assertThat(counts.get(b)).isEqualTo(commentService.countTopLevel(b));
        assertThat(commentService.countTopLevel(c)).isZero();
    }

    @Test
    @DisplayName("投票批量聚合：只数 up（down 不入），无 up 的帖在 map 里缺席而非 0")
    void votesCountUpOnly() throws Exception {
        String a = post();
        String b = post();
        String c = post();
        String u1 = user();
        String u2 = user();
        String u3 = user();

        vote(a, u1, "up");
        vote(a, u2, "up");
        vote(a, u3, "down");
        vote(b, u1, "down");   // 只有踩：up 侧应当缺席

        Map<String, Long> up = voteRepo.upCountByPostIds(ids(a, b, c));

        assertThat(up).containsExactlyInAnyOrderEntriesOf(Map.of(a, 2L));
        // 口径钉子：详情的 upCount 与列表的 upCount 同源同值
        assertThat(up.get(a)).isEqualTo(voteService.counts(a).upCount());
        assertThat(voteService.counts(a).downCount()).isEqualTo(1L);
        assertThat(voteService.counts(b).upCount()).isZero();
    }

    @Test
    @DisplayName("收藏批量聚合：按帖数全部收藏人，无收藏的帖在 map 里缺席")
    void favoritesCountAllUsersPerPost() throws Exception {
        String a = post();
        String b = post();
        String u1 = user();
        String u2 = user();

        favorite(a, u1);
        favorite(a, u2);
        favorite(b, u1);

        Map<String, Long> fav = favoriteRepo.countByPostIds(ids(a, b));

        assertThat(fav).containsExactlyInAnyOrderEntriesOf(Map.of(a, 2L, b, 1L));
    }

    @Test
    @DisplayName("空 id 集合返回空 map：不给 MySQL 递一句 IN () 的语法错")
    void emptyIdSetShortCircuits() {
        assertThat(commentRepo.countTopLevelByPostIds(ids())).isEmpty();
        assertThat(voteRepo.upCountByPostIds(ids())).isEmpty();
        assertThat(favoriteRepo.countByPostIds(ids())).isEmpty();
        assertThat(commentRepo.countTopLevelByPostIds(List.of())).isEmpty();    }
}
