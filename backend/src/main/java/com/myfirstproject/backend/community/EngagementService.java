package com.myfirstproject.backend.community;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * community spec R10「我的状态」：把投票与收藏两处单点读拼成一个 {@code {myVote, favorited}}。
 * 刻意不复用写面的校验逻辑——这里是纯读，唯一前置是帖子门（D7），保证与详情端点同形 404，
 * 以及"下线帖不泄露存在性"。
 */
@Service
public class EngagementService {

    private final PostAccessGate posts;
    private final VoteService votes;
    private final FavoriteService favorites;

    public EngagementService(PostAccessGate posts, VoteService votes, FavoriteService favorites) {
        this.posts = posts;
        this.votes = votes;
        this.favorites = favorites;
    }

    @Transactional(readOnly = true)
    public EngagementResponse.EngagementData mine(String userId, String postId) {
        posts.requireReadable(postId);
        return new EngagementResponse.EngagementData(votes.myVote(userId, postId),
                favorites.favorited(userId, postId));
    }
}
