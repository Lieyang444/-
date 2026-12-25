package com.myfirstproject.backend.community;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.home.HomeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * community R12：帖子列表读面的取数与装配（offset 与游标<b>同一条</b> SQL）。
 *
 * <p>两条分页模式共用主查询是有意为之：两条 SQL 迟早一条改了排序另一条没改，届时
 * "游标页与 page=2 页对不上"只能靠人肉比对发现。两条模式的差异只在 WHERE 上那一截 keyset，
 * 以及响应里的 {@code page} 是不是 null。
 *
 * <p>排序恒为 {@code publishedAt DESC, id DESC}。需求原词是 {@code createdAt}，但现库 12 行的
 * {@code createdAt} 全是同一刻（批量种子），以它排序则顺序实际全由 id 决定、而列表显示的日期
 * 只有 publishedAt 在变——排序与显示不同向就是"看起来乱序"（用户已裁决改列，见 proposal）。
 */
@Service
public class PostsFeedService {

    /** 本读面的 size 上限（community 另三个分页仍是 50；100 只有这一面在传）。 */
    static final int MAX_PAGE_SIZE = 100;

    /**
     * 游标的面绑定：两槽固定 {@code ("posts","")}。收益不是省一个参数，而是 guides（city/tag）
     * 或 qa（userId/stream）的游标打到本端点<b>必然</b> INVALID_CURSOR——跨面复用不需要新写一条判定。
     */
    private static final String FACE = "posts";
    private static final String FACE_SLOT_B = "";

    /** 对外不存在 = 不入选也不入 total（与详情 R5 的 offline→404 同向）。 */
    private static final String READABLE = "status <> 'offline'";

    private static final String SELECT_COLUMNS = "SELECT id, title, bodyMd, publishedAt FROM posts";
    private static final String ORDER_BY = " ORDER BY publishedAt DESC, id DESC";

    private final JdbcTemplate jdbc;
    private final CommentRepository comments;
    private final VoteRepository votes;
    private final FavoriteRepository favorites;
    private final CursorService cursors;

    public PostsFeedService(JdbcTemplate jdbc, CommentRepository comments, VoteRepository votes,
                            FavoriteRepository favorites, CursorService cursors) {
        this.jdbc = jdbc;
        this.comments = comments;
        this.votes = votes;
        this.favorites = favorites;
        this.cursors = cursors;
    }

    /**
     * @param cursor 非空即游标模式（此时 {@code page} 被忽略且响应回 null）；空则 offset 模式。
     */
    @Transactional(readOnly = true)
    public PostsFeedResponse.Data load(String pageRaw, String sizeRaw, String cursor) {
        Paging.Window window = Paging.of(pageRaw, sizeRaw, MAX_PAGE_SIZE);
        int size = window.size();
        boolean cursorMode = cursor != null && !cursor.isEmpty();

        StringBuilder sql = new StringBuilder(SELECT_COLUMNS).append(" WHERE ").append(READABLE);
        List<Object> args = new ArrayList<>();
        if (cursorMode) {
            CursorService.CursorPoint point = cursors.parse(FACE, FACE_SLOT_B, cursor);
            sql.append(" AND (publishedAt < ? OR (publishedAt = ? AND id < ?))");
            // 绑 LocalDateTime 对象，勿换 java.sql.Timestamp：guides 留过踩坑案——setTimestamp 会按
            // JVM 默认时区与 connectionTimeZone 换算，与写入路径不对称，症状正是"第二页清空"。
            args.add(point.sortKey());
            args.add(point.sortKey());
            args.add(point.id());
        }
        // 多取一行判"还有下一页"：比再发一次 COUNT 便宜，也让 offset 模式能顺手发出 nextCursor
        sql.append(ORDER_BY).append(" LIMIT ").append(size + 1);
        if (!cursorMode) {
            sql.append(" OFFSET ").append(window.offset());
        }
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());

        boolean hasMore = rows.size() > size;
        List<Map<String, Object>> page = hasMore ? rows.subList(0, size) : rows;
        return new PostsFeedResponse.Data(items(page), total(),
                cursorMode ? null : window.page(), size,
                hasMore ? cursors.create(FACE, FACE_SLOT_B,
                        HomeService.toLdt(page.get(size - 1).get("publishedAt")),
                        (String) page.get(size - 1).get("id")) : null);
    }

    /** 游标模式下 total 仍是全量真值：客户端要靠它算进度条，一个"游标之后的剩余数"没有意义。 */
    private long total() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM posts WHERE " + READABLE, Long.class);
        return count == null ? 0L : count;
    }

    /**
     * 三计数按页一次聚合（S12.9）：逐帖调详情用的单帖聚合，一屏 100 条就是 300 枪，
     * 当场打穿 120/min 的公开读桶。聚合结果里没有的 postId 补 0。
     */
    private List<PostsFeedResponse.Item> items(List<Map<String, Object>> rows) {
        List<String> ids = rows.stream().map(row -> (String) row.get("id")).toList();
        Map<String, Long> commentCounts = comments.countTopLevelByPostIds(ids);
        Map<String, Long> upCounts = votes.upCountByPostIds(ids);
        Map<String, Long> favoriteCounts = favorites.countByPostIds(ids);
        List<PostsFeedResponse.Item> items = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String id = (String) row.get("id");
            items.add(new PostsFeedResponse.Item(id, (String) row.get("title"),
                    HomeService.excerpt((String) row.get("bodyMd")),
                    HomeService.isoMillis(HomeService.toLdt(row.get("publishedAt"))),
                    PostCount.orZero(commentCounts, id),
                    PostCount.orZero(upCounts, id),
                    PostCount.orZero(favoriteCounts, id)));
        }
        return items;
    }
}
