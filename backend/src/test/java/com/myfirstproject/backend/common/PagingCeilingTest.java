package com.myfirstproject.backend.common;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 分页全局上界的端点冒烟（harden-backend-for-public-launch R6 / 体检 M-5）：
 * 共享 {@code Paging} 与 GuidesService 的 nameEn offset 轨同轮收口，
 * 越界值必须在 SQL 之前以 400 VALIDATION_FAILED(field=page) 返回，不是负 offset 引发的 500。
 */
class PagingCeilingTest extends AbstractIntegrationTest {

    @Test
    @DisplayName("S6.1 共享分页列表端点 page=10001 ⇒ 400 VALIDATION_FAILED，field=page")
    void sharedPagingEndpointRejectsPageAboveCeiling() throws Exception {
        Resp res = send("GET", "/api/v1/posts?page=10001");
        assertThat(res.status()).as(res.body()).isEqualTo(400);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(res.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("page");
    }

    @Test
    @DisplayName("S6.2 nameEn offset 轨 page=2147483647 ⇒ 400 VALIDATION_FAILED（不再 int 溢出成 500）")
    void nameEnOffsetTrackRejectsOverflow() throws Exception {
        Resp res = send("GET", "/api/v1/attractions?sort=nameEn&page=2147483647");
        assertThat(res.status()).as(res.body()).isEqualTo(400);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(res.body()).path("fieldErrors").get(0).path("field").asString()).isEqualTo("page");
    }

    @Test
    @DisplayName("S6.3 上界本身（page=10000）仍正常返回 200 空 items")
    void upperBoundItselfIsStillValid() throws Exception {
        Resp res = send("GET", "/api/v1/posts?page=10000");
        assertThat(res.status()).as(res.body()).isEqualTo(200);
        assertThat(json(res.body()).path("data").path("list").isArray()).isTrue();
    }
}
