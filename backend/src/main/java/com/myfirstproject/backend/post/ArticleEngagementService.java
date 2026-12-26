package com.myfirstproject.backend.post;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * spec R6 的"我的状态"：把投票与收藏两处单点读拼成一个 {@code {myVote, favorited}}。
 * 刻意不复用写面的校验逻辑——这里是纯读，唯一前置是文章门（保证与详情端点字节同形 404，
 * 以及"未发布不泄露存在性"）。
 *
 * <p>这个端点必须带 Bearer 且不进公开读白名单：公开详情 {@code GET /articles/{id}} 是可缓存的，
 * 个人按钮态一旦混进可缓存响应，CDN 就会把别人的状态发给所有人。
 */
@Service
public class ArticleEngagementService {

    private final ArticleAccessGate articles;
    private final ArticleVoteService votes;
    private final ArticleFavoriteService favorites;

    public ArticleEngagementService(ArticleAccessGate articles, ArticleVoteService votes,
                                    ArticleFavoriteService favorites) {
        this.articles = articles;
        this.votes = votes;
        this.favorites = favorites;
    }

    @Transactional(readOnly = true)
    public ArticleEngagementResponse.EngagementData mine(String userId, String articleId) {
        articles.requireReadable(articleId);
        return new ArticleEngagementResponse.EngagementData(votes.myVote(userId, articleId),
                favorites.favorited(userId, articleId));
    }
}
