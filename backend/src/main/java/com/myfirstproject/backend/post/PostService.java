package com.myfirstproject.backend.post;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.IndexOutbox;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * spec R1–R3 业务层：公开读（仅 published）+ 分页、draft 与不存在同形 404（防探测，
 * 同 home S5.2 机理）、owner 归属门（403）、字段校验（VALIDATION_FAILED + fieldErrors，
 * 全局契约 MALFORMED/UNKNOWN_FIELD 已在 controller 解析层裁决）。
 */
@Service
public class PostService {

    static final int DEFAULT_PAGE = 1;
    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 50;

    private static final int MAX_TITLE_LENGTH = 200;   // 与 V12 列宽一致
    private static final int MAX_COVER_LENGTH = 500;
    private static final int MAX_TAGS = 20;
    private static final int MAX_TAG_LENGTH = 50;

    /** 架构 §3.1 ISO8601 毫秒 UTC（与 auth/home/guides 同一格式串）。 */
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final PostRepository repository;
    private final JdbcTemplate jdbc;
    private final IndexOutbox outbox;

    public PostService(PostRepository repository, JdbcTemplate jdbc, IndexOutbox outbox) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    /** R3 公开列表：仅 published；size 超上限钳制（不是报错），非法参数走 fieldErrors。 */
    @Transactional(readOnly = true)
    public PostListResponse listPublished(String pageRaw, String sizeRaw) {
        List<FieldError> errors = new ArrayList<>();
        int page = intParam(pageRaw, DEFAULT_PAGE, "page", errors);
        int size = intParam(sizeRaw, DEFAULT_PAGE_SIZE, "size", errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        size = Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(page - 1, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<PostEntity> result = repository.findByStatus(PostStatus.PUBLISHED, pageable);
        List<PostDTO> baseDtos = result.getContent().stream().map(this::toDto).toList();
        List<String> ids = baseDtos.stream().map(PostDTO::id).toList();
        // R7：本页一次批量聚合（三条 SQL，与详情同源同谓词），禁 N+1；空页由 repository 短路成空 map
        Map<String, Long> comments = repository.commentCounts(ids);
        Map<String, Long> ups = repository.upCounts(ids);
        Map<String, Long> favorites = repository.favoriteCounts(ids);
        List<PostReadDTO> list = baseDtos.stream()
                .map(dto -> PostReadDTO.of(dto, ArticleCount.orZero(comments, dto.id()),
                        ArticleCount.orZero(ups, dto.id()), ArticleCount.orZero(favorites, dto.id())))
                .toList();
        return new PostListResponse(new PageResult<>(list, result.getTotalElements(), page, size));
    }

    /** R3 公开详情：draft 与不存在响应字节同形——draft 存在性零泄露。 */
    @Transactional(readOnly = true)
    public PostReadDTO getPublished(String id) {
        PostEntity entity = repository.findById(id).orElse(null);
        if (entity == null || entity.getStatus() != PostStatus.PUBLISHED) {
            throw notFound();
        }
        PostDTO dto = toDto(entity);
        // 详情三计数走与列表同一批 SQL（单元素集合），不给"两份 WHERE 各说一套"留立足点（spec S7.3）
        List<String> one = List.of(id);
        return PostReadDTO.of(dto, ArticleCount.orZero(repository.commentCounts(one), id),
                ArticleCount.orZero(repository.upCounts(one), id),
                ArticleCount.orZero(repository.favoriteCounts(one), id));
    }

    /** R1 创建：id 服务层赋（UUIDv7），authorId=JWT sub（越权注入已被 controller 白名单挡），默认 draft。 */
    @Transactional
    public PostDTO create(String authorId, JsonNode body) {
        List<FieldError> errors = new ArrayList<>();
        String title = requireText(body, "title", MAX_TITLE_LENGTH, errors);
        String content = requireText(body, "content", 0, errors);
        String coverImage = optionalHttpsCover(body, errors);
        List<String> tags = optionalTags(body, errors);
        PostStatus status = optionalStatus(body, PostStatus.DRAFT, errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        PostEntity entity = new PostEntity();
        entity.setId(Uuid7.next());
        entity.setAuthorId(authorId);
        entity.setTitle(title);
        entity.setContent(content);
        entity.setCoverImage(coverImage);
        entity.setTags(tags);
        entity.setStatus(status);
        PostEntity saved = repository.save(entity);
        // S7.1/S7.7：只有 published 才产生 outbox 行——draft 存在性零泄漏不得被索引面旁路
        if (saved.getStatus() == PostStatus.PUBLISHED) {
            outbox.enqueue("article", saved.getId(), "UPSERT");
        }
        return toDto(saved);
    }

    /** R3 更新：PUT 只更新出现的字段；判定序 = 字段校验 → 404（不存在）→ 403（非 owner）。 */
    @Transactional
    public PostDTO update(String userId, String id, JsonNode body) {
        List<FieldError> errors = new ArrayList<>();
        if (!body.propertyNames().iterator().hasNext()) {
            errors.add(new FieldError("body", "Provide at least one field to update."));
        }
        String title = body.has("title") ? requireText(body, "title", MAX_TITLE_LENGTH, errors) : null;
        String content = body.has("content") ? requireText(body, "content", 0, errors) : null;
        String coverImage = optionalHttpsCover(body, errors);
        List<String> tags = optionalTags(body, errors);
        PostStatus status = optionalStatus(body, null, errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        PostEntity entity = repository.findById(id).orElseGet(() -> {
            throw notFound();
        });
        if (!entity.getAuthorId().equals(userId)) {
            throw forbidden();
        }
        PostStatus before = entity.getStatus();
        if (body.has("title")) {
            entity.setTitle(title);
        }
        if (body.has("content")) {
            entity.setContent(content);
        }
        if (body.has("coverImage")) {
            entity.setCoverImage(coverImage);
        }
        if (body.has("tags")) {
            entity.setTags(tags);
        }
        if (status != null) {
            entity.setStatus(status);
        }
        PostEntity saved = repository.save(entity);
        // S7.1/S7.7 进出 published 联动：进入或停留在 published ⇒ UPSERT（正文改动同口径）；
        // 退出 published（转 draft）⇒ DELETE，否则库里留下"已撤回但仍可被引用"的 chunk。
        if (saved.getStatus() == PostStatus.PUBLISHED) {
            outbox.enqueue("article", saved.getId(), "UPSERT");
        } else if (before == PostStatus.PUBLISHED) {
            outbox.enqueue("article", saved.getId(), "DELETE");
        }
        return toDto(saved);
    }

    /**
     * R3 删除：owner-only；成功由 controller 回 204 空体。
     * S1.7 连带清理：V20 三张明细表的外键全是 RESTRICT（全仓零 CASCADE 的既定口径），
     * 有明细的文章删不动，故同一 {@code @Transactional} 内先清干净再删文章（判例
     * {@code AdminContentService} 的 attraction_* 清理）。评论先删回复再删其余，两趟即可
     * 覆盖任意深度——第二趟只剩 parentCommentId IS NULL 的行，不再被自引用外键卡住，
     * 不依赖 InnoDB 对多行 DELETE 的行序（未定义，不能赌）。
     */
    @Transactional
    public void delete(String userId, String id) {
        PostEntity entity = repository.findById(id).orElseGet(() -> {
            throw notFound();
        });
        if (!entity.getAuthorId().equals(userId)) {
            throw forbidden();
        }
        jdbc.update("DELETE FROM article_favorites WHERE articleId = ?", id);
        jdbc.update("DELETE FROM article_votes WHERE articleId = ?", id);
        jdbc.update("DELETE FROM article_comments WHERE articleId = ? AND parentCommentId IS NOT NULL", id);
        jdbc.update("DELETE FROM article_comments WHERE articleId = ?", id);
        repository.delete(entity);
        // articles 是硬删表：不同事务入队就会在库里留下指向已消失文章的 chunk（S7.2 + design §5）
        outbox.enqueue("article", id, "DELETE");
    }

    private PostDTO toDto(PostEntity entity) {
        return new PostDTO(entity.getId(), entity.getAuthorId(), entity.getTitle(), entity.getContent(),
                entity.getCoverImage(), entity.getTags(), entity.getStatus().dbValue(),
                ISO_MILLIS.format(entity.getCreatedAt()), ISO_MILLIS.format(entity.getUpdatedAt()));
    }

    private static int intParam(String raw, int defaultValue, String field, List<FieldError> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                errors.add(new FieldError(field, "Must be 1 or greater."));
                return defaultValue;
            }
            return value;
        } catch (NumberFormatException e) {
            errors.add(new FieldError(field, "Must be an integer."));
            return defaultValue;
        }
    }

    /** 必填字符串（missing/非串/blank/超长都记 fieldErrors，保留原值不 trim——Markdown 尾换行有意义）。 */
    private static String requireText(JsonNode body, String field, int maxLength, List<FieldError> errors) {
        JsonNode node = body.path(field);
        if (node.isMissingNode() || node.isNull() || !node.isString()) {
            errors.add(new FieldError(field, "This field is required."));
            return null;
        }
        String value = node.asString();
        if (value.isBlank()) {
            errors.add(new FieldError(field, "This field cannot be empty."));
            return null;
        }
        if (maxLength > 0 && codePoints(value) > maxLength) {
            errors.add(new FieldError(field, "Must be at most " + maxLength + " characters."));
            return null;
        }
        return value;
    }

    /**
     * M-7（R8）封面 scheme 白名单：非空必须 {@code https://}，与 user avatar 同口径。
     * 挡住 {@code javascript:}/{@code data:} 被后续前端塞进 {@code <img src>} 或链接位；
     * 缺席/空串仍归 null（PUT 清空语义不变）。
     */
    private static String optionalHttpsCover(JsonNode body, List<FieldError> errors) {
        String cover = optionalText(body, "coverImage", MAX_COVER_LENGTH, errors);
        if (cover != null && !cover.startsWith("https://")) {
            errors.add(new FieldError("coverImage", "Cover image must start with https://."));
        }
        return cover;
    }

    /** L-3：MySQL utf8mb4 VARCHAR(n) 按码点计（emoji=1 而非 UTF-16 的 2），与全仓其余判据归一。 */
    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }

    /** 可空字符串：缺席/显式 null/空串都归 null（PUT 里即「清空该列」的语义）。 */
    private static String optionalText(JsonNode body, String field, int maxLength, List<FieldError> errors) {
        JsonNode node = body.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isString()) {
            errors.add(new FieldError(field, "Must be a string."));
            return null;
        }
        String value = node.asString();
        if (value.isBlank()) {
            return null;
        }
        if (maxLength > 0 && codePoints(value) > maxLength) {
            errors.add(new FieldError(field, "Must be at most " + maxLength + " characters."));
            return null;
        }
        return value;
    }

