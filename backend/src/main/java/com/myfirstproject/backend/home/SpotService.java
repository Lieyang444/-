package com.myfirstproject.backend.home;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

/**
 * 景点排行榜入口（cache-spot-ranking-with-redis tasks 1.2）：自身不查数据库，
 * 全部委托 RankingCacheService 决定走 Redis 还是回源 MySQL。
 */
@Service
public class SpotService {

    private final RankingCacheService rankingCache;

    public SpotService(RankingCacheService rankingCache) {
        this.rankingCache = rankingCache;
    }

    public List<Map<String, Object>> getRanking(String type) {
        return rankingCache.getRanking(type);
    }
}
