package com.myfirstproject.backend.post;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * articles 侧按篇批量聚合的统一投影：一行 = 一个 {@code articleId} 的计数（design D7）。
 *
 * <p>与 {@code community/PostCount} 是同一模式的两个具现，刻意不合并：合并要把 posts 侧三条
 * 已归档 SQL 的列别名改成中性词，那是跨能力的命名裁决，不该夹带在一次功能变更里；
 * 两份并列登记为已知重复（proposal「不做什么」段）。
 *
 * <p>与判例同款的两个约束：{@code GROUP BY} 只对"至少有一行明细"的文章出行，没参与面的文章
 * 在这里是<b>缺席</b>而不是 0，补 0 交给读面（{@link #orZero}）——契约要求计数是数字、不缺键
 * （spec S7.2），但把 0 造在 SQL 侧要给每张表补一份 LEFT JOIN，换一个 {@code map.get} 不值当。
 */
public interface ArticleCount {

    String getArticleId();

    long getCnt();

    /** 聚合成 map；GROUP BY 保证同一 articleId 不出两行。 */
    static Map<String, Long> asMap(List<ArticleCount> rows) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (ArticleCount row : rows) {
            counts.put(row.getArticleId(), row.getCnt());
        }
        return counts;
    }

    /** 缺席即 0：spec R7 要求三个键恒为数字，不是缺键、不是 null。 */
    static long orZero(Map<String, Long> counts, String articleId) {
        return counts.getOrDefault(articleId, 0L);
    }
}
