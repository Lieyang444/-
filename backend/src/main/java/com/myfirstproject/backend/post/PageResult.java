package com.myfirstproject.backend.post;

import java.util.List;

/** spec R2 分页载体：{list, total, page, size}。 */
public record PageResult<T>(List<T> list, long total, int page, int size) {
}
