package com.myfirstproject.backend.contract;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * api-contract R1/R2：后端接口面的文档面（specs/api-contract）。
 *
 * 文档由 controller 层自动导出（仓库里没有第二份接口清单），所以这里只断言"形状是否如实"：
 * 匿名可读、只有 bearer、写门头与 SSE 双 media type 都写进文档。整体漂移由
 * 同包 OpenApiContractSnapshotTest 的规范化快照差集守。
 */
class OpenApiContractTest extends AbstractIntegrationTest {

    private JsonNode doc() throws Exception {
        Resp r = send("GET", "/v3/api-docs");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        return json(r.body());
    }

    private static List<String> keys(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    /** S1.1 三条文档路径匿名可达（文档描述的是接口形状，不是数据）。 */
    @Test
    void s1_1_docsAreAnonymousReadableJsonAndYaml() throws Exception {
        Resp r = send("GET", "/v3/api-docs");
        assertThat(r.header("content-type")).contains("json");
        JsonNode d = json(r.body());
        assertThat(d.path("openapi").asString()).startsWith("3.");
        assertThat(keys(d.path("paths"))).isNotEmpty();

        Resp yaml = send("GET", "/v3/api-docs.yaml");
        assertThat(yaml.status()).as(yaml.body()).isEqualTo(200);
        assertThat(yaml.body()).contains("openapi:").contains("paths:");

        Resp ui = send("GET", "/swagger-ui.html");
        assertThat(ui.status()).as("Swagger UI 入口").isIn(200, 302, 307);
    }

    /** S1.1 覆盖面：每个能力域都要出现在 paths 里（漏面 = 文档失去意义）。 */
    @Test
    void s1_1_pathsCoverEveryControllerArea() throws Exception {
        assertThat(keys(doc().path("paths")))
            .contains("/api/v1/health", "/api/v1/auth/register", "/api/v1/auth/login",
                      "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/auth/me",
                      "/api/v1/users/me/trip-profile", "/api/v1/attractions", "/api/v1/ask",
                      "/api/v1/home/sections");
    }

    /** S1.1 端点带请求体/响应体 schema，不是只有方法+路径的空壳。 */
    @Test
    void s1_1_operationsCarryRequestAndResponseSchemas() throws Exception {
        JsonNode login = doc().path("paths").path("/api/v1/auth/login").path("post");
        assertThat(login.path("requestBody").path("content")).isNotEmpty();
        assertThat(login.path("responses").path("200").path("content")).isNotEmpty();
    }

    /** S1.1 放行只针对文档路径：匿名打受保护端点仍是 401（放行没有外溢）。 */
    @Test
    void s1_1_docAllowlistDoesNotLeakToBusinessEndpoints() throws Exception {
        Resp protectedCall = send("GET", "/api/v1/auth/me");
        assertThat(protectedCall.status()).isEqualTo(401);
        assertThat(protectedCall.body()).contains("\"code\":\"AUTH_REQUIRED\"");
    }

    /** S2.2 安全方案只有 bearer：后端拒收 Cookie，文档不得宣称有 cookie 会话。 */
    @Test
    void s2_2_onlyBearerSecuritySchemeNoCookie() throws Exception {
        JsonNode schemes = doc().path("components").path("securitySchemes");
        assertThat(keys(schemes)).isNotEmpty();
        for (Map.Entry<String, JsonNode> e : schemes.properties()) {
            assertThat(e.getKey()).isEqualTo("bearerAccessJwt");
            assertThat(e.getValue().path("type").asString()).isEqualTo("http");
            assertThat(e.getValue().path("scheme").asString()).isEqualTo("bearer");
        }
        assertThat(doc().toString()).doesNotContain("apiKey").doesNotContain("\"cookie\"");
    }

    /** S2.2 反向核查：文档里没有 BFF 的形状（/api/bff/* 不属于后端）。 */
    @Test
    void s2_2_docsContainNoBffPaths() throws Exception {
        assertThat(keys(doc().path("paths"))).noneMatch(p -> p.startsWith("/api/bff"));
    }

    /**
     * S2.1（文档这一半）：所有写方法都声明了 required 的 x-bff-client 头。
     * 行为那一半（带头过门 / 去头 403 BFF_CLIENT_REQUIRED）见 CredentialPolicyWriteGateTest
     * 与 OpenApiDisabledTest.s4_2——两边合起来才是"按文档调用不会被写门挡住"。
     */
    @Test
    void s2_1_everyWriteOpDeclaresTheBffClientHeaderAsRequired() throws Exception {
        List<String> missing = new ArrayList<>();
        List<String> notRequired = new ArrayList<>();
        for (Map.Entry<String, JsonNode> path : doc().path("paths").properties()) {
            for (Map.Entry<String, JsonNode> op : path.getValue().properties()) {
                if (!Set.of("post", "put", "patch", "delete").contains(op.getKey())) {
                    continue;
                }
                JsonNode header = headerParam(op.getValue(), "x-bff-client");
                if (header.isMissingNode()) {
                    missing.add(op.getKey().toUpperCase() + " " + path.getKey());
                } else if (!header.path("required").asBoolean()) {
                    notRequired.add(op.getKey().toUpperCase() + " " + path.getKey());
                }
            }
        }
        assertThat(missing).as("写方法漏声明写门头（照文档调用会一律 403）").isEmpty();
        assertThat(notRequired).as("写门头必须是 required").isEmpty();
    }

    /** S2.3 ask 的 200 同时列 text/event-stream 与 application/json，并指向 specs/qa 而不是内嵌事件定义。 */
    @Test
    void s2_3_askListsBothMediaTypesAndPointsAtTheQaSpec() throws Exception {
        JsonNode ask = doc().path("paths").path("/api/v1/ask").path("post");
        JsonNode ok = ask.path("responses").path("200");
        // 200 恒为 SSE：handler 显式 contentType(text/event-stream)；application/json 只属于
        // SSE 开启前的失败（4xx）。挂在 200 上就是"200 可以是 JSON 对象"的假陈述。
        assertThat(keys(ok.path("content"))).containsExactly("text/event-stream");
        assertThat(doc().path("paths").path("/api/v1/ask").path("post").path("responses").findValues("content")
                .toString()).contains("application/json");   // 端点级仍是两种 media type（R2）
        assertThat(ask.path("description").asString()).contains("specs/qa");
        assertThat(ok.path("content").path("text/event-stream").path("schema").path("description").asString())
                .contains("specs/qa");
        assertThat(ok.path("content").path("text/event-stream").path("schema").path("properties").isMissingNode())
                .as("事件字段不内嵌第二份定义（事实源是 specs/qa）").isTrue();
        assertThat(doc().path("components").path("schemas").path("StreamingResponseBody").isMissingNode())
                .as("Java 返回类型名不进契约面").isTrue();
        JsonNode failure = doc().path("paths").path("/api/v1/ask").path("post").path("responses").path("429");
        assertThat(failure.path("content").path("application/json").path("schema").path("$ref").asString())
                .endsWith("/ApiError");
    }

    /** 413 可达面申报：全局 64KB JSON 体闸与图片上传体积/维度闸共用 ApiError 封套。 */
    @Test
    void s2_3_413DeclarationsCoverBodyGateAndImageUpload() throws Exception {
        JsonNode d = doc();
        JsonNode body413 = d.path("paths").path("/api/v1/auth/login").path("post")
                .path("responses").path("413");
        assertThat(body413.path("description").asString()).contains("PAYLOAD_TOO_LARGE");
        assertThat(body413.path("content").path("application/json").path("schema").path("$ref").asString())
                .isEqualTo("#/components/schemas/ApiError");
        JsonNode image413 = d.path("paths").path("/api/v1/chat/images").path("post")
                .path("responses").path("413");
        assertThat(image413.path("description").asString()).contains("IMAGE_TOO_LARGE");
    }

    /** 2.3 抽查：401 / 400 / 429 三类错误响应用的是同一个封套组件，不是各写一份。 */
    @Test
    void s2_3_errorResponsesAllRefTheSharedEnvelope() throws Exception {
        JsonNode paths = doc().path("paths");
        assertThat(refOf(paths, "/api/v1/auth/me", "get", "401")).isEqualTo("#/components/schemas/ApiError");
        assertThat(refOf(paths, "/api/v1/auth/login", "post", "400")).isEqualTo("#/components/schemas/ApiError");
        assertThat(refOf(paths, "/api/v1/attractions", "get", "429")).isEqualTo("#/components/schemas/ApiError");
        JsonNode envelope = doc().path("components").path("schemas").path("ApiError");
        assertThat(keys(envelope.path("properties")))
                .containsExactlyInAnyOrder("code", "message", "fieldErrors", "traceId");
        // 取值域不复制进文档：抄一份错误码表就是第二个事实源
        assertThat(envelope.path("properties").path("code").path("enum").isMissingNode()).isTrue();
        assertThat(envelope.path("properties").path("code").path("description").asString())
                .contains("specs/error-codes.md");
    }

    /**
     * R5 S5.1 申报 ↔ 实况逐条对照：handler 运行时真返回的 2xx，必须出现在该 operation 申报的
     * responses 键集里。这里各取一类落点（ResponseEntity.noContent() 与 status(CREATED)），
     * 状态码由真实调用得到，不写死"应该是几"——写死就把测试变成了实现的复读。
     */
    @Test
    @DisplayName("R5 S5.1 noContent() 落点：实况 204 必须在申报里，且 204 不带 content")
    void s5_1_noContentEndpointsDeclare204() throws Exception {
        Session s = register("contract-r5-logout@x.com");
        Resp logout = send("POST", "/api/v1/auth/logout", AUTHORIZATION, bearer(s));
        assertThat(logout.status()).as(logout.body()).isEqualTo(204);

        JsonNode responses = doc().path("paths").path("/api/v1/auth/logout").path("post").path("responses");
        assertThat(keys(responses))
                .as("POST /api/v1/auth/logout 运行时返回 204，文档申报 %s 里没有它", keys(responses))
                .contains("204");
        assertThat(responses.path("204").path("content").isMissingNode())
                .as("204 无响应体，申报里不得带 content").isTrue();
    }

    /** S5.1 的另一半 + S5.4 的实证半边：这里断言的是"实际返回 201 且文档申报了 201"，两半同时成立。 */
    @Test
    @DisplayName("R5 S5.1 status(CREATED) 落点：实况 201 必须在申报里")
    void s5_1_createdEndpointsDeclare201() throws Exception {
        Session s = register("contract-r5-write@x.com");
        Resp created = sendBody("POST", "/api/v1/articles",
                "{\"title\":\"R5\",\"content\":\"c\",\"status\":\"published\"}",
                AUTHORIZATION, bearer(s));
        assertThat(created.status()).as(created.body()).isEqualTo(201);

        JsonNode responses = doc().path("paths").path("/api/v1/articles").path("post").path("responses");
        assertThat(keys(responses))
                .as("POST /api/v1/articles 运行时返回 201，文档申报 %s 里没有它", keys(responses))
                .contains("201");
    }

    /**
     * R5 S5.2 条件 201 端点双申报：三处"命中创建 201、命中已存在 200"的 toggle 端点，文档 SHALL
     * 同时申报 200 与 201。两个键都由真实调用取得（首发 + 重放各一次），不是照注解抄——抄就把
     * "文档与运行时一致"这条断言降级成了"注解与自己一致"。
     */
    @Test
    @DisplayName("R5 S5.2 条件 201 端点必须同时申报 200 与 201")
    void s5_2_conditionalCreatedEndpointsDeclareBoth200And201() throws Exception {
        Session s = register("contract-r5-toggles@x.com");
        String auth = bearer(s);

        String waitlist = "{\"email\":\"contract-r5-waitlist@x.com\"}";
        assertThat(sendBody("POST", "/api/v1/community/waitlist", waitlist).status())
                .as("waitlist 首次报名").isEqualTo(201);
        assertThat(sendBody("POST", "/api/v1/community/waitlist", waitlist).status())
                .as("waitlist 重复报名").isEqualTo(200);

        String postId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO posts (id, title, bodyMd, status, replyCount, publishedAt, createdAt, updatedAt)"
                + " VALUES (?, 'R5', 'body', 'open', 0, ?, ?, ?)", postId, now, now, now);
        assertThat(send("POST", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, auth).status())
                .as("posts 收藏首发").isEqualTo(201);
        assertThat(send("POST", "/api/v1/posts/" + postId + "/favorite", AUTHORIZATION, auth).status())
                .as("posts 收藏重放").isEqualTo(200);

        Resp article = sendBody("POST", "/api/v1/articles",
                "{\"title\":\"R5-fav\",\"content\":\"c\",\"status\":\"published\"}", AUTHORIZATION, auth);
        String articleId = json(article.body()).path("data").path("id").asString();
        assertThat(send("POST", "/api/v1/articles/" + articleId + "/favorite", AUTHORIZATION, auth).status())
                .as("articles 收藏首发").isEqualTo(201);
        assertThat(send("POST", "/api/v1/articles/" + articleId + "/favorite", AUTHORIZATION, auth).status())
                .as("articles 收藏重放").isEqualTo(200);

        JsonNode paths = doc().path("paths");
        for (String[] op : new String[][] {{"/api/v1/community/waitlist", "post"},
                {"/api/v1/posts/{id}/favorite", "post"}, {"/api/v1/articles/{id}/favorite", "post"}}) {
            List<String> declared = keys(paths.path(op[0]).path(op[1]).path("responses"));
            assertThat(declared).as("%s %s 运行时既回 200 又回 201，申报 %s 缺键",
                    op[1].toUpperCase(), op[0], declared).contains("200", "201");
        }
    }

