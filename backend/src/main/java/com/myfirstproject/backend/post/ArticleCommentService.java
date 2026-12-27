package com.myfirstproject.backend.post;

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
import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * spec R2/R3/R4：文章评论的写、读、软删。三条判据决定本类的形状（逐条照搬
 * {@code community/CommentService}，本期不新造语义）——
 * ① 文章门在一切之前（三态同形 404，先于校验，否则 draft 的存在性会从 400 的文案差里漏出来）；
 * ② 回复目标非法走 400 字段级而非 404（用 404 会说出"这个评论 id 存在但不属于本文"）；
 * ③ 软删只让被删者自己从读侧消失，不牵连它的回复（回复面是那些回复唯一的入口）。
 */
@Service
public class ArticleCommentService {

    /** 业务上限按<b>码点</b>计（不是 char 数）：一个 emoji 代理对算一个字，与用户看到的字数一致。 */
    static final int MAX_CONTENT_CODEPOINTS = 2000;

    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static final Sort THREAD_ORDER = Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));

    private final ArticleCommentRepository comments;
    private final ArticleAccessGate articles;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public ArticleCommentService(ArticleCommentRepository comments, ArticleAccessGate articles,
                                 JdbcTemplate jdbc, NotificationService notifications) {
        this.comments = comments;
        this.articles = articles;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /** R2 发布/回复：content trim 后 1–2000 码点；parentCommentId 缺省即顶层，articleId 只由路径裁定。 */
    @Transactional
    public ArticleCommentResponse.Data create(String userId, String articleId, JsonNode body) {
        articles.requireReadable(articleId);
        List<FieldError> errors = new ArrayList<>();
        String content = requireContent(body, errors);
        String parentId = optionalParent(body, articleId, errors);
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.", errors);
        }
        ArticleCommentEntity entity = new ArticleCommentEntity();
        entity.setId(Uuid7.next());
        entity.setArticleId(articleId);
        entity.setUserId(userId);
        entity.setContent(content);
        entity.setParentCommentId(parentId);
        ArticleCommentResponse.Data data = toData(comments.save(entity));
        String recipient = parentId != null
                ? jdbc.queryForObject("SELECT userId FROM article_comments WHERE id = ?", String.class, parentId)
                : jdbc.queryForObject("SELECT authorId FROM articles WHERE id = ?", String.class, articleId);
        notifications.emit(recipient, userId, "ARTICLE_COMMENT", "article", articleId);
        return data;
    }

    /** R3 顶层分页：只出 parentCommentId IS NULL 且未软删的行（回复走独立读面）。 */
    @Transactional(readOnly = true)
    public ArticleCommentResponse.Page listTopLevel(String articleId, String pageRaw, String sizeRaw) {
        articles.requireReadable(articleId);
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        var result = comments.findByArticleIdAndParentCommentIdIsNullAndDeletedAtIsNull(
                articleId, PageRequest.of(window.page() - 1, window.size(), THREAD_ORDER));
        return page(result.getContent(), result.getTotalElements(), window);
    }

    /**
     * R3 回复分页。先钉父评论存在性（S3.4：不存在/非法形状 → 404 COMMENT_NOT_FOUND），
     * 但<b>不</b>校验父体是否被软删，也不重走文章门：
     * 父体删了它的回复仍在，而这是唯一还能读到那些回复的入口，在这里加门等于把回复一起销毁。
     */
    @Transactional(readOnly = true)
    public ArticleCommentResponse.Page listReplies(String parentId, String pageRaw, String sizeRaw) {
        if (!ArticleAccessGate.isUuidShape(parentId) || !comments.existsById(parentId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comment not found.");
        }
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        var result = comments.findByParentCommentIdAndDeletedAtIsNull(
                parentId, PageRequest.of(window.page() - 1, window.size(), THREAD_ORDER));
        return page(result.getContent(), result.getTotalElements(), window);
    }

    /** R4 软删：作者本人；置 deletedAt 而非 DELETE 行（审计面留在表里），重复删与不存在同码。 */
    @Transactional
    public void softDelete(String userId, String id) {
        ArticleCommentEntity entity = ArticleAccessGate.isUuidShape(id)
                ? comments.findById(id).orElse(null) : null;
        if (entity == null || entity.getDeletedAt() != null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "Comment not found.");
        }
        if (!entity.getUserId().equals(userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only delete your own comments.");
        }
        entity.setDeletedAt(Instant.now());
    }

    private static ArticleCommentResponse.Page page(List<ArticleCommentEntity> rows, long total,
            Paging.Window window) {
        return new ArticleCommentResponse.Page(new PageResult<>(
                rows.stream().map(ArticleCommentService::toData).toList(), total, window.page(), window.size()));
    }

    private static ArticleCommentResponse.Data toData(ArticleCommentEntity entity) {
        return new ArticleCommentResponse.Data(entity.getId(), entity.getArticleId(),
                entity.getParentCommentId(), entity.getContent(), entity.getUserId(),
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
     * 回复目标：不存在 / 已软删 / 跨文章三种非法<b>同码同字段</b>（S2.3 刻意不用 404），
     * 所以一次查、一个判据：查不到就是非法。
     */
    private String optionalParent(JsonNode body, String articleId, List<FieldError> errors) {
        JsonNode node = body.path("parentCommentId");
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            errors.add(new FieldError("parentCommentId", "Must be a comment id."));
            return null;
        }
        String parentId = node.asString();
        if (comments.findActiveTarget(parentId, articleId).isEmpty()) {
            errors.add(new FieldError("parentCommentId", "No such comment in this article."));
            return null;
        }
        return parentId;
    }
}
