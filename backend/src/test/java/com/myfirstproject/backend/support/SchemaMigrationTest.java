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
        // 号位 1/2/3/5/7/8/9/11/12/13/14/15/16/18/20/21/22/23/25/26/27/28/29/30：V4/V6/V10/V17/V19/V24 是 dev 库种子（db/seed），test profile 钉回仅 migration 故缺席——缺口是设计而非漂移
        assertThat(flyway.info().applied()).extracting(i -> i.getVersion().getVersion())
                .containsExactly("1", "2", "3", "5", "7", "8", "9", "11", "12", "13", "14", "15", "16", "18", "20",
                        "21", "22", "23", "25", "26", "27", "28", "29", "30");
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

        // comments：V13 七列 + V14 两列（parentCommentId 在 userId 之后、deletedAt 在 updatedAt 之后）
        // + FK→posts/users + idx_comment_post(postId, createdAt)。V13 原七列的列集/类型零变化。
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'comments' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "postId:char(36):NO", "userId:char(36):NO",
                        "parentCommentId:char(36):YES", "bodyMd:mediumtext:NO", "verified:tinyint(1):NO",
                        "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO", "deletedAt:datetime(3):YES");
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

    /**
     * add-community-engagement tasks 1.1：V14——comments 升级为可回复 + 可软删（自引用 FK +
     * 回复读索引 + deletedAt），post_votes / post_favorites 两张复合 PK 关系表：
     * "一人一票""一人一收藏"的事实源就是主键本身，不靠先查后写。spec community R4/R9/R10。
     */
    @Test
    void commentThreadAndEngagementTablesSchemaInPlace() {
        LocalDateTime now = LocalDateTime.now();
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "engagement@x.com");
        String postId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, userId, authorType, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', ?, 'user', ?, ?, ?)", postId, userId, now, now, now);
        // 回复树读键：idx_comment_parent(parentCommentId, createdAt)——"按父查回复"分页走它
        assertThat(jdbc.queryForList("SHOW INDEX FROM comments WHERE Key_name = 'idx_comment_parent'"))
                .as("回复读键 (parentCommentId, createdAt)")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("parentCommentId", "createdAt");
        String topId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'top', ?, ?)", topId, postId, userId, now, now);
        assertThat(jdbc.queryForObject("SELECT parentCommentId FROM comments WHERE id = ?", String.class, topId))
                .as("漏列即 NULL = 顶层评论：线程形状不需要第二张表（D1）").isNull();
        jdbc.update("INSERT INTO comments (id, postId, userId, bodyMd, parentCommentId, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'reply', ?, ?, ?)", UUID.randomUUID().toString(), postId, userId, topId, now, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO comments (id, postId, userId, bodyMd, parentCommentId, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'r', 'no-such-comment', ?, ?)", UUID.randomUUID().toString(), postId, userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_comment_parent：回复目标必须真存在
        jdbc.update("UPDATE comments SET deletedAt = ? WHERE id = ?", now, topId);
        assertThat(jdbc.queryForObject("SELECT deletedAt IS NOT NULL FROM comments WHERE id = ?", Boolean.class, topId))
                .as("软删=打戳，行仍在（R8 不物理删）").isTrue();

        // post_votes：复合 PK 本身就是"一人一票"的事实源，不靠先查后写（D3）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post_votes' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("userId:char(36):NO", "postId:char(36):NO", "value:enum('up','down'):NO",
                        "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM post_votes WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (userId, postId)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "postId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM post_votes WHERE Key_name = 'idx_vote_post'"))
                .as("按帖实时聚合计数键").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("postId");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt)"
                        + " VALUES ('no-such-user', ?, 'up', ?)", postId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_vote_user
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt)"
                        + " VALUES (?, 'no-such-post', 'up', ?)", userId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_vote_post
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'up', ?)", userId, postId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt)"
                        + " VALUES (?, ?, 'down', ?)", userId, postId, now))
                .isInstanceOf(DuplicateKeyException.class); // 并发/重复提交都长不出第二行
        assertThatThrownBy(() -> jdbc.update("UPDATE post_votes SET value = 'bogus'"
                        + " WHERE userId = ? AND postId = ?", userId, postId))
                .isInstanceOf(DataIntegrityViolationException.class); // ENUM 只认 up|down
        jdbc.update("INSERT INTO post_votes (userId, postId, value, createdAt) VALUES (?, ?, 'down', ?)"
                + " ON DUPLICATE KEY UPDATE value = VALUES(value)", userId, postId, now);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post_votes WHERE userId = ? AND postId = ?",
                Integer.class, userId, postId)).as("赞踩互斥切换仍是同一行").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM post_votes WHERE userId = ? AND postId = ?",
                String.class, userId, postId)).isEqualTo("down");

        // post_favorites：同样以复合 PK 为事实源；idx_fav_user 支撑"我的收藏"按收藏时刻倒序分页
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post_favorites' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("userId:char(36):NO", "postId:char(36):NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM post_favorites WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (userId, postId)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "postId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM post_favorites WHERE Key_name = 'idx_fav_user'"))
                .as("我的收藏读键 (userId, createdAt)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "createdAt");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt)"
                        + " VALUES ('no-such-user', ?, ?)", postId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_fav_user
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt)"
                        + " VALUES (?, 'no-such-post', ?)", userId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_fav_post
        jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt) VALUES (?, ?, ?)", userId, postId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO post_favorites (userId, postId, createdAt) VALUES (?, ?, ?)",
                userId, postId, now)).isInstanceOf(DuplicateKeyException.class); // 重复收藏撞 PK → 应用层映射 200
    }

    /**
     * add-todo-list tasks 1.1：V15 的 todo 表——spec §3.2 列型逐格钉（含 INT UNSIGNED 的
     * version 与 DATETIME(3) 毫秒），idx_user_done_created 覆盖三过滤+排序+破平，FK→users。
     */
    @Test
    void todoTableSchemaInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'todo' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "userId:char(36):NO", "title:varchar(200):NO",
                        "notes:varchar(2000):YES", "done:tinyint(1):NO", "version:int unsigned:NO",
                        "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM todo WHERE Key_name = 'idx_user_done_created'"))
                .as("过滤+排序+破平四段键 (userId, done, createdAt, id)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "done", "createdAt", "id");

        String userId = UUID.randomUUID().toString();
        insertUser(userId, "todo-schema@x.com");
        LocalDateTime now = LocalDateTime.now();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO todo (id, userId, title, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-user', 't', ?, ?)", UUID.randomUUID().toString(), now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_todo_user
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO todo (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 't', ?, ?)",
                id, userId, now, now);
        assertThat(jdbc.queryForMap("SELECT done, version FROM todo WHERE id = ?", id))
                .as("done 默认 0、version 默认 0（spec §3.2 DEFAULT；tinyint(1)→Boolean、INT UNSIGNED→Long）")
                .containsEntry("done", false).containsEntry("version", 0L);
        assertThat(jdbc.queryForObject("SELECT notes FROM todo WHERE id = ?", String.class, id))
                .as("notes 缺省即 NULL（\"无备注\"与\"空备注\"的区分位）").isNull();
    }

    /**
     * add-attraction-images tasks 1.1：V16 的 attraction_images——design D1 URL 行表形状
     * （url 非空 ≤500 与 coverUrl 同宽、alt 可空 ≤200、sortOrder SMALLINT），
     * uk_img_attr_url 钉组内去重、idx_img_attr_order 覆盖公开读 (attractionId, sortOrder)，FK→attractions。
     */
    @Test
    void attractionImagesTableSchemaInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_images' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "attractionId:char(36):NO", "url:varchar(500):NO",
                        "alt:varchar(200):YES", "sortOrder:smallint:NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_images WHERE Key_name = 'uk_img_attr_url'"))
                .as("组内 url 去重只有行表 UNIQUE 能钉（design D1）")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "url");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_images WHERE Key_name = 'idx_img_attr_order'"))
                .as("公开读覆盖前缀 (attractionId, sortOrder)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "sortOrder");

        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Schema Attr', 'schema-attr-img', 'CN-BJ', 'draft', ?, ?)",
                attrId, now, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_images (id, attractionId, url, sortOrder, createdAt)"
                        + " VALUES (?, 'no-such-attr', 'https://cdn.test/a.jpg', 0, ?)",
                UUID.randomUUID().toString(), now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_img_attr
        String imgId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attraction_images (id, attractionId, url, sortOrder, createdAt)"
                        + " VALUES (?, ?, 'https://cdn.test/a.jpg', 0, ?)", imgId, attrId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_images (id, attractionId, url, sortOrder, createdAt)"
                        + " VALUES (?, ?, 'https://cdn.test/a.jpg', 1, ?)",
                UUID.randomUUID().toString(), attrId, now))
                .isInstanceOf(DuplicateKeyException.class); // uk_img_attr_url：同景点同 url
        assertThat(jdbc.queryForObject("SELECT alt FROM attraction_images WHERE id = ?", String.class, imgId))
                .as("alt 缺省即 NULL=前端兜底位（design D8）").isNull();
        jdbc.update("DELETE FROM attraction_images WHERE id = ?", imgId);
        jdbc.update("DELETE FROM attractions WHERE id = ?", attrId);
    }

    /**
     * add-attraction-relations tasks 1.1：V18——`attraction_posts` 复合 PK `(attractionId,postId)`
     * 即"同一对景点↔帖只一行"的事实源（design D1，post_votes/post_favorites 同法）＋
     * idx_ap_attr_order（景点侧有序读）＋ idx_ap_post（帖侧投影反查）＋ 双向 FK RESTRICT；
     * 同迁移给 attractions 加可空标量 description VARCHAR(300)（D4）。
     */
    @Test
    void attractionPostsTableAndDescriptionColumnInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_posts' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("attractionId:char(36):NO", "postId:char(36):NO",
                        "sortOrder:smallint:NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_posts WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (attractionId, postId)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "postId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_posts WHERE Key_name = 'idx_ap_attr_order'"))
                .as("景点侧运营读键 (attractionId, sortOrder)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "sortOrder");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_posts WHERE Key_name = 'idx_ap_post'"))
                .as("帖侧投影反查键").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("postId");

        LocalDateTime now = LocalDateTime.now();
        String attrId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Relation Attr', 'relation-attr', 'CN-BJ', 'draft', ?, ?)", attrId, now, now);
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "relations-schema@x.com");
        String postId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, userId, authorType, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 't', 'b', ?, 'user', ?, ?, ?)", postId, userId, now, now, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                        + " VALUES ('no-such-attr', ?, 0, ?)", postId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ap_attr
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt)"
                        + " VALUES (?, 'no-such-post', 0, ?)", attrId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ap_post
        jdbc.update("INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt) VALUES (?, ?, 0, ?)",
                attrId, postId, now);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attraction_posts (attractionId, postId, sortOrder, createdAt) VALUES (?, ?, 1, ?)",
                attrId, postId, now))
                .isInstanceOf(DuplicateKeyException.class); // 复合 PK：换 sortOrder 也长不出第二行
        jdbc.update("DELETE FROM attraction_posts WHERE attractionId = ? AND postId = ?", attrId, postId);
        jdbc.update("DELETE FROM posts WHERE id = ?", postId);
        jdbc.update("DELETE FROM attraction_tags WHERE attractionId = ?", attrId);
        jdbc.update("DELETE FROM attractions WHERE id = ?", attrId);

        // description：V18 纯加列（V9 transport 同法），可空标量、缺省 NULL
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE"
                        + " FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = 'attractions' AND COLUMN_NAME = 'description'"))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.get("DATA_TYPE")).isEqualTo("varchar");
                    assertThat(((Number) r.get("CHARACTER_MAXIMUM_LENGTH")).longValue()).isEqualTo(300L);
                    assertThat(r.get("IS_NULLABLE")).isEqualTo("YES");
                });
        String attrId2 = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt)"
                        + " VALUES (?, 'Desc Attr', 'desc-attr', 'CN-BJ', ?, ?)", attrId2, now, now);
        assertThat(jdbc.queryForObject("SELECT description FROM attractions WHERE id = ?", String.class, attrId2))
                .as("缺省即 NULL（S2.6 可空标量口径）").isNull();
        jdbc.update("UPDATE attractions SET description = ? WHERE id = ?",
                "A short lede about the place.", attrId2);
        assertThat(jdbc.queryForObject("SELECT description FROM attractions WHERE id = ?", String.class, attrId2))
                .isEqualTo("A short lede about the place.");
        jdbc.update("DELETE FROM attractions WHERE id = ?", attrId2);
    }

    /**
     * add-article-engagement tasks 1.1：V20 三表——`article_comments` 一次建齐可回复 + 可软删
     * （design D4，不留 ALTER 给下期）、`article_votes`/`article_favorites` 以复合 PK 为
     * "一人一票""一人一收藏"的事实源（spec articles R5/R6）。三表 FK 一律 RESTRICT 且**指 articles
     * 而非 posts**（两套表勿混，V13:3-4）——含"带明细的文章删不动"这一条，它正是 design D9
     * 要求删除前显式清理明细的Schema 级证据。
     */
    @Test
    void articleEngagementTablesSchemaInPlace() {
        LocalDateTime now = LocalDateTime.now();
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "article-engagement@x.com");
        String articleId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO articles (id, authorId, title, content, createdAt, updatedAt)"
                + " VALUES (?, ?, 't', 'c', ?, ?)", articleId, userId, now, now);

        // article_comments：九列一次建齐（parentCommentId 在 userId 之后、deletedAt 在 updatedAt 之后）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_comments'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "articleId:char(36):NO", "userId:char(36):NO",
                        "parentCommentId:char(36):YES", "content:mediumtext:NO", "verified:tinyint(1):NO",
                        "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO", "deletedAt:datetime(3):YES");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_comments WHERE Key_name = 'idx_ac_article'"))
                .as("评论流读键 (articleId, createdAt)")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("articleId", "createdAt");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_comments WHERE Key_name = 'idx_ac_parent'"))
                .as("回复读键 (parentCommentId, createdAt)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("parentCommentId", "createdAt");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO article_comments (id, articleId, userId, content, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-article', ?, 'c', ?, ?)", UUID.randomUUID().toString(), userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ac_article（钉住"指向 articles 不是 posts"）
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO article_comments (id, articleId, userId, content, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'no-such-user', 'c', ?, ?)", UUID.randomUUID().toString(), articleId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ac_user
        String topId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'top', ?, ?)", topId, articleId, userId, now, now);
        assertThat(jdbc.queryForMap("SELECT parentCommentId, deletedAt FROM article_comments WHERE id = ?", topId))
                .as("漏列即 NULL = 顶层评论；未删即 NULL（线程形状不需要第二张表，design D4）")
                .containsEntry("parentCommentId", null).containsEntry("deletedAt", null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_comments WHERE id = ? AND verified = 0",
                        Integer.class, topId))
                .as("verified 默认 0（本期无写入方，A4 审核待接）").isEqualTo(1);   // tinyint(1) 直读会是 Boolean，故用等值计数钉
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO article_comments (id, articleId, userId, parentCommentId, content, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'no-such-comment', 'r', ?, ?)",
                UUID.randomUUID().toString(), articleId, userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ac_parent：回复目标必须真存在
        String replyId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO article_comments (id, articleId, userId, parentCommentId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, ?, 'reply', ?, ?)", replyId, articleId, userId, topId, now, now);
        jdbc.update("UPDATE article_comments SET deletedAt = ? WHERE id = ?", now, topId);
        assertThat(jdbc.queryForObject("SELECT deletedAt IS NOT NULL FROM article_comments WHERE id = ?",
                        Boolean.class, topId))
                .as("软删=打戳，行仍在（spec R4 不物理删）").isTrue();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM article_comments WHERE id = ?", topId))
                .isInstanceOf(DataIntegrityViolationException.class); // 自引用 FK RESTRICT：回复仍引用父行

        // article_votes：复合 PK 即"一人一票"的事实源（design D3/D7）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_votes' ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("userId:char(36):NO", "articleId:char(36):NO", "value:enum('up','down'):NO",
                        "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_votes WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (userId, articleId)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "articleId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_votes WHERE Key_name = 'idx_av_article'"))
                .as("按文章实时聚合计数键").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("articleId");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt)"
                        + " VALUES ('no-such-user', ?, 'up', ?)", articleId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_av_user
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt)"
                        + " VALUES (?, 'no-such-article', 'up', ?)", userId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_av_article
        jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt) VALUES (?, ?, 'up', ?)",
                userId, articleId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt)"
                        + " VALUES (?, ?, 'down', ?)", userId, articleId, now))
                .isInstanceOf(DuplicateKeyException.class); // 并发/重复提交都长不出第二行
        assertThatThrownBy(() -> jdbc.update("UPDATE article_votes SET value = 'bogus'"
                        + " WHERE userId = ? AND articleId = ?", userId, articleId))
                .isInstanceOf(DataIntegrityViolationException.class); // ENUM 只认 up|down
        jdbc.update("INSERT INTO article_votes (userId, articleId, value, createdAt) VALUES (?, ?, 'down', ?)"
                + " ON DUPLICATE KEY UPDATE value = VALUES(value)", userId, articleId, now);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM article_votes WHERE userId = ? AND articleId = ?",
                Integer.class, userId, articleId)).as("赞踩互斥切换仍是同一行（S5.2）").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT value FROM article_votes WHERE userId = ? AND articleId = ?",
                String.class, userId, articleId)).isEqualTo("down");

        // article_favorites：同以复合 PK 为事实源；idx_af_user 支撑按收藏时刻倒序（下期"我的收藏"）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_favorites'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("userId:char(36):NO", "articleId:char(36):NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_favorites WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (userId, articleId)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "articleId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM article_favorites WHERE Key_name = 'idx_af_user'"))
                .as("按用户读键 (userId, createdAt)").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "createdAt");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt)"
                        + " VALUES ('no-such-user', ?, ?)", articleId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_af_user
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt)"
                        + " VALUES (?, 'no-such-article', ?)", userId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_af_article
        jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt) VALUES (?, ?, ?)",
                userId, articleId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO article_favorites (userId, articleId, createdAt)"
                        + " VALUES (?, ?, ?)", userId, articleId, now))
                .isInstanceOf(DuplicateKeyException.class); // 重复收藏撞 PK → 应用层映射 200（S6.1）

        // design D9 的 Schema 级证据：FK 一律 RESTRICT，带明细的文章删不动 → 删除须由应用层先清明细
        assertThatThrownBy(() -> jdbc.update("DELETE FROM articles WHERE id = ?", articleId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("DELETE FROM article_favorites WHERE userId = ?", userId);
        jdbc.update("DELETE FROM article_votes WHERE userId = ?", userId);
        // 明细的删除次序是应用层的责任（D9 真正要说的话）：本用例上面用**同一个 createdAt** 插了顶层与
        // 回复，单趟 `WHERE articleId = ?` 里两行谁先走由索引同刻决胜位决定，回复未先走时自引用
        // fk_ac_parent 就咬 → 整条 mvn test 随机红。生产路径 PostService#delete 一直是两趟删，
        // 收尾照抄同一形状（2026-12-26 取证：同一 commit 代码零改动连跑两次即一绿一红）。
        jdbc.update("DELETE FROM article_comments WHERE articleId = ? AND parentCommentId IS NOT NULL", articleId);
        jdbc.update("DELETE FROM article_comments WHERE articleId = ?", articleId);
        jdbc.update("DELETE FROM articles WHERE id = ?", articleId);   // 清明细后删得动（S1.7 的机理）
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }

    /**
     * add-credential-epoch-gate tasks 1.1/1.2（design D1/D2）：V21 的加列形状与"只有改密写它"的 NULL 语义。
     * 写侧的活体断言（注册留 NULL、改密写时刻）在 auth/PasswordChangeTest；本用例只钉 DDL 形状与
     * "漏列即 NULL"——那正是注册路径与 V21 之前的存量行都不必回填的结构根据。
     */
    @Test
    void credentialEpochColumnInPlace() {
        // information_schema.ORDINAL_POSITION 是 bigint unsigned，JDBC 取回是 Long：两侧同一类型才比得动
        long hashPos = jdbc.queryForObject("SELECT ORDINAL_POSITION FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users'"
                        + " AND COLUMN_NAME = 'passwordHash'",
                Long.class);
        assertThat(jdbc.queryForMap("SELECT ORDINAL_POSITION AS pos, COLUMN_TYPE AS type,"
                        + " IS_NULLABLE AS nullable, COLUMN_DEFAULT AS dbDefault"
                        + " FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users'"
                        + " AND COLUMN_NAME = 'passwordChangedAt'"))
                .as("R13 凭据代次列（D1）：纯加列紧跟 passwordHash，DATETIME(3) 可空且无默认值——"
                        + "NOT NULL 会被迫给存量行编一个从未发生过的改密时刻")
                .containsEntry("pos", hashPos + 1)
                .containsEntry("type", "datetime(3)")
                .containsEntry("nullable", "YES")
                .containsEntry("dbDefault", null);

        String userId = UUID.randomUUID().toString();
        insertUser(userId, "epoch@x.com");   // 既有桩：INSERT 不含该列，等价于注册路径
        assertThat(jdbc.queryForObject("SELECT passwordChangedAt FROM users WHERE id = ?",
                Object.class, userId))
                .as("漏列即 NULL（D2）：注册不写这列，NULL=该账户只有一个凭据代次、没有历史票要吊销")
                .isNull();

        // DATETIME(3) 而非 DATETIME：毫秒位是"改密与重登同秒"这条边界（D3）可被观察的前提
        LocalDateTime epoch = LocalDateTime.of(2026, 12, 26, 12, 0, 0, 123_000_000);
        jdbc.update("UPDATE users SET passwordChangedAt = ? WHERE id = ?", epoch, userId);
        assertThat(jdbc.queryForObject("SELECT passwordChangedAt FROM users WHERE id = ?",
                LocalDateTime.class, userId))
                .as("毫秒位保真（截断到秒就把 D3 的边界写进 DDL 了）").isEqualTo(epoch);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }

    /**
     * connect-spots-to-backend tasks 1.1（design D4）：V22 两张景点参与面表——真外键指向 attractions
     * 而非 posts/articles（不做多态 owner），评论可自引用回复 + 软删 + 审核位，收藏以复合 PK 守住一人一收藏。
     */
    @Test
    void attractionEngagementTablesSchemaInPlace() {
        LocalDateTime now = LocalDateTime.now();
        String userId = UUID.randomUUID().toString();
        insertUser(userId, "attraction-engagement@x.com");
        String attractionId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Spot', 'spot-v22', 'CN-BJ', 'published', ?, ?)", attractionId, now, now);

        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_comments'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("id:char(36):NO", "attractionId:char(36):NO", "userId:char(36):NO",
                        "parentCommentId:char(36):YES", "content:mediumtext:NO", "verified:tinyint(1):NO",
                        "createdAt:datetime(3):NO", "updatedAt:datetime(3):NO", "deletedAt:datetime(3):YES");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_comments WHERE Key_name = 'idx_ac_attraction'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "createdAt");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_comments WHERE Key_name = 'idx_ac_parent'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("parentCommentId", "createdAt");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attraction_comments (id, attractionId, userId, content, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-attraction', ?, 'c', ?, ?)",
                UUID.randomUUID().toString(), userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ata_attraction 钉死指向 attractions
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attraction_comments (id, attractionId, userId, content, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'no-such-user', 'c', ?, ?)",
                UUID.randomUUID().toString(), attractionId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ata_user
        String topId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attraction_comments (id, attractionId, userId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, 'top', ?, ?)", topId, attractionId, userId, now, now);
        assertThat(jdbc.queryForMap("SELECT parentCommentId, deletedAt FROM attraction_comments WHERE id = ?", topId))
                .containsEntry("parentCommentId", null).containsEntry("deletedAt", null);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_comments WHERE id = ? AND verified = 0",
                Integer.class, topId)).as("verified 默认 0（A4 审核未接线）").isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO attraction_comments (id, attractionId, userId, parentCommentId, content, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, 'no-such-comment', 'r', ?, ?)",
                UUID.randomUUID().toString(), attractionId, userId, now, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ata_parent
        String replyId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attraction_comments (id, attractionId, userId, parentCommentId, content, createdAt, updatedAt)"
                + " VALUES (?, ?, ?, ?, 'reply', ?, ?)", replyId, attractionId, userId, topId, now, now);
        jdbc.update("UPDATE attraction_comments SET deletedAt = ? WHERE id = ?", now, topId);
        assertThat(jdbc.queryForObject("SELECT deletedAt IS NOT NULL FROM attraction_comments WHERE id = ?",
                Boolean.class, topId)).isTrue();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM attraction_comments WHERE id = ?", topId))
                .isInstanceOf(DataIntegrityViolationException.class); // 自引用 FK RESTRICT，同 V20 两趟删收尾

        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_favorites'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("userId:char(36):NO", "attractionId:char(36):NO", "createdAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_favorites WHERE Key_name = 'PRIMARY'"))
                .as("复合 PK (userId, attractionId) 即一人一收藏").extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "attractionId");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_favorites WHERE Key_name = 'idx_af_user'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "createdAt");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt)"
                + " VALUES ('no-such-user', ?, ?)", attractionId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ataf_user
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt)"
                + " VALUES (?, 'no-such-attraction', ?)", userId, now))
                .isInstanceOf(DataIntegrityViolationException.class); // fk_ataf_attraction
        jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt) VALUES (?, ?, ?)",
                userId, attractionId, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_favorites (userId, attractionId, createdAt)"
                + " VALUES (?, ?, ?)", userId, attractionId, now))
                .isInstanceOf(DuplicateKeyException.class);

        // FK 全 RESTRICT：清明细后景点才删得动
        assertThatThrownBy(() -> jdbc.update("DELETE FROM attractions WHERE id = ?", attractionId))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("DELETE FROM attraction_favorites WHERE userId = ?", userId);
        jdbc.update("DELETE FROM attraction_comments WHERE attractionId = ? AND parentCommentId IS NOT NULL", attractionId);
        jdbc.update("DELETE FROM attraction_comments WHERE attractionId = ?", attractionId);
        jdbc.update("DELETE FROM attractions WHERE id = ?", attractionId);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }

    /**
     * add-spot-ranking-page-and-api tasks 1.1（design D2）：V23 给 attractions 加可空
     * DECIMAL(2,1) rating 与 (status, rating DESC) 榜单索引——漏列即 NULL，不做假评分回填。
     */
    @Test
    void attractionRatingColumnAndIndexInPlace() {
        assertThat(jdbc.queryForMap("SELECT COLUMN_TYPE AS type, IS_NULLABLE AS nullable"
                        + " FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = 'attractions' AND COLUMN_NAME = 'rating'"))
                .as("V23 可空 1 位小数评分列")
                .containsEntry("type", "decimal(2,1)").containsEntry("nullable", "YES");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attractions WHERE Key_name = 'idx_attr_rating'"))
                .as("高分榜读键 (status, rating DESC)")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("status", "rating");

        LocalDateTime now = LocalDateTime.now();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, createdAt, updatedAt)"
                        + " VALUES (?, 'Rating Attr', 'rating-attr', 'CN-BJ', ?, ?)", id, now, now);
        assertThat(jdbc.queryForObject("SELECT rating FROM attractions WHERE id = ?", Object.class, id)).isNull();
        jdbc.update("UPDATE attractions SET rating = 4.8 WHERE id = ?", id);
        assertThat(jdbc.queryForObject("SELECT rating FROM attractions WHERE id = ?", java.math.BigDecimal.class, id))
                .isEqualByComparingTo("4.8");
        assertThatThrownBy(() -> jdbc.update("UPDATE attractions SET rating = 10.0 WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class); // DECIMAL(2,1) 上限 9.9
        jdbc.update("DELETE FROM attractions WHERE id = ?", id);
    }

    /** add-user-module tasks 1.1：V25 个人资料/通知/私信五张数据面，含 FK RESTRICT 与规范化用户对 UNIQUE。 */
    @Test
    void userModuleSchemaAndConstraintsInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'users'"
                        + " AND COLUMN_NAME IN ('nickname','bio','avatarUrl') ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("nickname:varchar(40):YES", "bio:varchar(300):YES", "avatarUrl:varchar(500):YES");
        assertThat(jdbc.queryForList("SHOW INDEX FROM user_interest_tags WHERE Key_name = 'PRIMARY'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userId", "tagSlug");
        assertThat(jdbc.queryForList("SHOW INDEX FROM dm_conversations WHERE Key_name = 'uq_dmc_pair'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("userA", "userB");
        assertThat(jdbc.queryForList("SHOW INDEX FROM notifications WHERE Key_name = 'idx_notif_inbox'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("recipientId", "readAt", "createdAt", "id");
        assertThat(jdbc.queryForList("SHOW INDEX FROM dm_messages WHERE Key_name = 'idx_dm_conv'"))
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("conversationId", "createdAt", "id");

        LocalDateTime now = LocalDateTime.now();
        String a = UUID.randomUUID().toString();
        String b = UUID.randomUUID().toString();
        insertUser(a, "um-a@x.com");
        insertUser(b, "um-b@x.com");
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, 'Museums', 'museums')", UUID.randomUUID().toString());
        jdbc.update("INSERT INTO user_interest_tags (userId, tagSlug, createdAt) VALUES (?, 'museums', ?)", a, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO user_interest_tags (userId, tagSlug, createdAt)"
                + " VALUES (?, 'no-such-tag', ?)", a, now)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("INSERT INTO notifications (id, recipientId, actorId, type, targetType, targetId, createdAt)"
                        + " VALUES (?, ?, ?, 'POST_VOTE', 'post', ?, ?)",
                UUID.randomUUID().toString(), a, b, b, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO notifications (id, recipientId, actorId, type, targetType,"
                + " targetId, createdAt) VALUES (?, ?, ?, 'BOGUS', 'post', ?, ?)",
                UUID.randomUUID().toString(), a, b, b, now)).isInstanceOf(DataIntegrityViolationException.class);
        String conv = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO dm_conversations (id, userA, userB, createdAt) VALUES (?, ?, ?, ?)", conv, a, b, now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO dm_conversations (id, userA, userB, createdAt)"
                + " VALUES (?, ?, ?, ?)", UUID.randomUUID().toString(), a, b, now))
                .isInstanceOf(DuplicateKeyException.class);
        String msg = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO dm_messages (id, conversationId, senderId, body, createdAt)"
                        + " VALUES (?, ?, ?, 'hello', ?)", msg, conv, a, now);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM dm_conversations WHERE id = ?", conv))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("DELETE FROM dm_messages WHERE id = ?", msg);
        jdbc.update("DELETE FROM dm_conversations WHERE id = ?", conv);
        jdbc.update("DELETE FROM notifications WHERE recipientId = ?", a);
        jdbc.update("DELETE FROM user_interest_tags WHERE userId = ?", a);
        jdbc.update("DELETE FROM tags WHERE slug = 'museums'");
        jdbc.update("DELETE FROM users WHERE id IN (?, ?)", a, b);
    }

    /**
     * expand-rag-knowledge-base tasks 1.1：V26——index_outbox / doc_embeddings 两表 sourceType ENUM
     * 加宽至四值（新增 attraction/article），doc_embeddings 紧邻 embedding 之后加 dimension
     * SMALLINT UNSIGNED NOT NULL（维度守卫的数据面）。ENUM 加宽只扩取值域、旧行语义零变化。
     */
    @Test
    void ragIndexEnumWidenedAndDimensionColumnInPlace() {
        String outboxType = jdbc.queryForObject("SELECT COLUMN_TYPE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'index_outbox'"
                        + " AND COLUMN_NAME = 'sourceType'", String.class);
        assertThat(outboxType).isEqualTo("enum('guide','card','attraction','article')");
        String embType = jdbc.queryForObject("SELECT COLUMN_TYPE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doc_embeddings'"
                        + " AND COLUMN_NAME = 'sourceType'", String.class);
        assertThat(embType).isEqualTo("enum('guide','card','attraction','article')");

        // dimension：紧邻 embedding 之后、SMALLINT UNSIGNED NOT NULL（换模型即靠它把静默错乱改成显式降级）
        long embPos = jdbc.queryForObject("SELECT ORDINAL_POSITION FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doc_embeddings'"
                        + " AND COLUMN_NAME = 'embedding'", Long.class);
        assertThat(jdbc.queryForMap("SELECT ORDINAL_POSITION AS pos, COLUMN_TYPE AS type, IS_NULLABLE AS nullable"
                        + " FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'doc_embeddings'"
                        + " AND COLUMN_NAME = 'dimension'"))
                .as("dimension 紧跟 embedding，SMALLINT UNSIGNED NOT NULL")
                .containsEntry("pos", embPos + 1)
                .containsEntry("type", "smallint unsigned")
                .containsEntry("nullable", "NO");

        // 四值 ENUM 实际可写：outbox 塞 attraction/article 不再撞 1265 Data truncated
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, updatedAt)"
                + " VALUES ('attraction', ?, 'UPSERT', 1, ?)", UUID.randomUUID().toString(), now);
        jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, updatedAt)"
                + " VALUES ('article', ?, 'UPSERT', 1, ?)", UUID.randomUUID().toString(), now);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO index_outbox (sourceType, sourceId, op, version, updatedAt)"
                        + " VALUES ('bogus', ?, 'UPSERT', 1, ?)", UUID.randomUUID().toString(), now))
                .isInstanceOf(DataIntegrityViolationException.class); // ENUM 仍拒未知值
        jdbc.update("DELETE FROM index_outbox WHERE sourceType IN ('attraction','article')");
    }

    /**
     * add-attraction-fact-collection tasks 1.1（design D1/D3）：V27 候选事实表——
     * ①采集结果只能落这张表（业务表零新列，故这里同时钉"零 ALTER"）；
     * ②{@code UNIQUE(snapshotSha)} 是幂等唯一判据（S13.4），不是"先查后插"；
     * ③{@code attractionId} 可空 + FK SET NULL：未对齐候选是合法态，景点被删时证据不该卡住删除。
     */
    @Test
    void attractionFactsTableAndZeroBusinessColumnChangeInPlace() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_facts'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly(
                        "id:char(36):NO",
                        "attractionId:char(36):YES",
                        "sourceKind:enum('official','ota','manual'):NO",
                        "sourceUrl:varchar(500):NO",
                        "sourceTitle:varchar(120):YES",
                        "listDate:date:YES",
                        "capturedAt:datetime(3):NO",
                        "userAgentNote:varchar(200):YES",
                        "snapshotPath:varchar(255):NO",
                        "snapshotSha:char(64):NO",
                        "extractor:varchar(60):NO",
                        "payloadJson:json:NO",
                        "status:enum('pending','accepted','rejected','auto_applied','auto_skipped'):NO",
                        "rejectReason:varchar(200):YES",
                        "appliedFields:json:YES",
                        "appliedAt:datetime(3):YES",
                        "decidedBy:char(36):YES",
                        "createdAt:datetime(3):NO",
                        "updatedAt:datetime(3):NO");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_facts WHERE Key_name = 'uq_fact_snapshot'"))
                .as("内容寻址幂等键：重跑撞的就是这一把（S13.4）")
                .extracting(r -> String.valueOf(r.get("Column_name"))).containsExactly("snapshotSha");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_facts WHERE Key_name = 'idx_fact_status'"))
                .as("运营待办队列读键 (status, createdAt, id)——id 是 DDL 里的游标 tie-breaker，"
                        + "InnoDB 亦会把主键补进二级索引尾部，两者同序不可分")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("status", "createdAt", "id");

        LocalDateTime now = LocalDateTime.now();
        String attrId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                + " VALUES (?, 'Fact Attr', 'fact-attr', 'CN-BJ', 'draft', ?, ?)", attrId, now, now);
        jdbc.update("INSERT INTO attraction_facts (id, attractionId, sourceKind, sourceUrl, capturedAt,"
                        + " snapshotPath, snapshotSha, extractor, payloadJson, createdAt, updatedAt)"
                        + " VALUES (?, ?, 'official', 'https://official.test/a', ?, 'docs/collect/snapshots/a.txt',"
                        + " ?, 'manual-1', '{\"description\":{\"value\":\"x\",\"evidence\":\"x\"}}', ?, ?)",
                UUID.randomUUID().toString(), attrId, now, "0".repeat(64), now, now);
        assertThat(jdbc.queryForObject("SELECT status FROM attraction_facts WHERE attractionId = ?",
                String.class, attrId)).as("候选默认态恒 pending（D1：导入即待裁）").isEqualTo("pending");
        jdbc.update("INSERT INTO attraction_facts (id, sourceKind, sourceUrl, capturedAt, snapshotPath,"
                        + " snapshotSha, extractor, payloadJson, createdAt, updatedAt)"
                        + " VALUES (?, 'ota', 'https://ota.test/b', ?, 'docs/collect/snapshots/b.txt', ?,"
                        + " 'llm-1', '{}', ?, ?)",
                UUID.randomUUID().toString(), now, "1".repeat(64), now, now);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_facts WHERE attractionId IS NULL",
                Integer.class)).as("未对齐候选（S14.3 的输入态）是合法行").isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_facts (id, sourceKind, sourceUrl, capturedAt,"
                        + " snapshotPath, snapshotSha, extractor, payloadJson, createdAt, updatedAt)"
                        + " VALUES (?, 'official', 'https://official.test/c', ?, 'docs/collect/snapshots/c.txt', ?,"
                        + " 'manual-1', '{}', ?, ?)", UUID.randomUUID().toString(), now, "0".repeat(64), now, now))
                .isInstanceOf(DuplicateKeyException.class);  // 同快照 = 同候选，撞 UNIQUE 而不是长出第二行
        assertThatThrownBy(() -> jdbc.update("UPDATE attraction_facts SET sourceKind = 'scraped'"
                + " WHERE snapshotSha = ?", "0".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);  // 来源类别是枚举，不是自由文本
        assertThatThrownBy(() -> jdbc.update("INSERT INTO attraction_facts (id, attractionId, sourceKind, sourceUrl,"
                        + " capturedAt, snapshotPath, snapshotSha, extractor, payloadJson, createdAt, updatedAt)"
                        + " VALUES (?, 'no-such-attraction', 'official', 'https://official.test/d', ?,"
                        + " 'docs/collect/snapshots/d.txt', ?, 'manual-1', '{}', ?, ?)",
                UUID.randomUUID().toString(), now, "2".repeat(64), now, now))
                .isInstanceOf(DataIntegrityViolationException.class);  // FK：对齐过的 id 必须真存在

        // D3 的另一半：本件 SHALL NOT 给业务表加列——列集是零 ALTER 的可证伪断言（不靠人眼看 diff）
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attractions' ORDER BY COLUMN_NAME"))
                .extracting(r -> String.valueOf(r.get("COLUMN_NAME")))
                .doesNotContain("factSource", "factCapturedAt", "sourceUrl", "price", "addressZh");
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_guides' AND COLUMN_NAME = 'attractionId'"))
                .as("攻略仍只有 attractionId 一列承载归属（零新列）").hasSize(1);

        // V29（design D10 ④）：自动面终态是同一真值域的成员——不是第二列，也不是自由文本
        String firstFact = jdbc.queryForObject("SELECT id FROM attraction_facts WHERE attractionId = ?",
                String.class, attrId);
        for (String terminal : new String[] {"auto_applied", "auto_skipped"}) {
            jdbc.update("UPDATE attraction_facts SET status = ? WHERE id = ?", terminal, firstFact);
            assertThat(jdbc.queryForObject("SELECT status FROM attraction_facts WHERE id = ?", String.class, firstFact))
                    .as(terminal + " 落不了库 ⇒ 值未变的候选会按 ~19 行/周常驻人工待审队列").isEqualTo(terminal);
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE attraction_facts SET status = 'auto' WHERE id = ?", firstFact))
                .isInstanceOf(DataIntegrityViolationException.class);  // 仍是枚举，扩成员不等于放开自由文本

        // FK = SET NULL：删景点不卡删除，证据留在表里等人工重对齐
        jdbc.update("DELETE FROM attractions WHERE id = ?", attrId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_facts WHERE attractionId IS NULL",
                Integer.class)).as("SET NULL：证据不阻塞业务删除（与 V20–V22 明细表 RESTRICT 相反，理由见迁移注释）")
                .isEqualTo(2);
    }

    /**
     * add-weekly-fact-auto-refresh tasks 2.1：V28 两张表的逐列断言。
     * D9 要"每轮 × 每景点的产出结局"——历史表按 D7 只在真写入时留行，零产出轮次没有行可数，
     * 所以 stale 判据的原料只能落在独立的轮次表上；
     * D10 要 valueHash 作值级重复判定的输入，且**刻意不建唯一约束**（回滚会让同一值合法复现）。
     */
    @Test
    void autoRefreshTablesShapeMatchesDesign() {
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_field_history'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                // seq 由 V30 追加（ALTER ADD COLUMN 落在末位）：单调写入序，rollback 的"倒序"只认它
                .containsExactly("id:char(36):NO", "attractionId:char(36):NO", "field:varchar(40):NO",
                        "prevValue:json:YES", "valueHash:char(64):NO", "factId:char(36):YES",
                        "runId:varchar(40):NO", "actor:varchar(60):NO", "appliedAt:datetime(3):NO",
                        "seq:bigint:NO");

        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_field_history WHERE Key_name = 'idx_afh_target'"))
                .as("stale 侧按「某景点某字段的最近一次」取行。注意：id 在这个索引里只是让索引变宽，"
                        + "它不是同毫秒 tiebreaker——Uuid7 同毫秒内 rand_a 随机，id 序与写入序统计独立"
                        + "（V28 头部原来那句是错的，§3.6 实测更正，真正的序在 V30 的 seq）")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("attractionId", "field", "appliedAt", "id");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_field_history WHERE Key_name = 'idx_afh_run'"))
                .as("rollback {runId} 要按轮取整批历史")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("runId", "appliedAt");
        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_field_history WHERE Key_name = 'idx_afh_seq'"))
                .as("MySQL 要求 AUTO_INCREMENT 列必须被索引，否则 V30 的 ALTER 直接报错——这条键是语法义务，"
                        + "rollback 一次取整轮、不按 seq 做范围查")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("seq");
        assertThat(jdbc.queryForList("SELECT COLUMN_DEFAULT, EXTRA FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_field_history'"
                        + " AND COLUMN_NAME = 'seq'"))
                .as("单调性由 AUTO_INCREMENT 保证（不是应用层自增，两处写入口都不会漏号）")
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.get("COLUMN_DEFAULT")).isNull();
                    assertThat(String.valueOf(r.get("EXTRA"))).contains("auto_increment");
                });

        // D10：valueHash 是"值相同就不该再写一遍"的输入，不是幂等键——唯一约束会让回滚后的复现撞墙
        assertThat(jdbc.queryForList("SELECT INDEX_NAME, NON_UNIQUE FROM information_schema.STATISTICS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_field_history'"
                        + " AND COLUMN_NAME = 'valueHash'"))
                .as("valueHash 上不得出现任何索引（唯一或非唯一都不必，去重靠 D7 的值级 diff）")
                .isEmpty();

        assertThat(jdbc.queryForList("SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attraction_refresh_run'"
                        + " ORDER BY ORDINAL_POSITION"))
                .extracting(r -> r.get("COLUMN_NAME") + ":" + r.get("COLUMN_TYPE") + ":" + r.get("IS_NULLABLE"))
                .containsExactly("runId:varchar(40):NO", "attractionId:char(36):NO", "ranAt:datetime(3):NO",
                        "outcome:enum('applied','unchanged','skipped','refused'):NO",
                        "detail:varchar(200):YES", "appliedFields:int:NO", "zeroRunStreak:int:NO");

        assertThat(jdbc.queryForList("SHOW INDEX FROM attraction_refresh_run WHERE Key_name = 'PRIMARY'"))
                .as("一轮里一个景点只有一条结局（重跑 = 同轮同景点覆盖，不长出第二行）")
                .extracting(r -> String.valueOf(r.get("Column_name")))
                .containsExactly("runId", "attractionId");

        // D10 ①/§U3：既有表零改动——自动面的代价不得转嫁成业务表的新列
        assertThat(jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.COLUMNS"
                        + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'attractions' ORDER BY COLUMN_NAME"))
                .extracting(r -> String.valueOf(r.get("COLUMN_NAME")))
                .doesNotContain("stale", "lastRefreshRunId", "zeroRunStreak", "refreshOutcome");

        assertThat(flyway.migrate().migrationsExecuted)
                .as("clean→migrate 之后第二次 migrate 必须零执行（V28 不参与增量重放，也不留失败项）")
                .isZero();
    }
}
