package com.myfirstproject.backend.community;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.myfirstproject.backend.common.Paging;
import com.myfirstproject.backend.home.HomeService;
import com.myfirstproject.backend.post.PageResult;
import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * community spec R10：收藏 / 取消 / 我的收藏。
 *
 * <p>两条不变量决定了写法（design D11）：① 帖子下线时收藏行<b>不删</b>——我们不改写用户
 * 存下的东西，只在读侧 JOIN 过滤；② 因此"我的列表"的 {@code total} 必须和列表<b>同一条
 * JOIN、同一个 WHERE</b> 算出来，否则会出现"共 21 条、翻到第二页却空了"，而分页一旦说谎，
 * 前端就没有任何办法把列表和总数对上。
 */
@Service
public class FavoriteService {

    /** 列表与计数共用同一谓词——把 WHERE 写成常量，是为了让它没法在两处漂开。 */
    private static final String WHERE = " WHERE f.userId = ? AND p.status <> 'offline'";

    private final FavoriteRepository favorites;
    private final PostAccessGate posts;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public FavoriteService(FavoriteRepository favorites, PostAccessGate posts, JdbcTemplate jdbc,
                           NotificationService notifications) {
        this.favorites = favorites;
        this.posts = posts;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /**
     * R10.1：首次 201、重复 200。"是不是首次"由一次 EXISTS 预读给出（affected-rows 在
     * Connector/J 的 CLIENT_FOUND_ROWS 下不区分插入与空操作，见 FavoriteRepository 类注）；
     * "只有一行"则由复合 PK 给出。预读能骗人，PK 不会——所以最坏是两个并发首次都收到 201，
     * 表里仍恒为一行，幂等性不依赖这个状态码。
     */
    @Transactional
    public EngagementResponse.FavoriteData favorite(String userId, String postId) {
        posts.requireReadable(postId);
        if (favorites.existsByUserIdAndPostId(userId, postId)) {
            return new EngagementResponse.FavoriteData(true);
        }
        favorites.favorIfAbsent(userId, postId, Instant.now());
        String author = jdbc.queryForObject("SELECT userId FROM posts WHERE id = ?", String.class, postId);
        notifications.emit(author, userId, "POST_FAVORITE", "post", postId);
        return new EngagementResponse.FavoriteData(false);
    }

    /** R10.2 取消：删不到行也算成功（撤回的幂等性）。 */
    @Transactional
    public void unfavorite(String userId, String postId) {
        posts.requireReadable(postId);
        favorites.unfavorite(userId, postId);
    }

    /** R10.3 我的收藏：favoritedAt DESC，投影与 home R4 热帖流同口径（design D2）。 */
    @Transactional(readOnly = true)
    public PageResult<EngagementResponse.FavoriteItem> list(String userId, String pageRaw, String sizeRaw) {
        Paging.Window window = Paging.of(pageRaw, sizeRaw);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM post_favorites f JOIN posts p ON p.id = f.postId"
                + WHERE, Long.class, userId);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT f.postId AS postId, p.title AS title,"
                + " p.bodyMd AS bodyMd, p.replyCount AS replyCount, p.publishedAt AS publishedAt,"
                + " f.createdAt AS favoritedAt FROM post_favorites f JOIN posts p ON p.id = f.postId"
                + WHERE + " ORDER BY f.createdAt DESC, f.postId DESC LIMIT ? OFFSET ?",
                userId, window.size(), window.offset());
        List<EngagementResponse.FavoriteItem> list = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            list.add(new EngagementResponse.FavoriteItem((String) row.get("postId"), (String) row.get("title"),
                    HomeService.excerpt((String) row.get("bodyMd")),
                    ((Number) row.get("replyCount")).intValue(),
                    HomeService.isoMillis(HomeService.toLdt(row.get("publishedAt"))),
                    HomeService.isoMillis(HomeService.toLdt(row.get("favoritedAt")))));
        }
        return new PageResult<>(list, total == null ? 0L : total, window.page(), window.size());
    }

    /** engagement 端点的 favorited 判据。 */
    @Transactional(readOnly = true)
    public boolean favorited(String userId, String postId) {
        return favorites.existsByUserIdAndPostId(userId, postId);
    }
}
