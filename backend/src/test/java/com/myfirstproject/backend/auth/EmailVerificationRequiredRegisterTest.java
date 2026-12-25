package com.myfirstproject.backend.auth;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-account-security R12 / tasks 3.5 + S12.7：{@code EMAIL_VERIFICATION_REQUIRED=true} 分支。
 *
 * <p>开关在构造期注入（启动期语义），所以只能独立上下文——用 {@code @TestPropertySource} 而不是
 * 运行时改 Environment：后者会让同一个进程里"一半请求走 A 语义一半走 B"，测出来的不是任何一种部署形态。
 * 反方向的默认路径由 {@code AuthRegisterTest} S1.1 零修改保持绿（S12.6），两侧都有锁。
 */
@TestPropertySource(properties = "app.email-verification.required=true")
class EmailVerificationRequiredRegisterTest extends AbstractIntegrationTest {

    private static final String REGISTER = "/api/v1/auth/register";
    private static final String SEND = "/api/v1/auth/email-verification/send";
    private static final String VERIFY = "/api/v1/auth/email-verification/verify";
    private static final String MAIL_LOGGER = "com.myfirstproject.backend.mail.LogMailSender";
    private static final Pattern LINK_TOKEN = Pattern.compile("[?&]token=([0-9a-f]{64})");
    private static final String PASSWORD = "correct-horse-9";

    /** 在发信日志的包裹下执行一次调用，同时拿到响应与本次发信产生的日志行。 */
    private record Call(Resp response, List<String> mailLog) {}

    private Call callCapturingMail(Callable<Resp> action) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(MAIL_LOGGER);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Resp response = action.call();
            return new Call(response, appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private static String tokenIn(List<String> mailLog) {
        String joined = String.join("\n", mailLog);
        Matcher m = LINK_TOKEN.matcher(joined);
        assertThat(m.find()).as("日志里应有一次性链接：%s", joined).isTrue();
        String token = m.group(1);   // 必须在第二次 find 之前取值：find 失败会清空 matcher 结果（group 抛 No match found）
        assertThat(m.find()).as("一次注册只应发一封信：%s", joined).isFalse();
        return token;
    }

    @Test
    @DisplayName("S12.7 注册：201 但响应无 token 键、状态 email_unverified、自动发一次链接")
    void registerCreatesPendingAccountAndSendsOnce() throws Exception {
        Call call = callCapturingMail(() -> sendBody("POST", REGISTER,
                "{\"email\":\"switch-on@x.com\",\"password\":\"" + PASSWORD + "\"}"));

        assertThat(call.response().status()).as("body=%s", call.response().body()).isEqualTo(201);
        var body = json(call.response().body());
        assertThat(body.path("user").path("id").asText()).isNotBlank();
        assertThat(body.has("accessToken")).as("待验证注册不得签发 access").isFalse();
        assertThat(body.has("refreshToken")).as("待验证注册不得签发 refresh").isFalse();

        String userId = body.path("user").path("id").asText();
        record State(String status, String emailVerifiedAt) {}
        State state = jdbc.query("SELECT status, emailVerifiedAt FROM users WHERE id = ?",
                (rs, i) -> new State(rs.getString("status"), rs.getString("emailVerifiedAt")), userId).get(0);
        assertThat(state.status()).isEqualTo("email_unverified");
        assertThat(state.emailVerifiedAt()).isNull();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM email_verifications WHERE userId = ? AND consumedAt IS NULL",
                Integer.class, userId)).isEqualTo(1);
        String token = tokenIn(call.mailLog());
        assertThat(jdbc.queryForObject("SELECT tokenHash FROM email_verifications WHERE userId = ?", String.class, userId))
                .isEqualTo(EmailVerificationService.sha256Hex(token));
    }

    @Test
    @DisplayName("S12.7 + tasks 3.5：待验证存量邮箱重复注册仍 409，不降级成 201 假成功")
    void duplicateEmailStillConflictsWhenUnverified() throws Exception {
        var first = sendBody("POST", REGISTER, "{\"email\":\"dup-pending@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(first.status()).isEqualTo(201);

        var second = sendBody("POST", REGISTER, "{\"email\":\"dup-pending@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(second.status()).as("body=%s", second.body()).isEqualTo(409);
        assertThat(json(second.body()).path("code").asText()).isEqualTo("EMAIL_TAKEN");
        // 状态没被"假成功"改写
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = ?", String.class, "dup-pending@x.com"))
                .isEqualTo("email_unverified");
    }

    @Test
    @DisplayName("开关开启后的完整闭环：注册→（日志取链接）verify→login 200；期间 login/send 均被闸门拦住")
    void verificationClosesTheLoop() throws Exception {
        Call call = callCapturingMail(() -> sendBody("POST", REGISTER,
                "{\"email\":\"close-loop@x.com\",\"password\":\"" + PASSWORD + "\"}"));
        assertThat(call.response().status()).isEqualTo(201);
        String token = tokenIn(call.mailLog());

        // 没有会话：login 403、send 401（它需要 access），只有匿名 verify 是出口
        var loginBefore = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"close-loop@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(loginBefore.status()).isEqualTo(403);
        assertThat(json(loginBefore.body()).path("code").asText()).isEqualTo("EMAIL_UNVERIFIED");
        assertThat(sendBody("POST", SEND, "{}").status()).isEqualTo(401);

        var verify = sendBody("POST", VERIFY, "{\"token\":\"" + token + "\"}");
        assertThat(verify.status()).as("body=%s", verify.body()).isEqualTo(204);

        var loginAfter = sendBody("POST", "/api/v1/auth/login",
                "{\"email\":\"close-loop@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(loginAfter.status()).as("body=%s", loginAfter.body()).isEqualTo(200);
        assertThat(json(loginAfter.body()).path("accessToken").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = ?", String.class, "close-loop@x.com"))
                .isEqualTo("active");
    }
}
