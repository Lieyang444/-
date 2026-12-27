package com.myfirstproject.backend.usermodule;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.ApiException.FieldError;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * specs/users R1：个人中心。归属一律外置（userId 只来自 AuthContext.require().sub()），
 * 与 profile/TripProfileService 同形；固定兴趣标签目录复用 V3 的 tags(slug)。
 */
@Service
public class UserProfileService {

    public static final Set<String> PATCH_FIELDS = Set.of("nickname", "bio", "avatarUrl", "interestTags");
    static final int MAX_NICKNAME = 40;
    static final int MAX_BIO = 300;
    static final int MAX_AVATAR = 500;
    static final int MAX_TAGS = 10;
    static final int MAX_SEARCH = 20;

    private final JdbcTemplate jdbc;

    public UserProfileService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 未填恒四键（同 trip-profile S6.1 未建档不用 404 判例），标签按 slug 升序。 */
    public Map<String, Object> get(String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT nickname, bio, avatarUrl FROM users WHERE id = ?", userId);
        Map<String, Object> out = new LinkedHashMap<>();
        if (rows.isEmpty()) {
            out.put("nickname", null);
            out.put("bio", null);
            out.put("avatarUrl", null);
            out.put("interestTags", List.of());
            return out;
        }
        Map<String, Object> row = rows.get(0);
        out.put("nickname", row.get("nickname"));
        out.put("bio", row.get("bio"));
        out.put("avatarUrl", row.get("avatarUrl"));
        out.put("interestTags", tagsOf(userId));
        return out;
    }

    /** Merge Patch：缺 key 不改；标量显式 null 清空；interestTags 显式数组整组替换（空数组=清空）。 */
    @Transactional
    public Map<String, Object> patch(String userId, JsonNode body) {
        List<FieldError> errors = new ArrayList<>();
        boolean hasNickname = body.has("nickname");
        boolean hasBio = body.has("bio");
        boolean hasAvatar = body.has("avatarUrl");
        boolean hasTags = body.has("interestTags");

        String nickname = hasNickname ? optionalText(body, "nickname", errors) : null;
        String bio = hasBio ? optionalText(body, "bio", errors) : null;
        String avatarUrl = hasAvatar ? optionalText(body, "avatarUrl", errors) : null;
        List<String> tags = hasTags ? optionalTags(body, errors) : null;

        if (hasNickname && nickname != null) {
            int cp = codePoints(nickname);
            if (cp < 1 || cp > MAX_NICKNAME) {
                errors.add(new FieldError("nickname", "Nickname must be 1-40 characters."));
            }
        }
        if (hasBio && bio != null && codePoints(bio) > MAX_BIO) {
            errors.add(new FieldError("bio", "Bio must be at most 300 characters."));
        }
        if (hasAvatar && avatarUrl != null) {
            if (codePoints(avatarUrl) > MAX_AVATAR || !avatarUrl.startsWith("https://")) {
                errors.add(new FieldError("avatarUrl", "Avatar must be an https URL of at most 500 characters."));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                    "Some fields need attention.", errors);
        }

        if (hasNickname) {
            jdbc.update("UPDATE users SET nickname = ?, updatedAt = ? WHERE id = ?",
                    nickname, LocalDateTime.now(), userId);
        }
        if (hasBio) {
            jdbc.update("UPDATE users SET bio = ?, updatedAt = ? WHERE id = ?",
                    bio, LocalDateTime.now(), userId);
        }
        if (hasAvatar) {
            jdbc.update("UPDATE users SET avatarUrl = ?, updatedAt = ? WHERE id = ?",
                    avatarUrl, LocalDateTime.now(), userId);
        }
        if (hasTags) {
            jdbc.update("DELETE FROM user_interest_tags WHERE userId = ?", userId);
            LocalDateTime now = LocalDateTime.now();
            for (String tag : tags) {
                jdbc.update("INSERT INTO user_interest_tags (userId, tagSlug, createdAt) VALUES (?, ?, ?)",
                        userId, tag, now);
            }
        }
        return get(userId);
    }

    /** 最多 20 条、排除自己、LIKE 转义通配符避免把 %/_ 当模式。 */
    public Map<String, Object> search(String selfId, String q) {
        String trimmed = q.trim();
        if (codePoints(trimmed) < 1 || codePoints(trimmed) > 40) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new FieldError("q", "Search query must be 1-40 characters.")));
        }
        String pattern = "%" + trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, nickname, avatarUrl FROM users WHERE id <> ? AND nickname LIKE ? ESCAPE '\\\\'"
                        + " ORDER BY nickname ASC, id ASC LIMIT " + MAX_SEARCH,
                selfId, pattern);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("id"));
            item.put("nickname", row.get("nickname"));
            item.put("avatarUrl", row.get("avatarUrl"));
            items.add(item);
        }
        return Map.of("items", items);
    }

    private List<String> tagsOf(String userId) {
        return jdbc.queryForList(
                "SELECT tagSlug FROM user_interest_tags WHERE userId = ? ORDER BY tagSlug ASC",
                String.class, userId);
    }

    private String optionalText(JsonNode body, String field, List<FieldError> errors) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            errors.add(new FieldError(field, "This field must be a string or null."));
            return null;
        }
        return value.asText().trim();
    }

    private List<String> optionalTags(JsonNode body, List<FieldError> errors) {
        JsonNode value = body.get("interestTags");
        if (value.isNull()) {
            return List.of();
        }
        if (!value.isArray() || value.size() > MAX_TAGS) {
            errors.add(new FieldError("interestTags", "Interest tags must be an array of at most 10 slugs."));
            return List.of();
        }
        List<String> slugs = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual()) {
                errors.add(new FieldError("interestTags", "Each tag must be a string slug."));
                continue;
            }
            String slug = item.asText();
            Integer known = jdbc.queryForObject("SELECT COUNT(*) FROM tags WHERE slug = ?", Integer.class, slug);
            if (known == null || known == 0) {
                errors.add(new FieldError("interestTags", "Unknown interest tag.", "TAG_UNKNOWN"));
            } else if (!slugs.contains(slug)) {
                slugs.add(slug);
            }
        }
        slugs.sort(String::compareTo);
        return slugs;
    }

    private static int codePoints(String s) {
        return s.codePointCount(0, s.length());
    }
}
