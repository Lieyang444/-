package com.myfirstproject.backend.spotengagement;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/** connect-spots-to-backend 接口测试的直插种子桩（与 guides/GuidesQueryTest 同风格）。 */
final class AttractionEngagementFixture {

    private AttractionEngagementFixture() {
    }

    static String user(JdbcTemplate jdbc, String email) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO users (id, email, passwordHash, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                id, email, "$argon2id$x$y$stub", now, now);
        return id;
    }

    static String[] attraction(JdbcTemplate jdbc, String slug, String status) {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'CN-BJ', ?, ?, ?)", id, slug, slug, status, now, now);
        if ("published".equals(status)) {
            jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, sourceLinks, lastVerifiedAt,"
                            + " status, publishedAt, createdAt, updatedAt)"
                            + " VALUES (?, ?, 'body', '[{\"title\":\"t\",\"url\":\"https://official.test\"}]',"
                            + " CURDATE(), 'published', ?, ?, ?)",
                    UUID.randomUUID().toString(), id, now, now, now);
        }
        return new String[]{id, slug};
    }
}
