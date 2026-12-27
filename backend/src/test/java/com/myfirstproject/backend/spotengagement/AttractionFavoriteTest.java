package com.myfirstproject.backend.spotengagement;

import java.util.ArrayList;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** connect-spots-to-backend S8.1/S8.3：景点收藏幂等、计数真实与鉴权/存在性边界。 */
class AttractionFavoriteTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "correct-horse-9";
    private int seq;

    private record Session(String userId, String accessToken) {}

    private Session register() throws Exception {
        seq++;
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"af-" + seq + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        JsonNode n = json(r.body());
        return new Session(n.path("user").path("id").asString(), n.path("accessToken").asString());
    }

    private static ArrayList<String> keys(JsonNode node) {
        ArrayList<String> out = new ArrayList<>(node.propertyNames());
        return out;
    }

    @Test
    void favoriteIsIdempotentAndCountsAreReal() throws Exception {
        Session s = register();
        AttractionEngagementFixture.attraction(jdbc, "fav-spot", "published");
        String url = "/api/v1/attractions/fav-spot/favorite";

        Resp first = send("POST", url, "authorization", "Bearer " + s.accessToken());
        assertThat(first.status()).as(first.body()).isEqualTo(201);
        assertThat(keys(json(first.body()))).containsExactly("alreadyFavorited");
        assertThat(json(first.body()).path("alreadyFavorited").asBoolean()).isFalse();

        Resp again = send("POST", url, "authorization", "Bearer " + s.accessToken());
        assertThat(again.status()).as(again.body()).isEqualTo(200);
        assertThat(json(again.body()).path("alreadyFavorited").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attraction_favorites WHERE userId = ?",
                Integer.class, s.userId())).isEqualTo(1);

        Resp eng = send("GET", "/api/v1/attractions/fav-spot/engagement",
                "authorization", "Bearer " + s.accessToken());
        assertThat(json(eng.body()).toString())
                .isEqualTo("{\"favorited\":true,\"commentCount\":0,\"favoriteCount\":1}");
        Resp anonEng = send("GET", "/api/v1/attractions/fav-spot/engagement");
        assertThat(json(anonEng.body()).toString())
                .isEqualTo("{\"favorited\":false,\"commentCount\":0,\"favoriteCount\":1}");

        Resp off = send("DELETE", url, "authorization", "Bearer " + s.accessToken());
        assertThat(off.status()).as(off.body()).isEqualTo(204);
        assertThat(send("DELETE", url, "authorization", "Bearer " + s.accessToken()).status()).isEqualTo(204);
        assertThat(json(send("GET", "/api/v1/attractions/fav-spot/engagement").body()).toString())
                .isEqualTo("{\"favorited\":false,\"commentCount\":0,\"favoriteCount\":0}");
    }

    @Test
    void anonymousWrite401AndUnknownDraft404ByteIdentical() throws Exception {
        Session s = register();
        AttractionEngagementFixture.attraction(jdbc, "draft-fav", "draft");

        Resp anon = send("POST", "/api/v1/attractions/fav-spot/favorite");
        assertThat(anon.status()).isEqualTo(401);
        assertThat(json(anon.body()).path("code").asText()).isEqualTo("AUTH_REQUIRED");

        Resp missing = send("POST", "/api/v1/attractions/no-such/favorite",
                "authorization", "Bearer " + s.accessToken());
        Resp draft = send("POST", "/api/v1/attractions/draft-fav/favorite",
                "authorization", "Bearer " + s.accessToken());
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(missing.body()).path("code").asText()).isEqualTo("ATTRACTION_NOT_FOUND");
        assertThat(draft.body()).isEqualTo(missing.body());
    }
}
