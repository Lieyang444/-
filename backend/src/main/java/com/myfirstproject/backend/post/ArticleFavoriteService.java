package com.myfirstproject.backend.post;

import java.time.Instant;

import com.myfirstproject.backend.usermodule.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * spec R6：收藏 / 取消收藏。<b>本期不提供 articles 版"我的收藏"列表</b>（proposal 非目标），
 * 所以这里没有 community 侧那条"列表与 total 共用同一 JOIN"的逻辑——真要做时再写，
 * 现在留一份没人用的 WHERE 常量只会让人以为它已被验证过。
 */
@Service
public class ArticleFavoriteService {

    private final ArticleFavoriteRepository favorites;
    private final ArticleAccessGate articles;
    private final JdbcTemplate jdbc;
    private final NotificationService notifications;

    public ArticleFavoriteService(ArticleFavoriteRepository favorites, ArticleAccessGate articles,
                                  JdbcTemplate jdbc, NotificationService notifications) {
        this.favorites = favorites;
        this.articles = articles;
        this.jdbc = jdbc;
        this.notifications = notifications;
    }

    /**
     * S6.1：首次 201、重复 200。"是不是首次"由一次 EXISTS 预读给出（affected-rows 在
     * Connector/J 的 CLIENT_FOUND_ROWS 下不区分插入与空操作，见 {@link ArticleFavoriteRepository}
     * 类注）；"只有一行"由复合 PK 给出。预读能骗人，PK 不会——最坏是两个并发首次都收到 201，
     * 表里仍恒为一行，幂等性不依赖这个状态码。
     */
    @Transactional
    public ArticleEngagementResponse.FavoriteData favorite(String userId, String articleId) {
        articles.requireReadable(articleId);
        if (favorites.existsByUserIdAndArticleId(userId, articleId)) {
            return new ArticleEngagementResponse.FavoriteData(true);
        }
        favorites.favorIfAbsent(userId, articleId, Instant.now());
        String author = jdbc.queryForObject("SELECT authorId FROM articles WHERE id = ?", String.class, articleId);
        notifications.emit(author, userId, "ARTICLE_FAVORITE", "article", articleId);
        return new ArticleEngagementResponse.FavoriteData(false);
    }

    /** S6.2 取消：删不到行也算成功（撤回的幂等性）。 */
    @Transactional
    public void unfavorite(String userId, String articleId) {
        articles.requireReadable(articleId);
        favorites.unfavorite(userId, articleId);
    }

    /** R6 的"我的状态"单点读。门由调用方裁。 */
    @Transactional(readOnly = true)
    public boolean favorited(String userId, String articleId) {
        return favorites.existsByUserIdAndArticleId(userId, articleId);
    }
}
