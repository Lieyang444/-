package com.myfirstproject.backend.community;

import org.springframework.data.jpa.repository.JpaRepository;

/** R2 去重：邮箱是唯一查询面（规范化后精确匹配，collation 0900_ai_ci 再兜一层大小写）。 */
public interface WaitlistRepository extends JpaRepository<WaitlistEntity, String> {

    boolean existsByEmail(String email);
}
