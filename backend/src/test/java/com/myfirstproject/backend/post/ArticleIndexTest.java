package com.myfirstproject.backend.post;

import java.util.List;
import java.util.UUID;

import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * expand-rag-knowledge-base tasks 2.5（guides S7.1/S7.7）：{@code articles} 的三处索引入队点。
 *
 * <p>本类只钉 outbox 形状（draft 零行 / 进入 published ⇒ UPSERT / 退出 published ⇒ DELETE /
 * 硬删 ⇒ DELETE，且 version 按文档单调 +1）；消费者侧的语料装配与"删除后向量行归 0"在
 * {@code guides/index/IndexPipelineTest}（嵌入桩在场）覆盖，两处不重复起桩。
 */
class ArticleIndexTest extends AbstractIntegrationTest {

    private static final String COLLECTION = "/api/v1/articles";
    private static final String PASSWORD = "correct-horse-9";

    private String token;

    private void register() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"ix-" + UUID.randomUUID() + "@x.com\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        token = json(r.body()).path("accessToken").asString();
    }

    private String create(String title, String content, String status) throws Exception {
        String body = "{\"title\":\"" + title + "\",\"content\":\"" + content + "\""
                + (status == null ? "" : ",\"status\":\"" + status + "\"") + "}";
        Resp r = sendBody("POST", COLLECTION, body, "authorization", "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        return json(r.body()).path("data").path("id").asString();
    }

    private int put(String id, String body) throws Exception {
        return sendBody("PUT", COLLECTION + "/" + id, body, "authorization", "Bearer " + token).status();
    }

    private List<String> rowsOf(String articleId) {
        return jdbc.queryForList("SELECT op FROM index_outbox WHERE sourceType = 'article' AND sourceId = ?"
                + " ORDER BY version", String.class, articleId);
    }

    @Test
    @DisplayName("S7.7 draft 零 outbox 行；draft→published 入 UPSERT；published 内正文改动 version++")
    void draftLeaksNothingAndPublishEnqueuesUpsert() throws Exception {
        register();
        String id = create("Draft lede", "not indexed", null);
        assertThat(rowsOf(id)).as("默认 draft ⇒ 零 outbox 行（索引不得成为 draft 零泄漏的旁路）").isEmpty();

        assertThat(put(id, "{\"status\":\"published\"}")).isEqualTo(200);
        assertThat(rowsOf(id)).containsExactly("UPSERT");

        assertThat(put(id, "{\"content\":\"rewritten\"}")).isEqualTo(200);
        assertThat(rowsOf(id)).containsExactly("UPSERT", "UPSERT");
        assertThat(jdbc.queryForList("SELECT version FROM index_outbox WHERE sourceType = 'article'"
                        + " AND sourceId = ? ORDER BY version", Integer.class, id))
                .as("version 按文档单调 +1（IndexOutbox 单一口径）")
                .containsExactly(1, 2);
    }

    @Test
    @DisplayName("S7.7 published→draft 入队 DELETE：撤回的内容不得继续被检索引用")
    void publishedBackToDraftEnqueuesDelete() throws Exception {
        register();
        String id = create("Withdrawn", "published then pulled", "published");
        assertThat(rowsOf(id)).containsExactly("UPSERT");

        assertThat(put(id, "{\"status\":\"draft\"}")).isEqualTo(200);
        assertThat(rowsOf(id)).containsExactly("UPSERT", "DELETE");
        assertThat(jdbc.queryForObject("SELECT status FROM articles WHERE id = ?", String.class, id))
                .isEqualTo("draft");
    }

    @Test
    @DisplayName("S7.2 articles 是硬删表：删除同事务入队 DELETE（库里不得留指向已消失文章的 chunk）")
    void hardDeleteEnqueuesDeleteInSameTransaction() throws Exception {
        register();
        String id = create("To be deleted", "bye", "published");
        assertThat(put(id, "{\"title\":\"Renamed before delete\"}")).isEqualTo(200);

        Resp r = send("DELETE", COLLECTION + "/" + id, "authorization", "Bearer " + token);
        assertThat(r.status()).as(r.body()).isEqualTo(204);
        assertThat(rowsOf(id)).as("UPSERT(v1) + UPSERT(v2) + DELETE(v3)").containsExactly("UPSERT", "UPSERT", "DELETE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM articles WHERE id = ?", Integer.class, id)).isZero();
    }

    @Test
    @DisplayName("写失败不留 outbox 行：403（非 owner）与 404（不存在）都零入队")
    void failedWritesLeaveNoOutboxRows() throws Exception {
        register();
        String foreign = create("Someone else's", "mine", "published");
        List<String> before = rowsOf(foreign);

        register();   // 换一位用户：非 owner
        assertThat(sendBody("PUT", COLLECTION + "/" + foreign, "{\"status\":\"draft\"}",
                "authorization", "Bearer " + token).status()).isEqualTo(403);
        assertThat(sendBody("PUT", COLLECTION + "/00000000-0000-7000-8000-000000000000",
                "{\"status\":\"draft\"}", "authorization", "Bearer " + token).status()).isEqualTo(404);
        assertThat(rowsOf(foreign)).as("被拒的写不得留下索引副作用").isEqualTo(before);
    }
}
