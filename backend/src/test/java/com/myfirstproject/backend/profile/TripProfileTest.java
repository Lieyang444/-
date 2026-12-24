package com.myfirstproject.backend.profile;

import java.time.LocalDate;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** R6 trip-profile（spec S6.1–S6.7 同名场景）。 */
class TripProfileTest extends AbstractIntegrationTest {

    private static final String PROFILE = "/api/v1/users/me/trip-profile";
    private String access = null;

    private void loginAs(String email) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + email + "\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asText();
    }

    private Resp get() throws Exception {
        return send("GET", PROFILE, "authorization", "Bearer " + access);
    }

    private Resp patch(String body) throws Exception {
        return sendBody("PATCH", PROFILE, body, "authorization", "Bearer " + access);
    }

    @Test
    @DisplayName("S6.1 未建档 GET：200 全 null 形状（不用 404）；未认证则统一 401 AUTH_REQUIRED")
    void s6_1_getWithoutProfile() throws Exception {
        Resp anon = send("GET", PROFILE);
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        loginAs("p61@x.com");
        Resp r = get();
        assertThat(r.status()).isEqualTo(200);
        JsonNode n = json(r.body());
        assertThat(n.path("exists").asBoolean()).isFalse();
        for (String field : new String[]{"cityCode", "entryDate", "docType", "paymentSetupStatus", "updatedAt"}) {
            assertThat(n.path(field).isNull()).as(field).isTrue();
        }
    }

    @Test
    @DisplayName("S6.2 首次 PATCH：合法四字段 upsert → 200 全字段 + updatedAt；PUT 不提供(405)")
    void s6_2_firstPatchUpsert() throws Exception {
        loginAs("p62@x.com");
        Resp r = patch("{\"cityCode\":\"CN-BJ\",\"entryDate\":\"" + LocalDate.now()
                + "\",\"docType\":\"passport\",\"paymentSetupStatus\":\"alipay\"}");
        assertThat(r.status()).isEqualTo(200);
        JsonNode n = json(r.body());
        assertThat(n.path("exists").asBoolean()).isTrue();
        assertThat(n.path("cityCode").asText()).isEqualTo("CN-BJ");
        assertThat(n.path("docType").asText()).isEqualTo("passport");
        assertThat(n.path("paymentSetupStatus").asText()).isEqualTo("alipay");
        assertThat(n.path("updatedAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
        // 再 GET 同形状（档案页一个代码路径）
        assertThat(json(get().body()).path("cityCode").asText()).isEqualTo("CN-BJ");
        // 架构 §3.1 本期禁 PUT：upsert 由 PATCH 承担（S6.2 裁决），405 同封套
        Resp put = send("PUT", PROFILE, "authorization", "Bearer " + access,
                "content-type", "application/json");
        assertThat(put.status()).isEqualTo(405);
        assertThat(json(put.body()).path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    @DisplayName("S6.3 部分更新：只交 docType，其余原值保留（Merge Patch 语义，缺 key/显式 null 都不触碰）")
    void s6_3_partialUpdate() throws Exception {
        loginAs("p63@x.com");
        String today = LocalDate.now().toString();
        patch("{\"cityCode\":\"CN-SH\",\"entryDate\":\"" + today
                + "\",\"docType\":\"passport\",\"paymentSetupStatus\":\"wechat\"}");
        Resp r = patch("{\"docType\":\"other\"}");
        JsonNode n = json(r.body());
        assertThat(n.path("docType").asText()).isEqualTo("other");
        assertThat(n.path("cityCode").asText()).isEqualTo("CN-SH");
        assertThat(n.path("entryDate").asText()).isEqualTo(today);
        assertThat(n.path("paymentSetupStatus").asText()).isEqualTo("wechat");
        Resp nulls = patch("{\"cityCode\":null,\"paymentSetupStatus\":null}");
        JsonNode m = json(nulls.body());
        assertThat(m.path("cityCode").asText()).isEqualTo("CN-SH");
        assertThat(m.path("paymentSetupStatus").asText()).isEqualTo("wechat");
    }

    @Test
    @DisplayName("S6.4 cityCode：形状 XX-YY + 8 城白名单，任一不满足 → 400 fieldErrors[0].code=CITY_UNKNOWN")
    void s6_4_cityWhitelist() throws Exception {
        loginAs("p64@x.com");
        for (String bad : new String[]{"CN-NJ", "cn-bj", "BJ"}) {
            Resp r = patch("{\"cityCode\":\"" + bad + "\"}");
            assertThat(r.status()).as(bad).isEqualTo(400);
            JsonNode n = json(r.body());
            assertThat(n.path("code").asText()).isEqualTo("VALIDATION_FAILED");
            JsonNode fe = n.path("fieldErrors").get(0);
            assertThat(fe.path("field").asText()).as(bad).isEqualTo("cityCode");
            assertThat(fe.path("code").asText()).as(bad).isEqualTo("CITY_UNKNOWN");
        }
    }

    @Test
    @DisplayName("S6.5 entryDate：窗口 [今天-90, 今天+365] 闭区间；越界/坏形状 → 400 field=entryDate")
    void s6_5_entryDateWindow() throws Exception {
        loginAs("p65@x.com");
        LocalDate today = LocalDate.now(java.time.ZoneOffset.UTC); // 与 Service 同一 UTC 基准
        for (String bad : new String[]{"2026-13-45", today.minusDays(91).toString(),
                today.plusDays(366).toString()}) {
            Resp r = patch("{\"entryDate\":\"" + bad + "\"}");
            assertThat(r.status()).as(bad).isEqualTo(400);
            assertThat(json(r.body()).path("fieldErrors").get(0).path("field").asText())
                    .as(bad).isEqualTo("entryDate");
        }
        // 闭区间边界必须放行（off-by-one 探测器）
        assertThat(patch("{\"entryDate\":\"" + today.minusDays(90) + "\"}").status()).isEqualTo(200);
        assertThat(patch("{\"entryDate\":\"" + today.plusDays(365) + "\"}").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("S6.6 枚举白名单：docType/paymentSetupStatus 越界 → 400 各归其字段；合法值通过")
    void s6_6_enumWhitelists() throws Exception {
        loginAs("p66@x.com");
        Resp a = patch("{\"docType\":\"visa\"}");
        assertThat(a.status()).isEqualTo(400);
        assertThat(json(a.body()).path("fieldErrors").get(0).path("field").asText()).isEqualTo("docType");
        Resp b = patch("{\"paymentSetupStatus\":\"cash\"}");
        assertThat(b.status()).isEqualTo(400);
        assertThat(json(b.body()).path("fieldErrors").get(0).path("field").asText())
                .isEqualTo("paymentSetupStatus");
        assertThat(patch("{\"docType\":\"travelDocument\",\"paymentSetupStatus\":\"both\"}").status())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("S6.7 未知字段（含 body userId）→ 400 UNKNOWN_FIELD，跨用户改期由设计不可达")
    void s6_7_unknownField() throws Exception {
        loginAs("p67@x.com");
        Resp r = patch("{\"userId\":\"deadbeef\",\"docType\":\"passport\"}");
        assertThat(r.status()).isEqualTo(400);
        JsonNode n = json(r.body());
        assertThat(n.path("code").asText()).isEqualTo("UNKNOWN_FIELD");
        assertThat(n.path("fieldErrors").get(0).path("field").asText()).isEqualTo("userId");
    }
}
