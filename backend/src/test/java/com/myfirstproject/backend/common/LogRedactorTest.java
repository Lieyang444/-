package com.myfirstproject.backend.common;

import java.util.List;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.myfirstproject.backend.home.BlockCache;
import com.myfirstproject.backend.home.RankingCacheService;
import com.myfirstproject.backend.home.SpotService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 日志脱敏扩展与栈纪律（harden-backend-for-public-launch R8 / 体检 M-8）。
 *
 * <p>两段各测其真：①键表扩 7 键（大小写不敏感，值不留明文）；②降级分支不把 Throwable 直交日志框架
 * （用 ListAppender 断言 {@code getThrowableProxy()==null} —— 仅看格式化消息会漏掉"栈由框架另打"的情形）。
 */
class LogRedactorTest {

    @Test
    @DisplayName("S8.1 七个新键的键值全被掩码（大小写不敏感），原有三键与 Argon2 串不回退")
    void newKeysAndLegacyKeysAreMasked() {
        String messy = "password=TopSecret1 passwd=Passwd2 email=a@b.com token=Tkn3 "
                + "accessToken=Acc4 refreshToken=Ref5 Authorization: Bearer Auth6 "
                + "passwordHash=$argon2id$v=19$m=16384,t=2,p=1$salt$hash salt=Salt7 verificationCode=123456";
        String out = LogRedactor.redact(messy);

        assertThat(out)
                .doesNotContain("TopSecret1", "Passwd2", "a@b.com", "Tkn3", "Acc4", "Ref5", "Auth6",
                        "Salt7", "123456", "$argon2id$")
                .contains("[REDACTED]");
    }

    @Test
    @DisplayName("S8.2 RankingCacheService Redis 降级分支：含事件键与异常类名，零 Throwable 整栈")
    void degradedBranchLogsNoStackTrace() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenThrow(new IllegalStateException("redis down email=a@b.com"));
        SpotService spot = mock(SpotService.class);
        when(spot.getRanking("heat")).thenReturn(List.of());
        BlockCache fallback = mock(BlockCache.class);
        RankingCacheService service = new RankingCacheService(redis, JsonMapper.builder().build(), spot,
                fallback, true, 300);

        Logger logger = (Logger) LoggerFactory.getLogger(RankingCacheService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.getRanking("heat");
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).allSatisfy(event -> assertThat(event.getThrowableProxy()).as("不得把 Throwable 交日志框架").isNull());
        String lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(lines).contains("ranking redis read failed").contains("IllegalStateException")
                .doesNotContain("\tat ");
    }
}
