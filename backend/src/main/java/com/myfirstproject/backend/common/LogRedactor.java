package com.myfirstproject.backend.common;

import java.util.regex.Pattern;

/** R8/S8.4：日志与诊断文本脱敏，禁止凭据字段与 Argon2id 编码串/盐/验证码进入日志。 */
public final class LogRedactor {

    private static final Pattern KV = Pattern.compile(
            "(?i)\\b(password[_]?hash|salt|verification[_]?code)\\s*[=:]\\s*[^\\s,;\\}\\]" + "\"" + "']*");
    // Argon2id 编码串内含逗号分段（m=…,t=…,p=…$salt$hash），须整串吞掉而非止于首个逗号
    private static final Pattern ARGON2 = Pattern.compile("\\$argon2[a-z$][^\\s;\\}\\]" + "\"" + "']*");
    private static final Pattern FIELD_NAME = Pattern.compile(
            "(?i)\\b(password[_]?hash|salt|verification[_]?code)\\b");

    private LogRedactor() {}

    public static String redact(String text) {
        if (text == null) return "";
        String out = ARGON2.matcher(text).replaceAll("[REDACTED]");
        out = KV.matcher(out).replaceAll("[REDACTED]");
        return FIELD_NAME.matcher(out).replaceAll("[REDACTED]");
    }
}
