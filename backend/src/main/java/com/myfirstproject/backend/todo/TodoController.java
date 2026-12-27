package com.myfirstproject.backend.todo;

import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.RateLimitedException;

/**
 * todo 五面 HTTP 薄层（D6）：每请求现读对应桶，写面（POST/PATCH/DELETE）与读面（GET）
 * 各一把，键 {@code "u:" + userId}，全部在解析请求体之前——超限的代价不含 JSON 解析。
 * community 的 RateLimitGate 是包私有，此处按 D6 裁决照写两行获取，不越包破封装。
 * 64KB 闸门同样前置于解析（spec B8：413 不要求体是合法 JSON）。
 */
@RestController
public class TodoController {

    private static final int MAX_BODY_BYTES = 65_536;

    private final TodoService todos;
    private final SlidingWindowRateLimiter writeLimiter;
    private final SlidingWindowRateLimiter readLimiter;

    public TodoController(TodoService todos,
                          @Qualifier("todoWriteLimiter") SlidingWindowRateLimiter writeLimiter,
                          @Qualifier("todoReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.todos = todos;
        this.writeLimiter = writeLimiter;
        this.readLimiter = readLimiter;
    }

    @PostMapping("/api/v1/todos")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<TodoResponse.Single> create(@RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        guardSize(raw);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new TodoResponse.Single(todos.create(userId, raw)));
    }

    @GetMapping("/api/v1/todos")
    public TodoResponse.Page list(@RequestParam(name = "status", required = false) String status,
                                  @RequestParam(name = "limit", required = false) String limit,
                                  @RequestParam(name = "cursor", required = false) String cursor) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return new TodoResponse.Page(todos.list(userId, status, limit, cursor));
    }

    @GetMapping("/api/v1/todos/{id}")
    public TodoResponse.Single get(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        acquire(readLimiter, userId);
        return new TodoResponse.Single(todos.get(userId, id));
    }

    @PatchMapping("/api/v1/todos/{id}")
    public TodoResponse.Single patch(@PathVariable("id") String id, @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        guardSize(raw);
        return new TodoResponse.Single(todos.patch(userId, id, raw));
    }

    @DeleteMapping("/api/v1/todos/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        acquire(writeLimiter, userId);
        todos.delete(userId, id);
        return ResponseEntity.noContent().build();
    }

    private static void acquire(SlidingWindowRateLimiter limiter, String userId) {
        var limited = limiter.tryAcquire("u:" + userId);
        if (limited.isPresent()) {
            throw new RateLimitedException(limited.getAsLong());
        }
    }

    private static void guardSize(String raw) {
        if (raw != null && raw.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                    "Request body exceeds the 64 KB limit.");
        }
    }
}
