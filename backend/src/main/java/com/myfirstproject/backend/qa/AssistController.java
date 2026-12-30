package com.myfirstproject.backend.qa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/v1/ai/assist（articles R9）。登录门由 SecurityConfig 兜底：本路径不在任何
 * {@code PERMIT_ALL*} 清单内 ⇒ 未登录 401 {@code AUTH_REQUIRED}（6.4 的零改动自检钉这一点）。
 *
 * <p>请求体按原文（{@code String}）交服务裁决，理由与 ask 相同：字段白名单与"未登记键"的
 * 判定要在封套里给出 {@code fieldErrors}，交给 {@code @RequestBody} 的绑定器就丢了裁决顺序。
 */
@RestController
public class AssistController {

    private final AssistService assist;

    public AssistController(AssistService assist) {
        this.assist = assist;
    }

    @Operation(summary = "AI 写作辅助（标题/标签/润色/摘要）",
            description = "非流式、纯无状态：零落库，建议不落库（事实源 openspec/specs/articles R9）。"
                    + "请求体 kind 取值域为 title / tags / polish / summary，越界 ⇒ 400 VALIDATION_FAILED。"
                    + "响应 data 的键集按 kind 分四套：{kind,titles} / {kind,tags} / {kind,content} /"
                    + " {kind,summary}，不存在按 kind 混合的键集。"
                    + "四类建议共用同一前置（认证、字段白名单、专属桶、输入审、输出审），summary 无豁免。"
                    + "失败面：400 UNKNOWN_FIELD / VALIDATION_FAILED / MODERATION_REJECTED，"
                    + "429 RATE_LIMITED（专属桶），502 LLM_UNAVAILABLE，503 MODERATION_UNAVAILABLE。")
    @PostMapping(value = "/api/v1/ai/assist", produces = MediaType.APPLICATION_JSON_VALUE)
    public AssistResponse assist(HttpServletRequest req) throws IOException {
        String userId = SecurityContextHolder.getContext().getAuthentication().getName();
        String raw = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new AssistResponse(assist.assist(userId, raw));
    }
}
