package com.myfirstproject.backend.common;

import java.util.regex.Pattern;

/**
 * R8/S8.4 + harden-backend-for-public-launch R8（M-8）：日志与诊断文本脱敏。
 * 禁止凭据字段、Argon2id 编码串/盐/验证码、Bearer 令牌进入日志。
 *
 * <p>判据是"一律掩码键后取值"，调用侧不必记得先脱敏——但整栈仍不得直交日志框架
 * （栈行可能带 JDBC SQL/参数），见 design D9 的七处降级分支。
 */
public final class LogRedactor {

    /** 键表：既有三键 + M-8 新增七键；长名排在 token/password 前以免只截半截。 */
    private static final String KEYS = "password[_]?hash|salt|verification[_]?code"
            + "|password|passwd|email|access[_]?token|refresh[_]?token|token|authorization";

    private static final Pattern KV = Pattern.compile(
            "(?i)\\b(" + KEYS + ")\\s*[=:]\\s*[^\\s,;\\}\\]" + "\"" + "']*");
    // Argon2id 编码串内含逗号分段（m=…,t=…,p=…$salt$hash），须整串吞掉而非止于首个逗号
    private static final Pattern ARGON2 = Pattern.compile("\\$argon2[a-z$][^\\s;\\}\\]" + "\"" + "']*");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern FIELD_NAME = Pattern.compile("(?i)\\b(" + KEYS + ")\\b");

    private LogRedactor() {}

    public static String redact(String text) {
        if (text == null) return "";
        String out = ARGON2.matcher(text).replaceAll("[REDACTED]");
        out = BEARER.matcher(out).replaceAll("[REDACTED]");
        out = KV.matcher(out).replaceAll("[REDACTED]");
        return FIELD_NAME.matcher(out).replaceAll("[REDACTED]");
    }
}
