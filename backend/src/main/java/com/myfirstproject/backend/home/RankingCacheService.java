package com.myfirstproject.backend.home;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 景点排行榜缓存层（refine-ranking-cache-ttl-and-eviction）：key = {@code spot:ranking:{type}}。
 * 方法 1 getRanking：Redis 有则直接返回（零 MySQL），没有则调 SpotService 查库并写回 Redis（TTL 300s）；
 * 方法 2 evict：景点数据变化时主动删掉 Redis 那份。Redis 异常一律 fail-open 不阻断主链路。
 */
@Service
public class RankingCacheService {

    private static final Logger log = LoggerFactory.getLogger(RankingCacheService.class);
    public static final String KEY_PREFIX = "spot:ranking:";
    private static final TypeReference<List<Map<String, Object>>> LIST_TYPE = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final SpotService spotService;
    private final BlockCache fallback;
    private final boolean redisEnabled;
    private final Duration ttl;

    public RankingCacheService(StringRedisTemplate redis, ObjectMapper json, SpotService spotService,
            @Qualifier("homeRankCache") BlockCache fallback,
            @Value("${app.ranking.redis-enabled:true}") boolean redisEnabled,
            @Value("${app.ranking.ttl-seconds:300}") long ttlSeconds) {
        this.redis = redis;
        this.json = json;
        this.spotService = spotService;
        this.fallback = fallback;
        this.redisEnabled = redisEnabled;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    /** 方法 1：先查 Redis；命中直接返回，未命中调 SpotService 查库并写回 Redis（5 分钟过期）。 */
    public List<Map<String, Object>> getRanking(String type) {
        SpotService.validateType(type);
        String key = KEY_PREFIX + type;
        if (!redisEnabled) {
            return fallback.get(key, () -> spotService.getRanking(type)); // 测试隔离，保住单飞
        }
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return json.readValue(cached, LIST_TYPE);
            }
        } catch (RuntimeException ex) {
            log.warn("ranking redis read failed, falling back to SpotService key={} type={}",
                    key, ex.getClass().getSimpleName());
            return spotService.getRanking(type); // fail-open，不再尝试写
        }
        List<Map<String, Object>> loaded = spotService.getRanking(type);
        try {
            redis.opsForValue().set(key, json.writeValueAsString(loaded), ttl);
        } catch (RuntimeException ex) {
            log.warn("ranking redis write failed key={} type={}", key, ex.getClass().getSimpleName());
        }
        return loaded;
    }

    /** 方法 2：景点数据变化时清除该排行榜缓存；Redis 异常只告警不抛，不影响 admin 写。 */
    public void evict(String type) {
        SpotService.validateType(type);
        String key = KEY_PREFIX + type;
        try {
            redis.delete(key);
        } catch (RuntimeException ex) {
            log.warn("ranking redis evict failed key={} type={}", key, ex.getClass().getSimpleName());
        }
        fallback.evict(key);
    }
}
