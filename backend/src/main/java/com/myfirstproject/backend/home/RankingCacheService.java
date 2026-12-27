package com.myfirstproject.backend.home;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 景点排行榜缓存单源（cache-spot-ranking-with-redis）：key = {@code spot:ranking:{type}}。
 * Redis 优先（命中零 MySQL）；miss/fail-open 均由进程内 homeRankCache 单飞回源 DB，
 * 保持 home S3.2 的 single-flight + serve-stale 语义。仅缓存/返回公开四键（不含 pv7）。
 */
@Service
public class RankingCacheService {

    private static final Logger log = LoggerFactory.getLogger(RankingCacheService.class);
    public static final String KEY_PREFIX = "spot:ranking:";
    private static final Pattern TYPE = Pattern.compile("^[a-z0-9_-]{1,32}$");
    private static final TypeReference<List<Map<String, Object>>> LIST_TYPE = new TypeReference<>() {};

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final HotAttractionsRepository hotAttractions;
    private final BlockCache fallback;
    private final boolean redisEnabled;
    private final Duration ttl;

    public RankingCacheService(StringRedisTemplate redis, ObjectMapper json,
            HotAttractionsRepository hotAttractions,
            @Qualifier("homeRankCache") BlockCache fallback,
            @Value("${app.ranking.redis-enabled:true}") boolean redisEnabled,
            @Value("${app.ranking.ttl-seconds:3600}") long ttlSeconds) {
        this.redis = redis;
        this.json = json;
        this.hotAttractions = hotAttractions;
        this.fallback = fallback;
        this.redisEnabled = redisEnabled;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    /** 先查 Redis；未命中或 Redis 异常时由进程内缓存决定回源 DB 与写回。 */
    public List<Map<String, Object>> getRanking(String type) {
        if (type == null || !TYPE.matcher(type).matches()) {
            throw new IllegalArgumentException("invalid ranking type: " + type);
        }
        String key = KEY_PREFIX + type;
        if (redisEnabled) {
            try {
                String cached = redis.opsForValue().get(key);
                if (cached != null) {
                    return json.readValue(cached, LIST_TYPE);
                }
            } catch (RuntimeException ex) {
                log.warn("ranking redis read failed, falling back to local cache key={}", key, ex);
                return fallback.get(key, this::loadFromDb); // 读都不通，不再尝试写
            }
            List<Map<String, Object>> loaded = fallback.get(key, this::loadFromDb);
            try {
                redis.opsForValue().set(key, json.writeValueAsString(loaded), ttl);
            } catch (RuntimeException ex) {
                log.warn("ranking redis write failed key={}", key, ex);
            }
            return loaded;
        }
        return fallback.get(key, this::loadFromDb);
    }

    /** home S3.1 公开四键投影：pv7 既不进 Redis，也不出 API。 */
    private List<Map<String, Object>> loadFromDb() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : hotAttractions.rank()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("attractionId", row.get("attractionId"));
            item.put("slug", row.get("slug"));
            item.put("nameEn", row.get("nameEn"));
            item.put("cityCode", row.get("cityCode"));
            items.add(item);
        }
        return items;
    }
}
