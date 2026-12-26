package com.myfirstproject.backend.community;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.CursorService;
import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.home.HomeService;
import org.springframework.http.HttpStatus;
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
 * <p>缺省排序为 {@code publishedAt DESC, id DESC}。需求原词是 {@code createdAt}，但现库 12 行的
 * {@code createdAt} 全是同一刻（批量种子），以它排序则顺序实际全由 id 决定、而列表显示的日期
 * 只有 publishedAt 在变——排序与显示不同向就是"看起来乱序"（用户已裁决改列，见 R12 proposal）。
 * R13 起另有 {@code sort=upCount|commentCount} 两个聚合排序，见 {@link Sort} 与 design D1–D3。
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

    /** R13 design D1 白名单三常量：取值即响应字段名，缺省就是 R12 那条 SQL。 */
    private enum Sort { PUBLISHED_AT, UP_COUNT, COMMENT_COUNT }

    /**
     * 聚合排序的派生表（design D3）：谓词字面量引用 Repository 既有常量——排序基数、
     * 每页展示值、详情计数三者同源于这一份谓词，"按 2 排却显示 1"需要三处同时漂移才可能发生。
     * 左连 + COALESCE 让零计数的帖以 0 参排（沉底），而不是从结果里消失。
     */
    private static final String SELECT_BY_UP =
            "SELECT p.id, p.title, p.bodyMd, p.publishedAt FROM posts p"
            + " LEFT JOIN (SELECT postId, COUNT(*) AS cnt FROM post_votes"
            + " WHERE value = '" + VoteRepository.VALUE_UP + "' GROUP BY postId) v ON v.postId = p.id";
    private static final String SELECT_BY_COMMENTS =
            "SELECT p.id, p.title, p.bodyMd, p.publishedAt FROM posts p"
            + " LEFT JOIN (SELECT postId, COUNT(*) AS cnt FROM comments"
            + " WHERE " + CommentRepository.TOP_LEVEL_FILTER + " GROUP BY postId) c ON c.postId = p.id";
    /** 破平位与默认排序同尾（publishedAt DESC, id DESC）：同票帖次序确定，翻页不靠数据库心情。 */
    private static final String ORDER_BY_UP = " ORDER BY COALESCE(v.cnt,0) DESC, p.publishedAt DESC, p.id DESC";
    private static final String ORDER_BY_COMMENTS = " ORDER BY COALESCE(c.cnt,0) DESC, p.publishedAt DESC, p.id DESC";

    /**
     * sort 白名单解析（design D1/D5）：null（缺省）即默认序；其余一切取值——含空串——
     * 不是三名之一就走 {@code VALIDATION_FAILED} 的 fieldErrors，与 page/size 非法值同族。
     * 拼错的参数不许回落默认：静默生效为另一语义比报错难查得多。
     */
    private static Sort parseSort(String raw) {
        if (raw == null) {
            return Sort.PUBLISHED_AT;
        }
        switch (raw) {
            case "publishedAt":
                return Sort.PUBLISHED_AT;
            case "upCount":
                return Sort.UP_COUNT;
            case "commentCount":
                return Sort.COMMENT_COUNT;
            default:
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                        "Some fields need attention.",
                        List.of(new ApiException.FieldError("sort",
                                "Must be publishedAt, upCount or commentCount.")));
        }
    }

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
     * @param cursor  非空即游标模式（此时 {@code page} 被忽略且响应回 null）；空则 offset 模式。
     *                游标位只在默认排序下有效（R13 design D2）：它是默认全序上的坐标，
     *                打到聚合序上是用法错误 → 同一句 INVALID_CURSOR 判词拒掉，不降级 offset。
     * @param sortRaw 原始串，白名单裁决在 {@link #parseSort}（design D1：Controller 只透传）。
     */
    @Transactional(readOnly = true)
    public PostsFeedResponse.Data load(String pageRaw, String sizeRaw, String cursor, String sortRaw) {
        Sort sort = parseSort(sortRaw);
        Paging.Window window = Paging.of(pageRaw, sizeRaw, MAX_PAGE_SIZE);
        int size = window.size();
        boolean cursorMode = cursor != null && !cursor.isEmpty();
        if (cursorMode && sort != Sort.PUBLISHED_AT) {
            // design D5 分界：不看游标内容就判得出的组合错误，归游标码（与四成因同族）而非校验码；
            // 先拒后 parse 也不让"排序不配"冒领"签名不符"的排查方向之外多花一次 HMAC。
            throw CursorService.invalidCursor();
        }
        return sort == Sort.PUBLISHED_AT
                ? loadDefaultOrder(window, cursor, cursorMode)
                : loadAggregate(window, sort, size);
    }

    /** R12 交付形态：这条 SQL 与绑定槽一字不改（零漂移由旧用例本身钉住，S13.1）。 */
    private PostsFeedResponse.Data loadDefaultOrder(Paging.Window window, String cursor, boolean cursorMode) {
        int size = window.size();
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

    /**
     * 聚合排序只做 offset（design D2）：榜单语义与 MVP「每榜固定 Top N」同判——不承诺跨请求
     * 快照一致，也就无须把聚合计数塞进五段定长的游标 payload 去动已签字的兼容面。
     * {@code nextCursor} 恒 null："本排序无游标位"与"到底"共用一个 null 是有意的从简，
     * 消费方续页的工具是自己发的 page，不是从响应里抠坐标（S13.6）。
     */
    private PostsFeedResponse.Data loadAggregate(Paging.Window window, Sort sort, int size) {
        String sql = (sort == Sort.UP_COUNT ? SELECT_BY_UP : SELECT_BY_COMMENTS)
                + " WHERE " + READABLE
                + (sort == Sort.UP_COUNT ? ORDER_BY_UP : ORDER_BY_COMMENTS)
                + " LIMIT " + (size + 1) + " OFFSET " + window.offset();
        List<Map<String, Object>> rows = jdbc.queryForList(sql);
        List<Map<String, Object>> page = rows.size() > size ? rows.subList(0, size) : rows;
        return new PostsFeedResponse.Data(items(page), total(), window.page(), size, null);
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