    private static List<String> optionalTags(JsonNode body, List<FieldError> errors) {
        JsonNode node = body.path("tags");
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isArray() || node.size() > MAX_TAGS) {
            errors.add(new FieldError("tags", "Must be an array of at most " + MAX_TAGS + " items."));
            return null;
        }
        List<String> tags = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isString() || item.asString().isBlank() || codePoints(item.asString()) > MAX_TAG_LENGTH) {
                errors.add(new FieldError("tags", "Each tag must be a non-empty string of at most "
                        + MAX_TAG_LENGTH + " characters."));
                return null;
            }
            tags.add(item.asString());
        }
        return tags;
    }

    /** 仅认 draft|published 两个线上值（枚举常量名一律拒收），非法值不回落。 */
    private static PostStatus optionalStatus(JsonNode body, PostStatus defaultValue, List<FieldError> errors) {
        JsonNode node = body.path("status");
        if (node.isMissingNode() || node.isNull()) {
            return defaultValue;
        }
        if (node.isString()) {
            for (PostStatus status : PostStatus.values()) {
                if (status.dbValue().equals(node.asString())) {
                    return status;
                }
            }
        }
        errors.add(new FieldError("status", "Must be draft or published."));
        return defaultValue;
    }

    private static ApiException validationFailed(List<FieldError> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Some fields need attention.", errors);
    }

    private static ApiException notFound() {
        return ArticleAccessGate.notFound();
    }

    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only modify your own articles.");
    }
}
