package com.myfirstproject.backend.post;

import java.util.Set;

import com.myfirstproject.backend.auth.AuthContext;
import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import com.myfirstproject.backend.common.BodyFields;
import jakarta.servlet.http.HttpServletRequest;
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
 * spec R2/R3/R4 的端点层。两条 GET 在 {@code SecurityConfig.PERMIT_ALL_GET}（游客要能看评论），
 * 两条写侧落在 {@code anyRequest().authenticated()}——本类零安全代码，
 * {@code AuthContext.require().sub()} 只可能在验签通过后拿到（{@code PostController} 同形）。
 *
 * <p>回复面刻意挂在 {@code /api/v1/article-comments/{id}/replies} 而不是
 * {@code /api/v1/articles/{id}/comments/{cid}/replies}：路径里带两个 id 就会长出"以哪个 id 为准"
 * 这个问题，而 posts 侧已经用扁平一条回答过（漏登记那条路径就是游客 401，见 SecurityConfig 注释）。
 * 体一律 {@code @RequestBody String} 手动解析：DTO 绑定会吞掉 UNKNOWN_FIELD 与 MALFORMED_REQUEST 的区分度。
 */
@RestController
public class ArticleCommentController {

    /** authorId / articleId / verified 都由服务端裁定，请求侧注入一律拒收。 */
    private static final Set<String> ALLOWED_FIELDS = Set.of("content", "parentCommentId");

    private final ArticleCommentService commentService;
    private final SlidingWindowRateLimiter readLimiter;
    private final SlidingWindowRateLimiter commentLimiter;

    public ArticleCommentController(ArticleCommentService commentService,
                                    @Qualifier("articleReadLimiter") SlidingWindowRateLimiter readLimiter,
                                    @Qualifier("articleCommentLimiter") SlidingWindowRateLimiter commentLimiter) {
        this.commentService = commentService;
        this.readLimiter = readLimiter;
        this.commentLimiter = commentLimiter;
    }

    /** 两条公开读与列表/详情同桶（spec R8）：游客看评论和看文章是同一种流量，分桶只会让前端算不出额度。 */
    @GetMapping("/api/v1/articles/{id}/comments")
    public ArticleCommentResponse.Page list(@PathVariable("id") String articleId,
                                            @RequestParam(name = "page", required = false) String page,
                                            @RequestParam(name = "size", required = false) String size,
                                            HttpServletRequest req) {
        ArticleRateLimitGate.acquireReader(readLimiter, req);
        return commentService.listTopLevel(articleId, page, size);
    }

    /** 发与删同桶：分两桶等于"删了再投"是现成的绕过口（posts 判例，S8.2）。 */
    @PostMapping("/api/v1/articles/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ArticleCommentResponse.Single> create(@PathVariable("id") String articleId,
                                                                @RequestBody String raw) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(commentLimiter, userId);
        return ResponseEntity.status(HttpStatus.CREATED).body(new ArticleCommentResponse.Single(
                commentService.create(userId, articleId, BodyFields.parse(raw, ALLOWED_FIELDS))));
    }

    @GetMapping("/api/v1/article-comments/{parentId}/replies")
    public ArticleCommentResponse.Page replies(@PathVariable("parentId") String parentId,
                                               @RequestParam(name = "page", required = false) String page,
                                               @RequestParam(name = "size", required = false) String size,
                                               HttpServletRequest req) {
        ArticleRateLimitGate.acquireReader(readLimiter, req);
        return commentService.listReplies(parentId, page, size);
    }

    @DeleteMapping("/api/v1/article-comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> delete(@PathVariable("id") String id) {
        String userId = AuthContext.require().sub();
        ArticleRateLimitGate.acquireUser(commentLimiter, userId);
        commentService.softDelete(userId, id);
        return ResponseEntity.noContent().build();
    }
}
