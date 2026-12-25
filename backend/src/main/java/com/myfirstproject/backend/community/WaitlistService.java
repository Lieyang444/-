package com.myfirstproject.backend.community;

import java.util.List;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.auth.EmailNormalizer;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * community spec R2：邮箱收集 = 规范化 → 校验 → 去重入库，返回「是不是已经在名单上」。
 * 去重以 DB 唯一键为准：先查为常态路径（省一次 INSERT），并发同邮箱撞唯一键时捕
 * {@link DuplicateKeyException} 归幂等——两个请求都拿到"已在名单"，谁也没丢报名。
 * 故本方法刻意不加 @Transactional：撞键的那次 INSERT 必须连它自己的事务一起回滚，
 * 在一个更大的共享事务里吞掉异常只会在提交时抛 UnexpectedRollbackException。
 */
@Service
public class WaitlistService {

    private final WaitlistRepository repository;

    public WaitlistService(WaitlistRepository repository) {
        this.repository = repository;
    }

    /** 字段白名单已由 controller 挡过，这里只管 email 自身的存在性与形状（缺失与非法同码不同 message）。 */
    public boolean join(JsonNode body) {
        JsonNode node = body.path("email");
        if (node.isMissingNode() || node.isNull() || !node.isString() || node.asString().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new ApiException.FieldError("email", "Enter your email address.")));
        }
        String email = EmailNormalizer.normalize(node.asString());
        if (!EmailNormalizer.isValid(email)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                    List.of(new ApiException.FieldError("email", "Enter a valid email address.")));
        }
        if (repository.existsByEmail(email)) {
            return true;
        }
        WaitlistEntity entity = new WaitlistEntity();
        entity.setId(Uuid7.next());
        entity.setEmail(email);
        try {
            repository.save(entity);
            return false;
        } catch (DuplicateKeyException e) {
            return true;   // 唯一键即去重的事实源，应用层竞态在此收敛
        }
    }
}
