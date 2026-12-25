package com.myfirstproject.backend.support;

import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** tasks 1.1/2.1 验证：V1–V5 空库可重放（基座已 clean→migrate）+ email 唯一且 collation 大小写不敏感 + 各级 FK/UNIQUE 生效。 */
class SchemaMigrationTest extends AbstractIntegrationTest {

    private void insertUser(String id, String email) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO users (id, email, passwordHash, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                id, email, "$argon2id$x$y$stub", now, now);
    }

    @Test
    void migrationsAppliedFromEmptyDatabase() {
        // 号位 1/2/3/5/7/8/9/11/12/13：V4/V6/V10 是 dev 库种子（db/seed），test profile 钉回仅 migration 故缺席——缺口是设计而非漂移
        assertThat(flyway.info().applied()).extracting(i -> i.getVersion().getVersion())
                .containsExactly("1", "2", "3", "5", "7", "8", "9", "11", "12", "13");
        assertThat(flyway.info().pending()).isEmpty(); // 全部成功落库，无待执行/失败残项
    }

    /** add-auth-security-and-status tasks 1.1：users.status 默认 active 且四态 ENUM 生效。 */
    @Test
    void usersStatusDefaultsActiveAndEnumEnforced() {
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "status@x.com");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId))
                .isEqualTo("active");
        for (String s : new String[] {"active", "locked", "deleted", "email_unverified"}) {
            jdbc.update("UPDATE users SET status = ? WHERE id = ?", s, userId);
            assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, userId))
                    .isEqualTo(s);
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE users SET status = 'bogus' WHERE id = ?", userId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * add-account-security tasks 1.1：R12 的数据面——email_verifications 只存哈希（UNIQUE 即一把明文一行）、
     * expiresAt NOT NULL（不允许无限期凭据）、consumedAt 可空承载一次性消费；users.emailVerifiedAt 紧跟 status。
     */
    @Test
    void emailVerificationTableAndUserColumnInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'email_verifications'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "userId:char(36):NO", "tokenHash:char(64):NO",
                        "expiresAt:datetime(3):NO", "consumedAt:datetime(3):YES", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM email_verifications WHERE Key_name = 'uq_ev_token'"))
                .as("tokenHash UNIQUE")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("tokenHash");
        assertThat(jdbc.queryForList("SHOW INDEX FROM email_verifications WHERE Key_name = 'idx_user'"))
                .as("按用户查有效凭据键 (userId, expiresAt)")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("userId", "expiresAt");

        int statusPos = jdbc.queryForObject("SELECT ORDINAL_POSITION FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users' AND COLUMN_NAME = 'status'",
                Integer.class);
        assertThat(jdbc.queryForObject("SELECT ORDINAL_POSITION FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users'"
                        + " AND COLUMN_NAME = 'emailVerifiedAt'", Integer.class))
                .as("emailVerifiedAt 落在 status 之后").isEqualTo(statusPos + 1);
        assertThat(jdbc.queryForObject("SELECT DATA_TYPE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users'"
                        + " AND COLUMN_NAME = 'emailVerifiedAt'", String.class))
                .isEqualTo("datetime");

        String userId = UUID.randomUUID().toString();
        insertUser(userId, "ev@x.com");
        LocalDateTime now = LocalDateTime.now();
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO email_verifications (id, userId, tokenHash, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), "no-such-user", "h-unknown-user", now.plusMinutes(30), now))
                .isInstanceOf(DataIntegrityViolationException.class); // FK→users
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO email_verifications (id, userId, tokenHash, expiresAt, createdAt) VALUES (?, ?, ?, NULL, ?)",
                UUID.randomUUID().toString(), userId, "h-no-expiry", now))
                .isInstanceOf(DataIntegrityViolationException.class); // expiresAt NOT NULL（显式 NULL 才走 1048/23000；漏列是 1364/HY000，不归完整性异常）
        jdbc.update("INSERT INTO email_verifications (id, userId, tokenHash, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), userId, "h-shared", now.plusMinutes(30), now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO email_verifications (id, userId, tokenHash, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), userId, "h-shared", now.plusMinutes(30), now))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbc.queryForObject("SELECT consumedAt IS NULL FROM email_verifications WHERE tokenHash = ?",
                Boolean.class, "h-shared")).isTrue(); // 未消费即 NULL，消费动作由应用层写时间戳
    }

    @Test
    void emailUniqueIsCaseInsensitiveUnder0900AiCi() {
        insertUser(UUID.randomUUID().toString(), "Alice@X.com");
        assertThatThrownBy(() -> insertUser(UUID.randomUUID().toString(), "alice@x.com"))
                .isInstanceOf(DuplicateKeyException.class); // spec §3.1：collation 层唯一即大小写不敏感
    }

    @Test
    void refreshTokensFkAndJtiUniqueEnforced() {
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "fk@x.com");
        LocalDateTime now = LocalDateTime.now();
        String jti = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO refresh_tokens (id, userId, jti, familyId, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), userId, jti, UUID.randomUUID().toString(), now.plusDays(30), now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO refresh_tokens (id, userId, jti, familyId, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), "no-such-user", UUID.randomUUID().toString(),
                UUID.randomUUID().toString(), now.plusDays(30), now))
                .isInstanceOf(DataIntegrityViolationException.class); // FK 违例（Spring 翻译为通用完整性异常）
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO refresh_tokens (id, userId, jti, familyId, expiresAt, createdAt) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), userId, jti, UUID.randomUUID().toString(), now.plusDays(30), now))
                .isInstanceOf(DuplicateKeyException.class); // jti UNIQUE
    }

    @Test
    void tripProfileIsOneToOneWithDefaultPaymentStatus() {
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "tp@x.com");
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO trip_profiles (userId, cityCode, createdAt, updatedAt) VALUES (?, ?, ?, ?)",
                userId, "CN-BJ", now, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO trip_profiles (userId, createdAt, updatedAt) VALUES (?, ?, ?)",
                userId, now, now)).isInstanceOf(DuplicateKeyException.class); // userId PK = 1:1
        assertThat(jdbc.queryForObject(
                "SELECT paymentSetupStatus FROM trip_profiles WHERE userId = ?", String.class, userId))
                .isEqualTo("none");
    }

    @Test
    void contentSchemaConstraintsAndCitySeedInPlace() {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cities", Integer.class)).isEqualTo(8); // 八城种子（白名单闭环）
        LocalDateTime now = LocalDateTime.now();
        String a1 = UUID.randomUUID().toString(), a2 = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?)",
                a1, "A one", "a-one", "CN-BJ", now, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?)",
                a2, "A two", "a-one", "CN-SH", now, now))
                .isInstanceOf(DuplicateKeyException.class); // slug UNIQUE
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?)",
                a2, "A two", "a-two", "CN-XX", now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // FK→cities（含 trip_profiles 同表闭环）
        String g1 = UUID.randomUUID().toString(), g2 = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, sourceLinks, lastVerifiedAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?)",
                g1, a1, "body", "[]", now.toLocalDate(), now, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attraction_guides (id, attractionId, bodyMd, sourceLinks, lastVerifiedAt, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?, ?, ?)",
                g2, a1, "body", "[]", now.toLocalDate(), now, now))
                .isInstanceOf(DuplicateKeyException.class); // uk_guide_attraction = 1:1（S5.3）
        String day = now.toLocalDate().minusDays(1).toString();
        jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv) VALUES ('attraction', ?, ?, 1)", a1, day);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO page_view_stats (targetType, targetId, date, pv) VALUES ('attraction', ?, ?, 1)", a1, day))
                .isInstanceOf(DuplicateKeyException.class); // uk_target_day 日去重键（S4.1）
    }

    /** improve-guide-practical-info tasks 1.1：attractions.transport 为可空 JSON 列（V9 纯加列，不动既有列）。 */
    @Test
    void attractionTransportColumnIsNullableJson() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, DATA_TYPE, IS_NULLABLE, ORDINAL_POSITION"
                        + " FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = 'attractions' AND COLUMN_NAME = 'transport'"))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.get("DATA_TYPE")).isEqualTo("json");
                    assertThat(r.get("IS_NULLABLE")).isEqualTo("YES");
                });
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?)", id, "Transport col", "transport-col", "CN-BJ", now, now);
        assertThat(jdbc.queryForObject("SELECT transport FROM attractions WHERE id = ?", String.class, id)).isNull();
        jdbc.update("UPDATE attractions SET transport = ? WHERE id = ?",
                "[{\"mode\":\"metro\",\"line\":\"Line 1\",\"station\":\"Wangfujing\"}]", id);
        assertThat(jdbc.queryForObject("SELECT JSON_EXTRACT(transport, '$[0].station') FROM attractions WHERE id = ?",
                String.class, id)).isEqualTo("\"Wangfujing\"");
        assertThat(jdbc.queryForObject("SELECT JSON_TYPE(transport) FROM attractions WHERE id = ?", String.class, id))
                .isEqualTo("ARRAY"); // 列即数组，无需外层包装对象
    }

    /** add-home-feed tasks 1.1：recommend_slots UNIQUE(targetType,targetId) + posts idx_hot 索引存在。 */
    @Test
    void homeTablesConstraintsAndIndexInPlace() {
        LocalDateTime now = LocalDateTime.now();
        String t1 = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO recommend_slots (id, targetType, targetId, sortOrder, createdAt, updatedAt)"
                        + " VALUES (?, 'guide', ?, 1, ?, ?)", UUID.randomUUID().toString(), t1, now, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO recommend_slots (id, targetType, targetId, sortOrder, createdAt, updatedAt)"
                        + " VALUES (?, 'guide', ?, 2, ?, ?)", UUID.randomUUID().toString(), t1, now, now))
                .isInstanceOf(DuplicateKeyException.class); // uq_target：一 target 一槽位
        // 软引用：target 不存在也可插行（S2.1 读时跳过降级，不建 FK）
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recommend_slots", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SHOW INDEX FROM posts WHERE Key_name = 'idx_hot'"))
                .as("idx_hot (status, replyCount, publishedAt)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("status", "replyCount", "publishedAt");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO posts (id, title, bodyMd, cityCode, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, 't', 'b', 'CN-XX', ?, ?, ?)", UUID.randomUUID().toString(), now, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_posts_city 生效
    }

    /** add-ai-assistant tasks 1.1：chat_* / ai_query_log 的 FK/CHECK/索引（qa spec §3.1）。 */
    @Test
    void aiChatTablesConstraintsAndIndexesInPlace() {
        LocalDateTime now = LocalDateTime.now();
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "ai@x.com");
        String sid = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                sid, userId, "Museum question", now, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), "no-such-user", "t", now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_cs_user
        assertThat(jdbc.queryForList("SHOW INDEX FROM chat_sessions WHERE Key_name = 'idx_user_updated'"))
                .as("会话列表游标分页键 (userId, updatedAt)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "updatedAt");

        String imgId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO chat_images (id, userId, mime, sizeBytes, body, visionDescription, expiresAt, createdAt)"
                + " VALUES (?, ?, 'image/png', 3, ?, 'table text', ?, ?)", imgId, userId, new byte[] {1, 2, 3},
                now.plusDays(30), now);
        assertThat(jdbc.queryForList("SHOW INDEX FROM chat_images WHERE Key_name = 'idx_expires'"))
                .as("TTL 清扫索引").hasSize(1);

        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, imageId, citations, createdAt)"
                        + " VALUES (?, ?, 'user', 'q', ?, NULL, ?)", UUID.randomUUID().toString(), sid, imgId, now);
        jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, solvedStatus, createdAt)"
                        + " VALUES (?, ?, 'assistant', 'a', 'solved', ?)", UUID.randomUUID().toString(), sid, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO chat_messages (id, sessionId, role, content, solvedStatus, createdAt)"
                        + " VALUES (?, ?, 'user', 'q', 'solved', ?)", UUID.randomUUID().toString(), sid, now))
                .isInstanceOf(Exception.class); // CHECK：反馈只挂 assistant（S6.3）
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO chat_messages (id, sessionId, role, content, imageId, createdAt)"
                        + " VALUES (?, ?, 'user', 'q', 'no-such-image', ?)", UUID.randomUUID().toString(), sid, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_cm_image
        assertThatThrownBy(() -> jdbc.update("DELETE FROM chat_sessions WHERE id = ?", sid))
                .isInstanceOf(DataIntegrityViolationException.class); // FK 一律 RESTRICT：删除走应用层
        assertThat(jdbc.queryForList("SHOW INDEX FROM chat_messages WHERE Key_name = 'idx_session_created'"))
                .as("窗口/Prompt 取数键 (sessionId, createdAt)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("sessionId", "createdAt");

        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, topScore, latencyMs, firstTokenMs,"
                        + " moderationFlag, offTopic, finishReason, createdAt) VALUES (?, 'q', 0, NULL, 5, NULL, 0, 0, ?, ?)",
                sid, "fallback", now);
        long firstLogId = jdbc.queryForObject("SELECT id FROM ai_query_log ORDER BY id DESC LIMIT 1", Long.class);
        jdbc.update("INSERT INTO ai_query_log (sessionId, queryText, hit, latencyMs, finishReason, createdAt)"
                + " VALUES (?, 'q2', 1, 5, 'answered', ?)", sid, now);
        assertThat(jdbc.queryForObject("SELECT id FROM ai_query_log ORDER BY id DESC LIMIT 1", Long.class))
                .isGreaterThan(firstLogId); // AUTO_INCREMENT 且 DELETE 不回卷（观测表只增）
        assertThat(jdbc.queryForList("SHOW INDEX FROM ai_query_log WHERE Key_name = 'idx_created'"))
                .as("观测查询键").hasSize(1);
    }

    /** spec 后端 CRUD（post 模块）：articles 表数据面——列形状/默认 draft/ENUM 三态拒绝/两索引/FK→users。 */
    @Test
    void articlesTableConstraintsAndIndexesInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'articles' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "authorId:char(36):NO", "title:varchar(200):NO",
                        "content:mediumtext:NO", "coverImage:varchar(500):YES", "tags:json:YES",
                        "status:enum('draft','published'):NO", "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM articles WHERE Key_name = 'idx_status_created'"))
                .as("公开读分页键 (status, createdAt)")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("status", "createdAt");
        assertThat(jdbc.queryForList("SHOW INDEX FROM articles WHERE Key_name = 'idx_author'"))
                .as("owner 归属键").extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("authorId");

        String userId = UUID.randomUUID().toString();
        insertUser(userId, "articles@x.com");
        LocalDateTime now = LocalDateTime.now();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO articles (id, authorId, title, content, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-user', 't', 'c', ?, ?)", UUID.randomUUID().toString(), now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_articles_author
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO articles (id, authorId, title, content, createdAt, updatedAt)"
                + " VALUES (?, ?, 't', 'c', ?, ?)", id, userId, now, now);
        assertThat(jdbc.queryForObject("SELECT status FROM articles WHERE id = ?", String.class, id))
                .isEqualTo("draft"); // 创建默认态（spec R1）
        assertThatThrownBy(() -> jdbc.update("UPDATE articles SET status = 'archived' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class); // ENUM 只认 draft|published
    }

    /**
     * add-community-placeholder tasks 1.1：V13 三表数据面——
     * community_waitlist（email UNIQUE 大小写不敏感）、comments（FK→posts/users + idx_comment_post）、
     * post_tags（复合 PK + FK + idx_tag）。spec R4：本期预建，下期启用评论/打标无需 ALTER。
     */
    @Test
    void communityWaitlistCommentsAndPostTagsSchemaInPlace() {
        // community_waitlist：仅存 email，UNIQUE(email) 且 0900_ai_ci 大小写不敏感（去重靠 collation，非应用层比较）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'community_waitlist' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "email:varchar(254):NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM community_waitlist WHERE Key_name = 'uq_waitlist_email'"))
                .as("email UNIQUE").extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("email");
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO community_waitlist (id, email, createdAt) VALUES (?, ?, ?)",
                UUID.randomUUID().toString(), "Wait@X.com", now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO community_waitlist (id, email, createdAt) VALUES (?, ?, ?)",
                UUID.randomUUID().toString(), "wait@x.com", now))
                .isInstanceOf(DuplicateKeyException.class); // 大小写不同仍撞唯一键

        // comments：扁平列集（§3.4 不预加 parentId）+ FK→posts/users + idx_comment_post(postId, createdAt)
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'comments' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "postId:char(36):NO", "userId:char(36):NO",
                        "bodyMd:mediumtext:NO", "verified:tinyint(1):NO",
                        "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM comments WHERE Key_name = 'idx_comment_post'"))
                .as("评论流读键 (postId, createdAt)")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("postId", "createdAt");

        // post_tags：复合 PK(postId, tagId) + FK→posts/tags + idx_pt_tag
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post_tags' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("postId:char(36):NO", "tagId:char(36):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM post_tags WHERE Key_name = 'idx_pt_tag'"))
                .as("按标签反查帖键").extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("tagId");

        String userId = UUID.randomUUID().toString();
        insertUser(userId, "community@x.com");
        String postId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, userId, authorType, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', ?, 'user', ?, ?, ?)", postId, userId, now, now, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-post', ?, 'c', ?, ?)", UUID.randomUUID().toString(), userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_comment_post
        assertThatThrownBy(() -> jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'no-such-user', 'c', ?, ?)", UUID.randomUUID().toString(), postId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_comment_user
        jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'c', ?, ?)", UUID.randomUUID().toString(), postId, userId, now, now);
        assertThat(jdbc.queryForObject("SELECT verified FROM comments WHERE postId = ?", Integer.class, postId))
                .as("verified 默认 0（未审核）").isEqualTo(0);

        String tagId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, 'Community', 'community')", tagId);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_tags (postId, tagId) VALUES (?, ?)",
                "no-such-post", tagId)).isInstanceOf(DataIntegrityViolationException.class); // fk_pt_post
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_tags (postId, tagId) VALUES (?, ?)",
                postId, "no-such-tag")).isInstanceOf(DataIntegrityViolationException.class); // fk_pt_tag
        jdbc.update("INSERT INTO post_tags (postId, tagId) VALUES (?, ?)", postId, tagId);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_tags (postId, tagId) VALUES (?, ?)", postId, tagId))
                .isInstanceOf(DuplicateKeyException.class); // 复合 PK 去重
    }
}
