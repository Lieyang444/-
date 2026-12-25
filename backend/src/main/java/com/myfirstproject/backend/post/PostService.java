package com.myfirstproject.backend.post;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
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

    public PostService(PostRepository repository) {
        this.repository = repository;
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
        List<PostDTO> list = result.getContent().stream().map(this::toDto).toList();
        return new PostListResponse(new PageResult<>(list, result.getTotalElements(), page, size));
    }

    /** R3 公开详情：draft 与不存在响应字节同形——draft 存在性零泄露。 */
    @Transactional(readOnly = true)
    public PostDTO getPublished(String id) {
        PostEntity entity = repository.findById(id).orElse(null);
        if (entity == null || entity.getStatus() != PostStatus.PUBLISHED) {
            throw notFound();
        }
        return toDto(entity);
    }

    /** R1 创建：id 服务层赋（UUIDv7），authorId=JWT sub（越权注入已被 controller 白名单挡），默认 draft。 */
    @Transactional
    public PostDTO create(String authorId, JsonNode body) {
        List<FieldError> errors = new ArrayList<>();
        String title = requireText(body, "title", MAX_TITLE_LENGTH, errors);
        String content = requireText(body, "content", 0, errors);
        String coverImage = optionalText(body, "coverImage", MAX_COVER_LENGTH, errors);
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
        return toDto(repository.save(entity));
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
        String coverImage = optionalText(body, "coverImage", MAX_COVER_LENGTH, errors);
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
        return toDto(repository.save(entity));
    }

    /** R3 删除：owner-only；成功由 controller 回 204 空体。 */
    @Transactional
    public void delete(String userId, String id) {
        PostEntity entity = repository.findById(id).orElseGet(() -> {
            throw notFound();
        });
        if (!entity.getAuthorId().equals(userId)) {
            throw forbidden();
        }
        repository.delete(entity);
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
        if (maxLength > 0 && value.length() > maxLength) {
            errors.add(new FieldError(field, "Must be at most " + maxLength + " characters."));
            return null;
        }
        return value;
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
        if (maxLength > 0 && value.length() > maxLength) {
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
            if (!item.isString() || item.asString().isBlank() || item.asString().length() > MAX_TAG_LENGTH) {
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
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "Article not found.");
    }

    private static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "You can only modify your own articles.");
    }
}
