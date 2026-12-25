package com.myfirstproject.backend.community;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-community-placeholder tasks 2.1（community spec R2）：waitlist 收集端点的契约面。
 * 全程不带 Bearer——这是社区上线前唯一的公开写面，匿名可达本身即断言对象（否则 R1 空实现）。
 */
class WaitlistTest extends AbstractIntegrationTest {

    private Resp join(String bodyJson) throws Exception {
        return sendBody("POST", "/api/v1/community/waitlist", bodyJson);
    }

    @Test
    @DisplayName("R2 首次提交：匿名 201 + data 只有 alreadyOnList=false，email 规范化后入库")
    void firstJoinReturns201() throws Exception {
        Resp res = join("{\"email\":\"  WaitList@X.com  \"}");
        assertThat(res.status()).isEqualTo(201);
        assertThat(json(res.body()).propertyNames()).containsExactly("code", "message", "data");
        assertThat(json(res.body()).path("code").asText()).isEqualTo("OK");
        assertThat(json(res.body()).path("message").asText()).isNotBlank();
        assertThat(json(res.body()).path("data").propertyNames()).containsExactly("alreadyOnList");
        assertThat(json(res.body()).path("data").path("alreadyOnList").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM community_waitlist", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT email FROM community_waitlist", String.class))
                .as("trim + lowercase 入库（唯一键在 collation 层，规范化让重复以幂等而非 500 呈现）")
                .isEqualTo("waitlist@x.com");
    }

    @Test
    @DisplayName("R2 重复提交：同一 email 换个大小写/空格 → 200 幂等，表里仍只有一行")
    void duplicateJoinIsIdempotent() throws Exception {
        assertThat(join("{\"email\":\"dup@X.com\"}").status()).isEqualTo(201);
        Resp again = join("{\"email\":\"  DUP@x.COM  \"}");
        assertThat(again.status()).isEqualTo(200);
        assertThat(json(again.body()).path("code").asText()).isEqualTo("OK");
        assertThat(json(again.body()).path("data").path("alreadyOnList").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM community_waitlist", Integer.class))
                .as("去重是收集面的底线：重复不得产生第二行").isEqualTo(1);
    }

    @Test
    @DisplayName("R2 缺失/非串 email → 400 VALIDATION_FAILED 且 fieldErrors 指向 email")
    void missingOrNonStringEmailFails() throws Exception {
        for (String body : new String[] {"{}", "{\"email\":null}", "{\"email\":42}"}) {
            Resp res = join(body);
            assertThat(res.status()).isEqualTo(400);
            assertThat(json(res.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(res.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("email");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM community_waitlist", Integer.class)).isZero();
    }

    @Test
    @DisplayName("R2 形状非法/超 254 码点 → 400 VALIDATION_FAILED（与 account S1.3 同一校验器）")
    void malformedOrOverlongEmailFails() throws Exception {
        for (String email : new String[] {"not-an-email", "a@b", "no-at.example.com", "sp ace@x.com",
                "a".repeat(250) + "@x.com"}) {
            Resp res = join("{\"email\":\"" + email + "\"}");
            assertThat(res.status()).as("email=%s", email).isEqualTo(400);
            assertThat(json(res.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(json(res.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("email");
        }
    }

    @Test
    @DisplayName("公开写面同样吃全局契约：白名单外字段 → 400 UNKNOWN_FIELD")
    void unknownFieldRejected() throws Exception {
        Resp res = join("{\"email\":\"ok@x.com\",\"admin\":true}");
        assertThat(res.status()).isEqualTo(400);
        assertThat(json(res.body()).path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(json(res.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("admin");
    }

    @Test
    @DisplayName("公开写面同样吃全局契约：坏 JSON / 非对象 → 400 MALFORMED_REQUEST")
    void malformedBodyRejected() throws Exception {
        assertThat(json(join("{").body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(json(join("[1,2]").body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
        assertThat(json(join("\"just a string\"").body()).path("code").asText()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    @DisplayName("响应不回显 email（收集面只报状态，个人信息不回线上）")
    void responseNeverEchoesEmail() throws Exception {
        Resp res = join("{\"email\":\"privacy@x.com\"}");
        assertThat(res.body()).doesNotContain("privacy@x.com");
    }
}
