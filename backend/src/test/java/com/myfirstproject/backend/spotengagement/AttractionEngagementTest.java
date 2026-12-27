package com.myfirstproject.backend.spotengagement;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** connect-spots-to-backend S8.1/R8 基座：engagement 读面计数与三态门同形 404。 */
class AttractionEngagementTest extends AbstractIntegrationTest {

    @Test
    void anonymousEngagementIsZeroAndUnknownOrDraftAreByteIdentical404() throws Exception {
        AttractionEngagementFixture.attraction(jdbc, "open-spot", "published");
        AttractionEngagementFixture.attraction(jdbc, "draft-spot", "draft");

        Resp ok = send("GET", "/api/v1/attractions/open-spot/engagement");
        assertThat(ok.status()).as(ok.body()).isEqualTo(200);
        assertThat(json(ok.body()).toString())
                .isEqualTo("{\"favorited\":false,\"commentCount\":0,\"favoriteCount\":0}");

        Resp missing = send("GET", "/api/v1/attractions/does-not-exist/engagement");
        Resp draft = send("GET", "/api/v1/attractions/draft-spot/engagement");
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("ATTRACTION_NOT_FOUND");
        assertThat(draft.body()).isEqualTo(missing.body());
    }
}
