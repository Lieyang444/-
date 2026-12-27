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
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** cache-spot-ranking-with-redis 1.2：Redis 优先与 fail-open 降级的纯服务单测（无需 Redis 进程）。 */
class RankingCacheServiceTest {

    private static final String KEY = "spot:ranking:heat";

    private StringRedisTemplate redis;
    @SuppressWarnings("unchecked")
    private ValueOperations<String, String> ops = mock(ValueOperations.class);
    private HotAttractionsRepository hotAttractions;
    private ObjectMapper json;
    private BlockCache fallback;
    private RankingCacheService cache;
    private SpotService spots;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        hotAttractions = mock(HotAttractionsRepository.class);
        json = new ObjectMapper();
        fallback = new BlockCache(Duration.ofSeconds(3600));
        cache = new RankingCacheService(redis, json, hotAttractions, fallback, true, 3600);
        spots = new SpotService(cache);
    }

    private static Map<String, Object> dbRow() {
        return Map.of("attractionId", "a-1", "slug", "the-forbidden-city",
                "nameEn", "The Forbidden City", "cityCode", "CN-BJ", "pv7", 42L);
    }

    @Test
    void redisHitReturnsWithoutQueryingMysql() {
        given(redis.opsForValue()).willReturn(ops);
        given(ops.get(KEY)).willReturn("""
                [{"attractionId":"a-1","slug":"the-forbidden-city","nameEn":"The Forbidden City","cityCode":"CN-BJ"}]
                """);

        List<Map<String, Object>> ranking = spots.getRanking("heat");

        assertThat(ranking).hasSize(1);
        assertThat(ranking.get(0)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "attractionId", "a-1", "slug", "the-forbidden-city",
                "nameEn", "The Forbidden City", "cityCode", "CN-BJ"));
        verifyNoInteractions(hotAttractions);
    }

    @Test
    void redisMissLoadsDbOnceAndWritesKeyWithTtl() {
        given(redis.opsForValue()).willReturn(ops);
        java.util.concurrent.atomic.AtomicReference<String> stored = new java.util.concurrent.atomic.AtomicReference<>();
        given(ops.get(KEY)).willAnswer(inv -> stored.get());
        willAnswer(inv -> {
            stored.set(inv.getArgument(1));
            return null;
        }).given(ops).set(eq(KEY), anyString(), eq(Duration.ofSeconds(3600)));
        given(hotAttractions.rank()).willReturn(List.of(dbRow()));

        List<Map<String, Object>> first = spots.getRanking("heat");
        List<Map<String, Object>> second = spots.getRanking("heat");

        assertThat(first).isEqualTo(second);
        assertThat(first.get(0)).doesNotContainKey("pv7");
        verify(hotAttractions).rank(); // 第二次命中 Redis，零 SQL
        verify(ops).set(eq(KEY), anyString(), eq(Duration.ofSeconds(3600)));
    }

    @Test
    void redisFailureFailsOpenToLocalCache() {
        given(redis.opsForValue()).willReturn(ops);
        willThrow(new RedisConnectionFailureException("6379 unavailable")).given(ops).get(KEY);
        given(hotAttractions.rank()).willReturn(List.of(dbRow()));

        List<Map<String, Object>> ranking = spots.getRanking("heat");

        assertThat(ranking).hasSize(1);
        assertThat(ranking.get(0).get("slug")).isEqualTo("the-forbidden-city");
        verify(hotAttractions).rank();
        verify(ops, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void redisWriteFailureStillReturnsRanking() {
        given(redis.opsForValue()).willReturn(ops);
        given(ops.get(KEY)).willReturn(null);
        given(hotAttractions.rank()).willReturn(List.of(dbRow()));
        willThrow(new RedisConnectionFailureException("write failed"))
                .given(ops).set(eq(KEY), anyString(), any(Duration.class));

        assertThat(spots.getRanking("heat")).hasSize(1);
    }

    @Test
    void unknownTypeRejectedBeforeAnyIo() {
        assertThatThrownBy(() -> spots.getRanking("heat;DEL"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(redis, hotAttractions);
    }
}
