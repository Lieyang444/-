package com.myfirstproject.backend.community;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 按帖批量聚合的统一投影：一行 = 一个 {@code postId} 的计数（design D5）。
 *
 * <p>三张参与面表（comments / post_votes / post_favorites）共用这一个形状，调用方因此
 * 不需要为"这是评论数还是收藏数"写三个不同的转换代码——差异全部留在各自的 {@code WHERE} 里。
 *
 * <p><b>聚合行里不会有 0</b>：{@code GROUP BY} 只对"至少有一行明细"的 postId 出一行，
 * 所以没票/没收藏/没评论的帖在这里是<b>缺席</b>而不是 0。补 0 由读面用
 * {@link #orZero(Map, String)} 完成——把 0 造在 SQL 侧要给每张表补一份"本页 id 全集"
 * 的行生成（三份 LEFT JOIN），换一个 {@code map.get} 不值当。
 */
public interface PostCount {

    String getPostId();

    long getCnt();

    /** 聚合成 map；同一 postId 不可能出两行（GROUP BY 保证），故重复键按后者覆盖即可。 */
    static Map<String, Long> asMap(List<PostCount> rows) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (PostCount row : rows) {
            counts.put(row.getPostId(), row.getCnt());
        }
        return counts;
    }

    /** 缺席即 0：契约要求计数是数字，不是缺键、不是 null（A1：前端不猜服务端今天心情如何）。 */
    static long orZero(Map<String, Long> counts, String postId) {
        return counts.getOrDefault(postId, 0L);
    }
}
