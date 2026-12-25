package com.myfirstproject.backend.mail;

import java.time.Duration;
import java.util.Locale;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-account-security R12 / tasks 3.1：发信通道抽象与两种实现。
 * 默认（测试与本地，均无 spring.mail.host）必须落到日志通道——本机没有 SMTP，
 * 验证链接只有出现在日志里，本地才可能人工完成验证；同时该通道是 R8 白名单的观测点：
 * 日志行必须含一次性链接，且不得出现口令字段或哈希值。
 */
class MailSenderTest extends AbstractIntegrationTest {

    @Autowired
    MailSender mailSender;

    @Test
    @DisplayName("默认上下文（无 spring.mail.host）选到 LogMailSender")
    void defaultChannelIsLogSender() {
        assertThat(mailSender).isInstanceOf(LogMailSender.class);
    }

    @Test
    @DisplayName("日志通道：链接进日志、口令字段不进日志（R8）")
    void logChannelLogsLinkOnly() {
        Logger logger = (Logger) LoggerFactory.getLogger(LogMailSender.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String link = "http://localhost:3000/verify-email?token=" + "a".repeat(64);
            mailSender.send(MailSender.VerificationMail.forVerification(
                    "log-channel@x.com", link, Duration.ofMinutes(30)));

            String logged = appender.list.stream()
                    .map(e -> e.getFormattedMessage())
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(logged).contains(link).contains("log-channel@x.com");
            assertThat(logged.toLowerCase(Locale.ROOT))
                    .doesNotContain("password")
                    .doesNotContain("passwordhash")
                    .doesNotContain("tokenhash")
                    .doesNotContain("$argon2id$");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    @DisplayName("SMTP 通道：VerificationMail → SimpleMailMessage 逐字段映射（含 from）")
    void smtpChannelMapsMailToSimpleMessage() {
        String link = "https://app.example.com/verify-email?token=" + "b".repeat(64);
        MailSender.VerificationMail mail =
                MailSender.VerificationMail.forVerification("smtp@x.com", link, Duration.ofMinutes(30));

        SimpleMailMessage message = SmtpMailSender.message(mail, "no-reply@example.com");
        assertThat(message.getFrom()).isEqualTo("no-reply@example.com");
        assertThat(message.getTo()).containsExactly("smtp@x.com");
        assertThat(message.getSubject()).isEqualTo(mail.subject());
        assertThat(message.getText()).isEqualTo(mail.body());
    }

    @Test
    @DisplayName("渲染：链接在正文出现恰一次，TTL 与主题非空")
    void verificationMailRendersLinkOnce() {
        String link = "http://localhost:3000/verify-email?token=deadbeef";
        MailSender.VerificationMail mail =
                MailSender.VerificationMail.forVerification("render@x.com", link, Duration.ofMinutes(30));

        assertThat(mail.to()).isEqualTo("render@x.com");
        assertThat(mail.subject()).isNotBlank();
        assertThat(mail.body()).contains("30");
        assertThatOccurrences(mail.body(), link, 1);
    }

    private static void assertThatOccurrences(String haystack, String needle, int expected) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            count++;
        }
        assertThat(count).as("%s 出现次数", needle).isEqualTo(expected);
    }
}
