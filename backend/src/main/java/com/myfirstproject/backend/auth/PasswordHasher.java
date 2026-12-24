package com.myfirstproject.backend.auth;

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Argon2id 口令散列（account spec R2/S2.2）：
 * - Spring Security defaultsForSpringSecurity_v5_8 参数（id 版本、16MiB 内存、2 迭代），
 *   编码串 `$argon2id$v=...$m=...,t=...,p=...$salt$hash` 长度 <255，满足 users.passwordHash；
 * - dummyVerify()：email 不存在路径必须执行的等开销校验（抹平枚举时间差，spec S2.2 单测断言点）；
 * - 明文永不落日志（本类无任何日志）。
 */
@Component
public class PasswordHasher {

    private final Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();

    /** 预计算的固定假散列（首次调用时生成一次），使未知 email 路径消耗与真实校验同级的算力。 */
    private volatile String dummyHash;

    public String hash(String rawPassword) {
        return encoder.encode(rawPassword);
    }

    public boolean verify(String rawPassword, String encoded) {
        return encoder.matches(rawPassword, encoded);
    }

    /** 恒定执行的 dummy 校验：返回值永远不被使用，存在的意义就是烧掉等量时间。 */
    public void dummyVerify(String rawPassword) {
        String h = dummyHash;
        if (h == null) {
            synchronized (this) {
                if (dummyHash == null) {
                    dummyHash = encoder.encode("timing-equalizer-dummy-password");
                }
                h = dummyHash;
            }
        }
        encoder.matches(rawPassword, h);
    }
}
