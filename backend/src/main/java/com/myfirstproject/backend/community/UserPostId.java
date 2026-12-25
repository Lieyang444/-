package com.myfirstproject.backend.community;

import java.io.Serializable;
import java.util.Objects;

/**
 * design D12：{@code post_votes} 与 {@code post_favorites} 没有单列 id——"一人一票"
 * "一人一收藏"的事实源就是这对键。两张表的键完全同名同型（{@code userId}/{@code postId}），
 * 所以共用一个 IdClass：换票表换收藏表不需要第二份 equals/hashCode，
 * 也就不会出现两处的相等语义漂移。
 *
 * <p>不继承 {@code BaseEntity}：硬套 {@code @MappedSuperclass} 会让 dev 的
 * {@code ddl-auto=update} 给线上表补出一个 spec 里没有的 id 列（{@code community_waitlist} 同判例）。
 */
public class UserPostId implements Serializable {

    private String userId;
    private String postId;

    public UserPostId() {
    }

    public UserPostId(String userId, String postId) {
        this.userId = userId;
        this.postId = postId;
    }

    public String getUserId() {
        return userId;
    }

    public String getPostId() {
        return postId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UserPostId other)) {
            return false;
        }
        return Objects.equals(userId, other.userId) && Objects.equals(postId, other.postId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, postId);
    }
}
