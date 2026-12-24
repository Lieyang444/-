package com.myfirstproject.backend.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 16B：Argon2id 编码格式 / 验证 / 盐随机 / dummy 恒定路径不抛错。 */
class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void encodesArgon2IdWithinColumnBudget() {
        String encoded = hasher.hash("correct horse battery staple");
        assertThat(encoded).startsWith("$argon2id$");
        assertThat(encoded).hasSizeLessThanOrEqualTo(255); // users.passwordHash VARCHAR(255)
    }

    @Test
    void verifiesCorrectAndRejectsWrong() {
        String encoded = hasher.hash("p@ssw0rd-12345678");
        assertThat(hasher.verify("p@ssw0rd-12345678", encoded)).isTrue();
        assertThat(hasher.verify("P@SSWORD-12345678", encoded)).isFalse();
    }

    @Test
    void samePasswordProducesDifferentHashesDueToSalt() {
        assertThat(hasher.hash("same-password-xyz")).isNotEqualTo(hasher.hash("same-password-xyz"));
    }

    @Test
    void dummyVerifyRunsRepeatedlyWithoutError() {
        hasher.dummyVerify("anything"); // 首次触发 dummy 散列生成
        hasher.dummyVerify("anything"); // 复用缓存
    }
}