    /**
     * R5 S5.3 可达业务错误码进申报：409 EMAIL_TAKEN 由业务代码抛出（specs/auth S1.2），运行时可达却
     * 从未申报。409 用真实重复注册取得。顺带钉一条护栏：显式 @ApiResponse 会把 springdoc 自动导出的
     * 成功码一起抹掉（S5.2 实测），所以这里同时要求 201 仍在。
     */
    @Test
    @DisplayName("R5 S5.3 register 的可达 409 必须申报且引用 ApiError")
    void s5_3_registerDeclaresTheReachable409() throws Exception {
        String body = "{\"email\":\"contract-r5-409@x.com\",\"password\":\"" + PASSWORD + "\"}";
        assertThat(sendBody("POST", "/api/v1/auth/register", body).status())
                .as("首次注册").isEqualTo(201);
        assertThat(sendBody("POST", "/api/v1/auth/register", body).status())
                .as("重复注册").isEqualTo(409);

        JsonNode responses = doc().path("paths").path("/api/v1/auth/register").path("post").path("responses");
        assertThat(keys(responses)).as("register 运行时可达 409，且成功码不得因显式申报 409 而消失").contains("409", "201");
        assertThat(responses.path("409").path("content").path("application/json").path("schema").path("$ref").asString())
                .as("错误响应引用统一封套，不内联第二份错误体定义（R2）").endsWith("/ApiError");
    }

    private static final String PASSWORD = "correct-horse-9";
    private static final String AUTHORIZATION = "authorization";

    private record Session(String userId, String accessToken) {}

    private static String bearer(Session s) {
        return "Bearer " + s.accessToken();
    }

    private Session register(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static JsonNode headerParam(JsonNode operation, String name) {
        for (JsonNode p : operation.path("parameters")) {
            if (name.equalsIgnoreCase(p.path("name").asString()) && "header".equals(p.path("in").asString())) {
                return p;
            }
        }
        return JsonNodeFactory.instance.missingNode();
    }

    private static String refOf(JsonNode paths, String path, String verb, String status) {
        return paths.path(path).path(verb).path("responses").path(status)
                .path("content").path("application/json").path("schema").path("$ref").asString();
    }
}
