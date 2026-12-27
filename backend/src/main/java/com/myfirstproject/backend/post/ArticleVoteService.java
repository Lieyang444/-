package com.myfirstproject.backend.post;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * spec R5：一人一票、赞踩互斥、可撤回。这个类里没有"先查你有没有投过"——那条路在并发下
 * 必然长出第二行。所有裁决交给复合 PK：写是一次 upsert，撤回是一次 DELETE，两者都<b>幂等</b>，
 * 所以重试、双击、前端补发都不需要额外协议。
 *
 * <p>门（{@link ArticleAccessGate}）排在取体校验之前：draft 文章的存在性绝不能从一次 400
 * 里漏出来（spec S5.4 与评论面 S2.5 同判例）。
 */
@Service
public class ArticleVoteService {

    private final ArticleVoteRepository votes;
    private final ArticleAccessGate articles;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public ArticleVoteService(ArticleVoteRepository votes, ArticleAccessGate articles, JdbcTemplate jdbc,
                              NotificationService notifications) {
        this.votes = votes;
        this.articles = articles;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** S5.1/S5.2：投与改是同一条语句——首次插行，再投覆盖同行 value，createdAt 保持首次时刻。 */
    @Transactional
    public ArticleEngagementResponse.VoteData vote(String userId, String articleId, JsonNode body) {
        articles.requireReadable(articleId);
        String value = requireValue(body);
        votes.upsert(userId, articleId, value, Instant.now());
        String author = jdbc.queryForObject("SELECT authorId FROM articles WHERE id = ?", String.class, articleId);
        notifications.emit(author, userId, "ARTICLE_VOTE", "article", articleId);
        return new ArticleEngagementResponse.VoteData(value);
    }

    /** S5.3 撤回：删 0 行也成功——"没有票"不是错误，是这件事的初始状态。 */
    @Transactional
    public void withdraw(String userId, String articleId) {
        articles.requireReadable(articleId);
        votes.withdraw(userId, articleId);
    }

    /** R6 的"我的状态"单点读：没投过就是 null（不是 404，也不是 0）。门由调用方裁。 */
    @Transactional(readOnly = true)
    public String myVote(String userId, String articleId) {
        return votes.findByUserIdAndArticleId(userId, articleId).map(ArticleVoteEntity::getValue).orElse(null);
    }

    /**
     * 取值只认 {@code "up"}/{@code "down"}：非串、null、大小写不符一律 400 字段级。
     * 不做大小写归一——列本身是 ENUM，静默改写等于替调用方做主，而它只需要一个明确的 400。
     */
    private static String requireValue(JsonNode body) {
        List<FieldError> errors = new ArrayList<>();
        JsonNode node = body.path("value");
        if (node.isMissingNode() || node.isNull() || !node.isString()) {
            errors.add(new FieldError("value", "Must be \"up\" or \"down\"."));
        } else if (!"up".equals(node.asString()) && !"down".equals(node.asString())) {
            errors.add(new FieldError("value", "Must be \"up\" or \"down\"."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errors);
        }
        return node.asString();
    }
}
