package com.myfirstproject.backend.community;

import java.time.LocalDateTime;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-community-engagement tasks 2.1：评论读写（community spec R6–R8）。
 * 三条契约线：① 线程形状由 parentCommentId 一个可空列裁定（S6.1/S6.2/S7.1）；
 * ② 帖子三态（offline/不存在/非法 id）在评论面上仍与详情端点字节同形（S6.5，D7）；
 * ③ 软删只让"自己"从顶层列表消失，不抹掉它的回复（S8.1/S8.4，D6）。
 */
class CommentTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private record Session(String userId, String accessToken) {
    }

    private Session register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    /** 社区帖（home 的 posts 表）：默认 status=open，测试里按需改 offline。 */
    private String insertPost() {
        String id = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, 't', 'b', 'open', 88, ?, ?, ?)", id, now, now, now);
        return id;
    }

    private Resp post(Session s, String postId, String body) throws Exception {
        return sendBody("POST", "/api/v1/posts/" + postId + "/comments", body,
                AUTHORIZATION, "Bearer " + s.accessToken());
    }

    private String comment(Session s, String postId, String content) throws Exception {
        Resp r = post(s, postId, "{\"content\":\"" + content + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    @Test
    @DisplayName("S6.1 顶层评论：201 + 投影键集恰好，parentCommentId 为 null、authorId=JWT sub")
    void createsTopLevelComment() throws Exception {
        Session s = register("c-top@x.com");
        String postId = insertPost();

        Resp r = post(s, postId, "{\"content\":\"Visa 卡可以直接绑 Alipay。\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode body = json(r.body());
        assertThat(body.propertyNames()).containsExactly("code", "message", "data");
        JsonNode data = body.path("data");
        assertThat(data.propertyNames()).containsExactly("id", "postId", "parentCommentId", "content",
                "authorId", "createdAt", "updatedAt");
        assertThat(data.path("postId").asString()).isEqualTo(postId);
        assertThat(data.path("authorId").asString()).isEqualTo(s.userId());
        assertThat(data.path("content").asString()).isEqualTo("Visa 卡可以直接绑 Alipay。");
        assertThat(data.path("parentCommentId").isNull()).as("顶层评论：NULL 即顶层，无第二张表").isTrue();
        assertThat(data.path("createdAt").asString())
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        assertThat(jdbc.queryForObject("SELECT userId FROM comments WHERE id = ?", String.class,
                data.path("id").asString())).isEqualTo(s.userId());
        assertThat(jdbc.queryForObject("SELECT verified FROM comments WHERE id = ?", Integer.class,
                data.path("id").asString())).as("审核位默认 0").isEqualTo(0);
    }

    @Test
    @DisplayName("S6.2 回复：parentCommentId 落库，postId 由路径裁定而非请求体")
    void repliesToComment() throws Exception {
        Session s = register("c-reply@x.com");
        String postId = insertPost();
        String parentId = comment(s, postId, "top");

        Resp r = post(s, postId, "{\"content\":\"亲测可用\",\"parentCommentId\":\"" + parentId + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode data = json(r.body()).path("data");
        assertThat(data.path("parentCommentId").asString()).isEqualTo(parentId);
        assertThat(data.path("postId").asString()).isEqualTo(postId);
        assertThat(jdbc.queryForObject("SELECT postId FROM comments WHERE id = ?", String.class,
                data.path("id").asString())).isEqualTo(postId);
    }

    @Test
    @DisplayName("S6.3 回复目标非法（不存在/跨帖/已软删）→ 400 field=parentCommentId，不用 404")
    void rejectsIllegalReplyTarget() throws Exception {
        Session s = register("c-badtarget@x.com");
        String postId = insertPost();
        String otherPostId = insertPost();
        String otherComment = comment(s, otherPostId, "elsewhere");
        String doomed = comment(s, postId, "doomed");
        comment(s, postId, "reply-to-doomed");

        for (String target : new String[] {UUID.randomUUID().toString(), otherComment}) {
            Resp r = post(s, postId, "{\"content\":\"r\",\"parentCommentId\":\"" + target + "\"}");
            assertThat(r.status()).as(target + " → " + r.body()).isEqualTo(400);
            JsonNode b = json(r.body());
            assertThat(b.path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(b.path("fieldErrors").get(0).path("field").asString()).isEqualTo("parentCommentId");
        }
        // 父体软删后不可再作回复目标（R6：必须"存在且未软删"）
        jdbc.update("UPDATE comments SET deletedAt = ? WHERE id = ?", LocalDateTime.now(), doomed);
        Resp deleted = post(s, postId, "{\"content\":\"r\",\"parentCommentId\":\"" + doomed + "\"}");
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(400);
        assertThat(json(deleted.body()).path("fieldErrors").get(0).path("field").asString())
                .isEqualTo("parentCommentId");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments WHERE bodyMd = 'r'", Integer.class))
                .as("三次非法回复都不入库").isZero();
    }

    @Test
    @DisplayName("S7.1/S7.2 顶层分页只出未删顶层，回复另按父分页；createdAt ASC")
    void listsTopLevelAndReplies() throws Exception {
        Session s = register("c-list@x.com");
        String postId = insertPost();
        String first = comment(s, postId, "first");
        String second = comment(s, postId, "second");
        String third = comment(s, postId, "third");
        String offTopic = insertPost();
        comment(s, offTopic, "not mine");
        // 两条回复挂在 first 下（R7：回复只按父体分页，不参与顶层列表）
        String firstReplyId = json(post(s, postId, "{\"content\":\"r1\",\"parentCommentId\":\"" + first + "\"}")
                .body()).path("data").path("id").asString();
        String secondReplyId = json(post(s, postId,
                "{\"content\":\"r2\",\"parentCommentId\":\"" + first + "\"}").body())
                .path("data").path("id").asString();
        // DATETIME(3) 同毫秒会让 ASC 排序失去确定性：显式钉时刻，把断言留给读侧口径而非写入耗时
        LocalDateTime t0 = LocalDateTime.of(2026, 1, 1, 0, 0, 0);
        String[] order = {first, second, third, firstReplyId, secondReplyId};
        for (int i = 0; i < order.length; i++) {
            jdbc.update("UPDATE comments SET createdAt = ? WHERE id = ?", t0.plusMinutes(i), order[i]);
        }

        Resp list = send("GET", "/api/v1/posts/" + postId + "/comments?page=1&size=20");
        assertThat(list.status()).as(list.body()).isEqualTo(200);
        JsonNode data = json(list.body()).path("data");
        assertThat(data.propertyNames()).containsExactly("list", "total", "page", "size");
        assertThat(data.path("total").asLong()).as("回复与别的帖都不计入").isEqualTo(3);
        assertThat(data.path("page").asInt()).isEqualTo(1);
        assertThat(data.path("size").asInt()).isEqualTo(20);
        assertThat(data.path("list")).hasSize(3);
        assertThat(data.path("list").get(0).path("id").asString()).as("createdAt ASC = 线程阅读顺序")
                .isEqualTo(first);
        for (JsonNode item : data.path("list")) {
            assertThat(item.path("parentCommentId").isNull()).isTrue();
            assertThat(item.propertyNames()).containsExactly("id", "postId", "parentCommentId", "content",
                    "authorId", "createdAt", "updatedAt");
        }

        Resp replies = send("GET", "/api/v1/comments/" + first + "/replies?page=1&size=20");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        JsonNode rd = json(replies.body()).path("data");
        assertThat(rd.path("total").asLong()).isEqualTo(2);
        assertThat(rd.path("list")).hasSize(2);
        assertThat(rd.path("list").get(0).path("content").asString()).isEqualTo("r1");
        assertThat(rd.path("list").get(1).path("id").asString()).isEqualTo(secondReplyId);

        // 翻页：page=2 只剩第三条
        Resp page2 = send("GET", "/api/v1/posts/" + postId + "/comments?page=2&size=2");
        JsonNode p2 = json(page2.body()).path("data");
        assertThat(p2.path("total").asLong()).isEqualTo(3);
        assertThat(p2.path("list")).hasSize(1);
        assertThat(p2.path("list").get(0).path("id").asString()).isEqualTo(third);

        // 越界：size 钳到 50、非法参数 400（键集仍恰好）
        assertThat(json(send("GET", "/api/v1/posts/" + postId + "/comments?size=999").body())
                .path("data").path("size").asInt()).isEqualTo(50);
        Resp junk = send("GET", "/api/v1/posts/" + postId + "/comments?page=abc");
        assertThat(junk.status()).isEqualTo(400);
        assertThat(json(junk.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(junk.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("page");
        assertThat(send("GET", "/api/v1/posts/" + postId + "/comments?size=0").status()).isEqualTo(400);
    }

    @Test
    @DisplayName("S8.1/S8.4 作者软删：204、行仍在、顶层列表消失，但其回复仍可读")
    void authorSoftDeletesComment() throws Exception {
        Session s = register("c-del@x.com");
        String postId = insertPost();
        String parentId = comment(s, postId, "parent");
        String childId = json(post(s, postId, "{\"content\":\"child\",\"parentCommentId\":\"" + parentId + "\"}")
                .body()).path("data").path("id").asString();

        Resp del = send("DELETE", "/api/v1/comments/" + parentId, AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(del.status()).as(del.body()).isEqualTo(204);
        assertThat(del.body()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments WHERE id = ?", Integer.class, parentId))
                .as("软删不物理删").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT deletedAt IS NOT NULL FROM comments WHERE id = ?",
                Boolean.class, parentId)).isTrue();

        Resp list = send("GET", "/api/v1/posts/" + postId + "/comments?page=1&size=20");
        assertThat(json(list.body()).path("data").path("total").asLong()).isZero();
        assertThat(json(list.body()).path("data").path("list").toString()).doesNotContain(parentId);

        Resp replies = send("GET", "/api/v1/comments/" + parentId + "/replies?page=1&size=20");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        assertThat(json(replies.body()).path("data").path("list")).as("回复的上下文不因父体被删而蒸发")
                .hasSize(1);
        assertThat(json(replies.body()).path("data").path("list").get(0).path("id").asString())
                .isEqualTo(childId);
    }

    @Test
    @DisplayName("S8.2/S8.3 非作者 403 FORBIDDEN 且不打戳；不存在/非法形状/已删都 404 COMMENT_NOT_FOUND 同形")
    void deleteGuardsOwnershipAndExistence() throws Exception {
        Session owner = register("c-owner@x.com");
        Session stranger = register("c-stranger@x.com");
        String postId = insertPost();
        String id = comment(owner, postId, "mine");

        Resp forbidden = send("DELETE", "/api/v1/comments/" + id, AUTHORIZATION, "Bearer " + stranger.accessToken());
        assertThat(forbidden.status()).as(forbidden.body()).isEqualTo(403);
        assertThat(json(forbidden.body()).path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(jdbc.queryForObject("SELECT deletedAt IS NULL FROM comments WHERE id = ?", Boolean.class, id))
                .as("被拒的删除不留痕").isTrue();

        Resp ghost = send("DELETE", "/api/v1/comments/" + UUID.randomUUID(), AUTHORIZATION,
                "Bearer " + owner.accessToken());
        Resp junkShape = send("DELETE", "/api/v1/comments/not-a-uuid", AUTHORIZATION,
                "Bearer " + owner.accessToken());
        assertThat(ghost.status()).isEqualTo(404);
        assertThat(json(ghost.body()).path("code").asString()).isEqualTo("COMMENT_NOT_FOUND");
        assertThat(junkShape.status()).as(junkShape.body()).isEqualTo(404);
        assertThat(junkShape.body()).as("非法形状与不存在同形：不泄露寻址规则").isEqualTo(ghost.body());

        assertThat(send("DELETE", "/api/v1/comments/" + id, AUTHORIZATION, "Bearer " + owner.accessToken())
                .status()).isEqualTo(204);
        Resp again = send("DELETE", "/api/v1/comments/" + id, AUTHORIZATION, "Bearer " + owner.accessToken());
        assertThat(again.status()).as(again.body()).isEqualTo(404);
        assertThat(again.body()).as("已删与不存在同形：不说出'曾存在'").isEqualTo(ghost.body());
    }

    @Test
    @DisplayName("S6.4 content 校验矩阵：缺失/空/全空白/超 2000 码点/非串 → 400 field=content")
    void validatesContent() throws Exception {
        Session s = register("c-content@x.com");
        String postId = insertPost();

        for (String body : new String[] {
                "{}",
                "{\"content\":\"\"}",
                "{\"content\":\"   \"}",
                "{\"content\":\"" + "字".repeat(2001) + "\"}",
                "{\"content\":123}",
                "{\"content\":null}"}) {
            Resp r = post(s, postId, body);
            assertThat(r.status()).as(body + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("content");
        }
        assertThat(post(s, postId, "{\"content\":\"" + "字".repeat(2000) + "\"}").status())
                .as("2000 码点是闭区间上界（按码点而非 char 数：emoji 不双倍计）").isEqualTo(201);
        assertThat(post(s, postId, "{\"content\":\"" + "🏞".repeat(2000) + "\"}").status())
                .isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("S6.5 帖子三态（offline/不存在/非法 id）在评论读写两侧都是字节同形 404 POST_NOT_FOUND")
    void postStatesAreIndistinguishable() throws Exception {
        Session s = register("c-gate@x.com");
        String offline = insertPost();
        jdbc.update("UPDATE posts SET status = 'offline' WHERE id = ?", offline);

        String offlineBody = sendBody("POST", "/api/v1/posts/" + offline + "/comments",
                "{\"content\":\"c\"}", AUTHORIZATION, "Bearer " + s.accessToken()).body();
        Resp ghost = sendBody("POST", "/api/v1/posts/" + UUID.randomUUID() + "/comments",
                "{\"content\":\"c\"}", AUTHORIZATION, "Bearer " + s.accessToken());
        Resp junk = sendBody("POST", "/api/v1/posts/not-a-uuid/comments",
                "{\"content\":\"c\"}", AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(offlineBody).as("不泄露'存在但下线'").isEqualTo(ghost.body()).isEqualTo(junk.body());
        for (Resp r : new Resp[] {ghost, junk}) {
            assertThat(r.status()).isEqualTo(404);
            assertThat(json(r.body()).path("code").asString()).isEqualTo("POST_NOT_FOUND");
        }
        // 读侧同门：详情端点拿不到的帖，评论列表也拿不到
        Resp read = send("GET", "/api/v1/posts/" + offline + "/comments");
        assertThat(read.status()).isEqualTo(404);
        assertThat(read.body()).isEqualTo(ghost.body());
        assertThat(send("GET", "/api/v1/posts/not-a-uuid/comments").status()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM comments", Integer.class)).isZero();
    }

    @Test
    @DisplayName("S6.6 未登录 401、白名单外字段 UNKNOWN_FIELD、非对象 MALFORMED_REQUEST；删除侧同需 Bearer")
    void entryContractGuards() throws Exception {
        Session s = register("c-entry@x.com");
        String postId = insertPost();

        Resp anon = sendBody("POST", "/api/v1/posts/" + postId + "/comments", "{\"content\":\"c\"}");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asString()).isEqualTo("AUTH_REQUIRED");
        assertThat(send("DELETE", "/api/v1/comments/" + UUID.randomUUID()).status()).isEqualTo(401);

        Resp unknown = post(s, postId, "{\"content\":\"c\",\"userId\":\"injected\"}");
        assertThat(unknown.status()).as(unknown.body()).isEqualTo(400);
        assertThat(json(unknown.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");
        assertThat(json(unknown.body()).path("fieldErrors").get(0).path("field").asString())
                .isEqualTo("userId");

        Resp injectedPost = post(s, postId, "{\"content\":\"c\",\"postId\":\"" + UUID.randomUUID() + "\"}");
        assertThat(injectedPost.status()).as(injectedPost.body()).isEqualTo(400);
        assertThat(json(injectedPost.body()).path("code").asString()).isEqualTo("UNKNOWN_FIELD");

        Resp malformed = post(s, postId, "{");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(json(malformed.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");
        Resp notObject = post(s, postId, "[1,2]");
        assertThat(notObject.status()).isEqualTo(400);
        assertThat(json(notObject.body()).path("code").asString()).isEqualTo("MALFORMED_REQUEST");

        // 读侧匿名可达（游客要能看评论，写才要身份）
        String id = comment(s, postId, "public read");
        assertThat(send("GET", "/api/v1/posts/" + postId + "/comments").status()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/comments/" + id + "/replies").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("L-5 回复列表父评论不存在/非法形状 ⇒ 404 COMMENT_NOT_FOUND；父体软删仍可读回复")
    void repliesRequireExistingParent() throws Exception {
        Session s = register("reply-parent-gate@x.com");
        String postId = insertPost();
        String parentId = comment(s, postId, "parent");
        Resp child = post(s, postId, "{\"content\":\"child\",\"parentCommentId\":\"" + parentId + "\"}");
        assertThat(child.status()).as(child.body()).isEqualTo(201);

        for (String ghost : new String[]{UUID.randomUUID().toString(), "not-a-uuid"}) {
            Resp res = send("GET", "/api/v1/comments/" + ghost + "/replies");
            assertThat(res.status()).as(res.body()).isEqualTo(404);
            assertThat(json(res.body()).path("code").asString()).isEqualTo("COMMENT_NOT_FOUND");
        }

        // 软删父体后行仍在（S8.4）：回复入口不得把回复一起销毁
        Resp deleted = send("DELETE", "/api/v1/comments/" + parentId,
                AUTHORIZATION, "Bearer " + s.accessToken());
        assertThat(deleted.status()).as(deleted.body()).isEqualTo(204);
        Resp replies = send("GET", "/api/v1/comments/" + parentId + "/replies");
        assertThat(replies.status()).as(replies.body()).isEqualTo(200);
        assertThat(json(replies.body()).path("data").path("list").size()).isEqualTo(1);
    }
}
