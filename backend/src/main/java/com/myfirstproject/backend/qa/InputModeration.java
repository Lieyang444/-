package com.myfirstproject.backend.qa;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.stereotype.Component;

/**
 * 输入审核端口（qa spec S7.1；判定顺序=业务校验后、生成前）。
 * 实现方命中违禁 → 抛 ApiException(400, MODERATION_REJECTED)；审核服务不可用 → 同样 400
 * 拒绝放行（fail-closed，一票否决 A4）。
 *
 * <p>当前注册的是直通实现——真实供应商客户端与 fail-closed 在 tasks 2.1 落地（20-3 建端口
 * 与判定顺序，避免 S1 契约被未就绪的审核阻塞；此过渡态已在 tasks 2.1 勾证前为强制闭环项）。
 */
public interface InputModeration {

    void checkText(String text);

    @Component
    class PassThrough implements InputModeration {
        @Override
        public void checkText(String text) {
            // tasks 2.1 替换：审核未配置/不可用时的 fail-closed 语义届时一并对齐
        }
    }
}
