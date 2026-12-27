package com.myfirstproject.backend.home;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** refine-ranking-cache-ttl-and-eviction 1.1/1.2：Redis 命中/5 分钟回填/主动清除的纯服务单测。 */
class RankingCacheServiceTest {

    private static final String KEY = "spot:ranking:heat";

    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private ValueOperations<String, String> ops = mock(ValueOperations.class);
    private SpotService spotService;
    private BlockCache fallback;
    private RankingCacheService cache;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        spotService = mock(SpotService.class);
        fallback = mock(BlockCache.class);
        cache = new RankingCacheService(redis, new ObjectMapper(), spotService, fallback, true, 300);
    }

    private static Map<String, Object> item() {
        return Map.of("attractionId", "a-1", "slug", "the-forbidden-city",
                "nameEn", "The Forbidden City", "cityCode", "CN-BJ");
    }

    @Test
    void redisHitReturnsWithoutCallingSpotService() {
        given(redis.opsForValue()).willReturn(ops);
        given(ops.get(KEY)).willReturn("""
                [{"attractionId":"a-1","slug":"the-forbidden-city","nameEn":"The Forbidden City","cityCode":"CN-BJ"}]
                """);

        List<Map<String, Object>> ranking = cache.getRanking("heat");

        assertThat(ranking).containsExactly(item());
        verifyNoInteractions(spotService);
    }

    @Test
    void redisMissCallsSpotServiceAndWritesFiveMinuteTtl() {
        given(redis.opsForValue()).willReturn(ops);
        given(ops.get(KEY)).willReturn(null);
        given(spotService.getRanking("heat")).willReturn(List.of(item()));

        assertThat(cache.getRanking("heat")).containsExactly(item());

        verify(spotService).getRanking("heat");
        verify(ops).set(eq(KEY), anyString(), eq(Duration.ofMinutes(5)));
    }

    @Test
    void redisReadFailureFailsOpenToSpotService() {
        given(redis.opsForValue()).willReturn(ops);
        willThrow(new RedisConnectionFailureException("6379 unavailable")).given(ops).get(KEY);
        given(spotService.getRanking("heat")).willReturn(List.of(item()));

        assertThat(cache.getRanking("heat")).containsExactly(item());
        verify(spotService).getRanking("heat");
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void redisWriteFailureStillReturnsRanking() {
        given(redis.opsForValue()).willReturn(ops);
        given(ops.get(KEY)).willReturn(null);
        given(spotService.getRanking("heat")).willReturn(List.of(item()));
        willThrow(new RedisConnectionFailureException("write failed"))
                .given(ops).set(eq(KEY), anyString(), any(Duration.class));

        assertThat(cache.getRanking("heat")).containsExactly(item());
    }

    @Test
    void evictDeletesRedisKeyAndLocalFallback() {
        cache.evict("heat");

        verify(redis).delete(KEY);
        verify(fallback).evict(KEY);
    }

    @Test
    void evictRedisFailureDoesNotThrow() {
        willThrow(new RedisConnectionFailureException("6379 unavailable")).given(redis).delete(KEY);

        cache.evict("heat");

        verify(fallback).evict(KEY);
    }

    @Test
    void unknownTypeRejectedBeforeAnyIo() {
        assertThatThrownBy(() -> cache.getRanking("heat;DEL"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cache.evict("bad type"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(redis, spotService, fallback);
    }
}
