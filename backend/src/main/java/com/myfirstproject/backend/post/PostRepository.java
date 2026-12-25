package com.myfirstproject.backend.post;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** 三层架构·持久层：查询全部经 service；排序（createdAt desc, id desc）由 Pageable 给出，命中 idx_status_created。 */
public interface PostRepository extends JpaRepository<PostEntity, String> {

    Page<PostEntity> findByStatus(PostStatus status, Pageable pageable);
}
