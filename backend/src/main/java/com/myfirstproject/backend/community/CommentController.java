package com.myfirstproject.backend.community;

import java.util.Set;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.BodyFields;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * community spec R6–R8 的端点层。两条 GET 在 {@code SecurityConfig.PERMIT_ALL_GET}（游客要能看评论），
 * 两条写侧落在 {@code anyRequest().authenticated()}——本类零安全代码，
 * {@code AuthContext.require().sub()} 只可能在验签通过后拿到（PostController 同形）。
 * 体一律 {@code @RequestBody String} 手动解析：DTO 绑定会吞掉 UNKNOWN_FIELD 与 MALFORMED_REQUEST 的区分度。
 */
@RestController
public class CommentController {

    /** authorId / postId / verified 都由服务端裁定，请求侧注入一律拒收。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("content", "parentCommentId");

    private final CommentService commentService;
    private final SlidingWindowRateLimiter commentLimiter;

    public CommentController(CommentService commentService,
                             @Qualifier("commentLimiter") SlidingWindowRateLimiter commentLimiter) {
        this.commentService = commentService;
        this.commentLimiter = commentLimiter;
    }

    @GetMapping("/api/v1/posts/{id}/comments")
    public CommentResponse.Page list(@PathVariable("id") String postId,
                                     @RequestParam(name = "page", required = false) String page,
                                     @RequestParam(name = "size", required = false) String size) {
        return commentService.listTopLevel(postId, page, size);
    }

    @PostMapping("/api/v1/posts/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<CommentResponse.Single> create(@PathVariable("id") String postId,
                                                         @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        RateLimitGate.acquire(commentLimiter, userId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CommentResponse.Single(commentService.create(userId, postId, BodyFields.parse(raw, ALLOWED_FIELDS))));
    }

    @GetMapping("/api/v1/comments/{parentId}/replies")
    public CommentResponse.Page replies(@PathVariable("parentId") String parentId,
                                        @RequestParam(name = "page", required = false) String page,
                                        @RequestParam(name = "size", required = false) String size) {
        return commentService.listReplies(parentId, page, size);
    }

    @DeleteMapping("/api/v1/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@PathVariable("id") String id) {
        commentService.softDelete(AuthContext.require().sub(), id);
        return ResponseEntity.noContent().build();
    }
}
