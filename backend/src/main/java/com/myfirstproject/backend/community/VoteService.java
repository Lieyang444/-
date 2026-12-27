package com.myfirstproject.backend.community;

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
 * community spec R9：一人一票、赞踩互斥、可撤回。这个类里没有"先查你有没有投过"——
 * 那条路在并发下必然长出第二行（design D3）。所有裁决交给复合 PK：写是一次 upsert，
 * 撤回是一次 DELETE，两者都<b>幂等</b>，所以重试、双击、前端补发都不需要额外协议。
 */
@Service
public class VoteService {

    private final VoteRepository votes;
    private final PostAccessGate posts;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public VoteService(VoteRepository votes, PostAccessGate posts, JdbcTemplate jdbc,
                       NotificationService notifications) {
        this.votes = votes;
        this.posts = posts;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** R9.1/R9.2：投与改是同一条语句——首次插行，再投覆盖同行 value，createdAt 保持首次时刻。 */
    @Transactional
    public EngagementResponse.VoteData vote(String userId, String postId, JsonNode body) {
        posts.requireReadable(postId);
        String value = requireValue(body);
        votes.upsert(userId, postId, value, Instant.now());
        String author = jdbc.queryForObject("SELECT userId FROM posts WHERE id = ?", String.class, postId);
        notifications.emit(author, userId, "POST_VOTE", "post", postId);
        return new EngagementResponse.VoteData(value);
    }

    /** R9.3 撤回：删 0 行也成功——"没有票"不是错误，是这件事的初始状态。 */
    @Transactional
    public void withdraw(String userId, String postId) {
        posts.requireReadable(postId);
        votes.withdraw(userId, postId);
    }

    /** R10 "我的状态"：没投过就是 null（不是 404，也不是 0）。 */
    @Transactional(readOnly = true)
    public String myVote(String userId, String postId) {
        return votes.findByUserIdAndPostId(userId, postId).map(PostVoteEntity::getValue).orElse(null);
    }

    /** 详情聚合（home R5 的 upCount/downCount）：缺席的态补 0，绝不让前端拿到 undefined。 */
    @Transactional(readOnly = true)
    public Counts counts(String postId) {
        long up = 0;
        long down = 0;
        for (VoteRepository.VoteTally row : votes.tally(postId)) {
            if (VoteRepository.VALUE_UP.equals(row.getValue())) {
                up = row.getCnt();
            } else if ("down".equals(row.getValue())) {
                down = row.getCnt();
            }
        }
        return new Counts(up, down);
    }

    /** 详情聚合的三段计数载体（home R5 改，tasks 4.2）。 */
    public record Counts(long upCount, long downCount) {
    }

    /**
     * 取值只认 {@code "up"}/{@code "down"}：非串、null、大小写不符一律 400 字段级。
     * 不做大小写归一——列本身是 ENUM，静默改写会让"我发的 down 变成了 down"这种
     * 猜测替调用方做主，而调用方其实只需要一个明确的 400。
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
