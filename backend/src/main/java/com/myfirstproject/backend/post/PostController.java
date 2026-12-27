package com.myfirstproject.backend.post;

import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * spec R2/R3 端点层：GET 匿名公开（SecurityConfig.PERMIT_ALL_GET 两条），POST/PUT/DELETE 由
 * anyRequest().authenticated() + JwtAuthFilter 的 Bearer 提取兜底——本类零安全代码，
 * AuthContext.require().sub() 只可能在验签通过后拿到（与 AuthController 同一提取模式）。
 * 体一律 @RequestBody String 手动解析：Spring DTO 绑定会吞掉 UNKNOWN_FIELD 与 MALFORMED_REQUEST
 * 的区分度，而契约要求两者各有其码。
 */
@RestController
@RequestMapping("/api/v1/articles")
public class PostController {

    /** R1 业务字段 + status 即全部白名单；authorId 由 JWT sub 裁定，请求侧注入一律拒收。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("title", "content", "coverImage", "tags", "status");

    private final PostService postService;
    private final SlidingWindowRateLimiter readLimiter;
    private final ObjectMapper om = JsonMapper.builder().build();

    public PostController(PostService postService,
                          @Qualifier("articleReadLimiter") SlidingWindowRateLimiter readLimiter) {
        this.postService = postService;
        this.readLimiter = readLimiter;
    }

    /**
     * 列表与详情是同一种"公开读"，共用 {@code articleReadLimiter}（spec R8）：分两桶只会让前端
     * 算不出自己还剩多少额度。这是本期<b>新挂</b>的门——这两个 GET 以前不在任何桶内（D8 有意变更）。
     */
    @GetMapping
    public PostListResponse list(@RequestParam(name = "page", required = false) String page,
                                 @RequestParam(name = "size", required = false) String size,
                                 HttpServletRequest req) {
        ArticleRateLimitGate.acquireReader(readLimiter, req);
        return postService.listPublished(page, size);
    }

    @GetMapping("/{id}")
    public PostReadResponse get(@PathVariable("id") String id, HttpServletRequest req) {
        ArticleRateLimitGate.acquireReader(readLimiter, req);
        return new PostReadResponse(postService.getPublished(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<PostResponse> create(@RequestBody String raw) {
        String authorId = AuthContext.require().sub();
        JsonNode body = parseBody(raw);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new PostResponse(postService.create(authorId, body)));
    }

    @PutMapping("/{id}")
    public PostResponse update(@PathVariable("id") String id, @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        JsonNode body = parseBody(raw);
        return new PostResponse(postService.update(userId, id, body));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@PathVariable("id") String id) {
        postService.delete(AuthContext.require().sub(), id);
        return ResponseEntity.noContent().build();
    }

    /** 与 AuthController#parseBody 同一契约：坏 JSON/非对象 → MALFORMED_REQUEST；白名单外字段 → UNKNOWN_FIELD。 */
    private JsonNode parseBody(String raw) {
        JsonNode node;
        try {
            node = om.readTree(raw);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body is not valid JSON.");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "Request body must be a JSON object.");
        }
        for (String name : node.propertyNames()) {
            if (!ALLOWED_FIELDS.contains(name)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "UNKNOWN_FIELD", "Field '" + name + "' is not accepted.",
                        List.of(new ApiException.FieldError(name, "This field is not accepted.")));
            }
        }
        return node;
    }
}
