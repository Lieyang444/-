package com.myfirstproject.backend.post;

import java.util.List;

/**
 * spec R7 读面形状：{@link PostDTO} 的九键之后追加三个计数键，合计十二键，顺序即契约。
 *
 * <p>刻意不复用 PostDTO 加字段（design D5）：写回显（POST 201 / PUT 200）必须保持九键——
 * 写事务里刚改完一篇文章就去数评论，只能给出"要么恒 0、要么多打三条聚合"两种坏答案；
 * 详情页要的数由 {@code GET /api/v1/articles/{id}} 提供，写回显只回答"我刚写的落库了没有"。
 */
public record PostReadDTO(String id, String authorId, String title, String content, String coverImage,
                          List<String> tags, String status, String createdAt, String updatedAt,
                          long commentCount, long upCount, long favoriteCount) {

    /** 九键打底、末三键由聚合补（缺席即 0，见 {@link ArticleCount#orZero}）。 */
    static PostReadDTO of(PostDTO dto, long commentCount, long upCount, long favoriteCount) {
        return new PostReadDTO(dto.id(), dto.authorId(), dto.title(), dto.content(), dto.coverImage(),
                dto.tags(), dto.status(), dto.createdAt(), dto.updatedAt(),
                commentCount, upCount, favoriteCount);
    }
}
