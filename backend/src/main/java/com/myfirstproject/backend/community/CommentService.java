package com.myfirstproject.backend.community;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.common.Uuid7;
import com.myfirstproject.backend.post.PageResult;
import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * community spec R6–R8：评论的写、读、软删。三处判据决定了这个类的形状——
 * ① 帖子门在一切之前（D7，三态同形 404）；② 回复目标非法走 400 字段级而非 404
 * （D8，用 404 会把"这个评论 id 存在但不属于本帖"说出来）；③ 软删只让被删者自己从
 * 读侧消失，不牵连它的回复（D6）。
 */
@Service
public class CommentService {

    /** 业务上限按<b>码点</b>计（不是 char 数）：一个 emoji 代理对算一个字，与用户看到的字数一致。 */
    static final int MAX_CONTENT_CODEPOINTS = 2000;

    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static final Sort THREAD_ORDER = Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));

    private final CommentRepository comments;
    private final PostAccessGate posts;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public CommentService(CommentRepository comments, PostAccessGate posts, JdbcTemplate jdbc,
                          NotificationService notifications) {
        this.comments = comments;
        this.posts = posts;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** R6 发布/回复：content trim 后 1–2000 码点；parentCommentId 缺省即顶层，postId 只由路径裁定。 */
    @Transactional
    public CommentResponse.Data create(String userId, String postId, JsonNode body) {
        posts.requireReadable(postId);
        List<FieldError> errors = new ArrayList<>();
        String content = requireContent(body, errors);
        String parentId = optionalParent(body, postId, errors);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errors);
        }
        CommentEntity entity = new CommentEntity();
        entity.setId(Uuid7.next());
        entity.setPostId(postId);
        entity.setUserId(userId);
        entity.setContent(content);
        entity.setParentCommentId(parentId);
        CommentResponse.Data data = toData(comments.save(entity));
        String recipient = parentId != null
                ? jdbc.queryForObject("SELECT userId FROM comments WHERE id = ?", String.class, parentId)
                : jdbc.queryForObject("SELECT userId FROM posts WHERE id = ?", String.class, postId);
        notifications.emit(recipient, userId, "POST_COMMENT", "post", postId);
        return data;
    }

    /** R7 顶层分页：只出 parentCommentId IS NULL 且未软删的行（回复走独立读面）。 */
    @Transactional(readOnly = true)
    public CommentResponse.Page listTopLevel(String postId, String pageRaw, String sizeRaw) {
        posts.requireReadable(postId);
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        var result = comments.findByPostIdAndParentCommentIdIsNullAndDeletedAtIsNull(
                postId, PageRequest.of(window.page() - 1, window.size(), THREAD_ORDER));
        return new CommentResponse.Page(new PageResult<>(result.getContent().stream().map(CommentService::toData)
                .toList(), result.getTotalElements(), window.page(), window.size()));
    }

    /**
     * R7 回复分页。先钉父评论存在性（L-5，与 articles R3 同口径：不存在/非法形状 ⇒ 404 COMMENT_NOT_FOUND），
     * 但<b>不</b>校验父体自身是否被软删（S8.4）：父体删了，它的回复仍在，
     * 而且这是唯一还能读到那些回复的入口——在这里加门等于把回复一起销毁。
     */
    @Transactional(readOnly = true)
    public CommentResponse.Page listReplies(String parentId, String pageRaw, String sizeRaw) {
        if (!PostAccessGate.isUuidShape(parentId) || !comments.existsById(parentId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comment not found.");
        }
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        var result = comments.findByParentCommentIdAndDeletedAtIsNull(
                parentId, PageRequest.of(window.page() - 1, window.size(), THREAD_ORDER));
        return new CommentResponse.Page(new PageResult<>(result.getContent().stream().map(CommentService::toData)
                .toList(), result.getTotalElements(), window.page(), window.size()));
    }

    /** R8 软删：作者本人；置 deletedAt 而非 DELETE 行（审计面留在表里），重复删与不存在同码。 */
    @Transactional
    public void softDelete(String userId, String id) {
        CommentEntity entity = PostAccessGate.isUuidShape(id) ? comments.findById(id).orElse(null) : null;
        if (entity == null || entity.getDeletedAt() != null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comment not found.");
        }
        if (!entity.getUserId().equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only delete your own comments.");
        }
        entity.setDeletedAt(Instant.now());
    }

    /**
     * 详情聚合的 commentCount（home R5）：与 R7 顶层列表逐条件同口径，两个数才可对照。
     * 走批量聚合的 {@code IN (一个 id)} 而不是另写一条 COUNT——多一次集合包装，少一份 WHERE，
     * 而"列表与详情的评论数不一致"这类 bug 恰恰只能由两份定义的存在而诞生。
     */
    @Transactional(readOnly = true)
    public long countTopLevel(String postId) {
        return PostCount.orZero(comments.countTopLevelByPostIds(List.of(postId)), postId);
    }

    private static CommentResponse.Data toData(CommentEntity entity) {
        return new CommentResponse.Data(entity.getId(), entity.getPostId(), entity.getParentCommentId(),
                entity.getContent(), entity.getUserId(),
                ISO_MILLIS.format(entity.getCreatedAt()), ISO_MILLIS.format(entity.getUpdatedAt()));
    }

    private static String requireContent(JsonNode body, List<FieldError> errors) {
        JsonNode node = body.path("content");
        if (node.isMissingNode() || node.isNull() || !node.isString()) {
            errors.add(new FieldError("content", "This field is required."));
            return null;
        }
        String value = node.asString().trim();
        if (value.isEmpty()) {
            errors.add(new FieldError("content", "This field cannot be empty."));
            return null;
        }
        if (value.codePointCount(0, value.length()) > MAX_CONTENT_CODEPOINTS) {
            errors.add(new FieldError("content", "Must be at most " + MAX_CONTENT_CODEPOINTS + " characters."));
            return null;
        }
        return value;
    }

    /**
     * 回复目标：不存在 / 已软删 / 跨帖三种非法<b>同码同字段</b>（S6.3 刻意不用 404，
     * 免得说出"这个评论 id 存在但不属于本帖"），所以一次查、一个判据：查不到就是非法。
     */
    private String optionalParent(JsonNode body, String postId, List<FieldError> errors) {
        JsonNode node = body.path("parentCommentId");
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            errors.add(new FieldError("parentCommentId", "Must be a comment id."));
            return null;
        }
        String parentId = node.asString();
        if (comments.findActiveTarget(parentId, postId).isEmpty()) {
            errors.add(new FieldError("parentCommentId", "No such comment in this post."));
            return null;
        }
        return parentId;
    }
}
