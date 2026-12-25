package com.myfirstproject.backend.post;

import java.util.List;

/**
 * spec R2 DTO 分离：线上形状与 Entity 解耦——status 是线上字符串、时间是 ISO8601 毫秒 UTC 串
 * （架构 §3.1），消费方不触碰枚举与 Instant。
 */
public record PostDTO(String id, String authorId, String title, String content, String coverImage,
                      List<String> tags, String status, String createdAt, String updatedAt) {
}
