package com.myfirstproject.backend.mail;

import java.time.Duration;

/**
 * 发信通道抽象（add-account-security R12）：业务侧只管"把一封验证邮件交出去"，
 * 不关心它是经 SMTP 真发还是只写进日志。两种实现的选择见 {@link MailConfig}。
 *
 * <p>与 Spring 的 {@code org.springframework.mail.MailSender} 无关：本接口只有一个业务动作，
 * 好让"本机无 SMTP"与"生产有 SMTP"共用同一条业务链路（{@code MailSenderTest} 锁两侧）。
 * 验证链接 MUST NOT 出现在 HTTP 响应体里（R12），本接口是它唯一的出口。
 */
public interface MailSender {

    void send(VerificationMail mail);

    /** 一封信的渲染结果：收件人 + 主题 + 纯文本正文。渠道实现不得再往里塞别的字段（R8 白名单）。 */
    record VerificationMail(String to, String subject, String body) {

        private static final String SUBJECT = "Verify your email address";

        /**
         * 唯一的正文模板（日志通道与 SMTP 通道因此必然渲染出同一份内容）。
         * ttl 由调用方（凭据的签发者）传入，避免这里再抄一遍 TTL 数值造成两处漂移。
         */
        public static VerificationMail forVerification(String to, String link, Duration ttl) {
            String body = """
                    Verify this email address to finish setting up your account.

                    %s

                    The link works once and expires in %d minutes. If you didn't ask for it, you can ignore this message.
                    """.formatted(link, Math.max(1, ttl.toMinutes()));
            return new VerificationMail(to, SUBJECT, body);
        }
    }
}
