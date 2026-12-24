package com.myfirstproject.backend.support;

import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** tasks 1.1/2.1 验证：V1/V2 空库可重放（基座已 clean→migrate）+ email 唯一且 collation 大小写不敏感 + 三级 FK 生效。 */
class SchemaMigrationTest extends AbstractIntegrationTest {

    private void insertUser(String id, String email) {
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO users (id, email, passwordHash, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)",
                id, email, "$argon2id$x$y$stub", now, now);
    }

    @Test
    void migrationsAppliedFromEmptyDatabase() {
        assertThat(flyway.info().applied()).extracting(i -> i.getVersion().getVersion()).containsExactly("1", "2");
        assertThat(flyway.info().pending()).isEmpty(); // 全部成功落库，无待执行/失败残项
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
}
