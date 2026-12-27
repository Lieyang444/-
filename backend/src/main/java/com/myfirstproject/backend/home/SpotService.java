package com.myfirstproject.backend.home;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

/**
 * 景点排行榜原查库层（refine-ranking-cache-ttl-and-eviction tasks 1.1）：
 * 只查 MySQL（SQL 唯一出口 HotAttractionsRepository.rank()）并做公开四键投影，
 * 不感知 Redis；由 RankingCacheService 在缓存未命中时调用。
 */
@Service
public class SpotService {

    public static final String TYPE_HEAT = "heat";

    private final HotAttractionsRepository hotAttractions;

    public SpotService(HotAttractionsRepository hotAttractions) {
        this.hotAttractions = hotAttractions;
    }

    public static void validateType(String type) {
        if (!TYPE_HEAT.equals(type)) {
            throw new IllegalArgumentException("invalid ranking type: " + type);
        }
    }

    /** home S3.1 公开四键投影：pv7 不外泄。 */
    public List<Map<String, Object>> getRanking(String type) {
        validateType(type);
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
