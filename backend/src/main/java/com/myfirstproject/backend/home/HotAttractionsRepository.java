package com.myfirstproject.backend.home;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * home spec §3.2 榜单聚合 SQL 的唯一出口——也是"查询计数器"的 mock 接缝
 * （A-缓存：并发 100 请求窗口内 ≤1 次）。UTC 日历日窗口由 UTC_DATE() 保证（S3.4）。
 */
@Repository
public class HotAttractionsRepository {

    private final JdbcTemplate jdbc;

    public HotAttractionsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> rank() {
        return jdbc.queryForList("""
                SELECT s.targetId AS attractionId, a.slug, a.nameEn, a.cityCode, SUM(s.pv) AS pv7
                FROM page_view_stats s JOIN attractions a ON a.id = s.targetId AND a.status='published'
                WHERE s.targetType='attraction' AND s.date >= UTC_DATE() - INTERVAL 6 DAY
                GROUP BY s.targetId, a.slug, a.nameEn, a.cityCode
                ORDER BY pv7 DESC, a.nameEn ASC LIMIT 10""");
    }
}
