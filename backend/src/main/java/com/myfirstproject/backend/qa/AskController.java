package com.myfirstproject.backend.qa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.HttpServletRequest;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * POST /api/v1/ask（qa spec R1）。登录门由 SecurityConfig 兜底（游客 401 AUTH_REQUIRED，A3）。
 * 同步阶段（validateAndPrepare）的一切失败在 SSE 开启前以 JSON 封套返回；成功后返回
 * StreamingResponseBody——其执行体内异常已被 AskService 转为流内帧，不会污染状态码。
 * X-Accel-Buffering: no = 架构 §4.1"代理不缓冲"的服务端声明（BFF 透传时再补一层）。
 */
@RestController
public class AskController {

    private final AskService ask;

    public AskController(AskService ask) {
        this.ask = ask;
    }

    @Operation(summary = "提问（流式回答）",
            description = "成功走 text/event-stream（meta/delta/citations/done/error 帧 + ping 注释帧）；"
                    + "SSE 开启之前的失败（校验、限流、配额、审核拒绝）以 application/json 错误封套返回——"
                    + "两种 media type 都是实况，不是文档拼凑。事件字段定义的事实源是 openspec/specs/qa，"
                    + "本描述不复制一份（复制就会漂移）。")
    @PostMapping(value = "/api/v1/ask", produces = {"text/event-stream", "application/json"})
    public ResponseEntity<StreamingResponseBody> ask(HttpServletRequest req,
                                                     jakarta.servlet.http.HttpServletResponse resp) throws IOException {
        String userId = SecurityContextHolder.getContext().getAuthentication().getName();
        String raw = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        AskService.Prepared prepared = ask.validateAndPrepare(userId, raw);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/event-stream"))
                .header("X-Accel-Buffering", "no")
                .header("Cache-Control", "no-cache")
                // Spring 7.1 陷阱：StreamingResponseBody 拿到的流是 ServletServerHttpResponse.getBody()，
                // 默认（SpringProperties 开关 spring.http.response.flush.enabled，JVM 级）经
                // StreamUtils.nonFlushing 包装——每帧 flush() 被静默吞掉，SSE 退化为流结束一次性下发。
                // 写透传该流、flush 直通容器 flushBuffer()（= Spring 自身 ServerHttpResponse.flush() 的语义）。
                .body(springOut -> ask.runStream(prepared, new java.io.FilterOutputStream(springOut) {
                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        springOut.write(b, off, len);
                    }

                    @Override
                    public void flush() throws IOException {
                        resp.flushBuffer();
                    }
                }));
    }
}
