package com.myfirstproject.backend.guides;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * add-attraction-relations R11（S11.1–S11.4）：{@code GET /api/v1/attractions} 的可选排序。
 *
 * <p>本类的重心不是"新序对不对"，而是<b>旧序一个字节都没动</b>：默认排序是已签字的兼容面
 * （游标 HMAC 绑 (city,tag)、在途游标已在客户端手里），所以 S11.1 用<b>响应体字节相等</b>
 * 而不是"看起来一样"来钉。新轨（nameEn）只在越界口径上与 community R13 有一处有意差异——
 * size 超上限是 400 而非钳制（S11.2 的 1–20 是硬区间，见 design D5）。
 */
class GuidesSortTest extends AbstractIntegrationTest {

    private static final String LIST = "/api/v1/attractions";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
    private static final char SEP = 1;   // CursorService payload 的段间分隔符 U+0001

    /** 直插 published 景点+攻略（GuidesQueryTest 同法）→ attrId；guideId 供决胜键用例钉位。 */
    private String seed(String slug, String nameEn, String city, LocalDateTime publishedAt, String guideId) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, 'published', ?, ?)",
                attrId, nameEn, slug, city, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, ?, ?, 'published', ?, ?, ?)",
                guideId, attrId, "[{\"title\":\"o\",\"url\":\"https://official.test\"}]",
                TODAY, publishedAt, now, now);
        return attrId;
    }

    private String seed(String slug, String nameEn, String city, LocalDateTime publishedAt) {
        return seed(slug, nameEn, city, publishedAt, UUID.randomUUID().toString());
    }

    private static List<String> names(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("items").forEach(n -> out.add(n.path("nameEn").asText()));
        return out;
    }

    private static List<String> fields(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldErrors").forEach(fe -> out.add(fe.path("field").asText()));
        return out;
    }

    /** 隐去易变的 nextCursor 令牌，用于响应体字节比对（游标本身另有 {@link #cursorCore} 口径）。 */
    private static String maskCursor(String body) {
        return body.replaceAll("\"nextCursor\":\"[^\"]*\"", "\"nextCursor\":null");
    }

    /** 游标 payload 去掉第五段 exp（签发时刻+TTL）后的前四段——这部分才该跨请求逐字节相同。 */
    private static String cursorCore(String cursor) {
        String payload = new String(java.util.Base64.getUrlDecoder()
                .decode(cursor.substring(0, cursor.lastIndexOf('.'))), java.nio.charset.StandardCharsets.UTF_8);
        return payload.substring(0, payload.lastIndexOf(SEP));
    }

    /** S11.4：非法 sort 是校验错误，不回落默认、不 500（community R13 S13.7 同判）。 */
    private void assertSortRejected(String query) throws Exception {
        Resp r = send("GET", LIST + query);
        assertThat(r.status()).as("sort 非法值不回落默认：%s → %s", query, r.body()).isEqualTo(400);
        JsonNode body = json(r.body());
        assertThat(body.path("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fields(body)).as("field 钉在 sort 上").containsExactly("sort");
    }

    // ===== S11.1 缺省路径逐字节不变 =====

    @Test
    @DisplayName("S11.1 缺省与 sort=publishedAt 零漂移（游标除 exp 段外同源）；在途游标照常可用；多余参数仍忽略")
    void defaultTrackIsByteIdentical() throws Exception {
        for (int i = 1; i <= 23; i++) {
            seed("s11-bj-" + i, "Site " + i, "CN-BJ", LocalDateTime.now().minusMinutes(23 - i));
        }
        seed("s11-sh-x", "Shanghai only", "CN-SH", LocalDateTime.now());

        Resp plain = send("GET", LIST + "?city=CN-BJ");
        assertThat(plain.status()).isEqualTo(200);
        assertThat(names(json(plain.body())).get(0)).as("现状序：publishedAt DESC 最新在前")
                .isEqualTo("Site 23");
        Resp explicit = send("GET", LIST + "?city=CN-BJ&sort=publishedAt");
        String cursor = json(plain.body()).path("nextCursor").asText();

        // 游标第五段是"签发时刻+15min"（CursorService.create），两次请求各签一次 →
        // 整响应体字节相等在这里根本不成立（红态取证钉下的事实）。可钉的口径拆三条，一条比一条硬：
        assertThat(json(explicit.body()).path("items").toString())
                .as("items 数组字节一致：投影与定序零漂移")
                .isEqualTo(json(plain.body()).path("items").toString());
        assertThat(maskCursor(explicit.body()))
                .as("隐去游标令牌后响应体字节一致").isEqualTo(maskCursor(plain.body()));
        assertThat(cursorCore(cursor))
                .as("游标前四段（绑定A/绑定B/排序键/id）同源：sort 未进 HMAC 绑定槽，绑定仍是 (city,tag)")
                .isEqualTo(cursorCore(json(explicit.body()).path("nextCursor").asText()));

        assertThat(cursor).as("23 条 → 签出游标").isNotBlank();
        Resp page2 = send("GET", LIST + "?city=CN-BJ&cursor=" + cursor);
        Resp page2Explicit = send("GET", LIST + "?city=CN-BJ&sort=publishedAt&cursor=" + cursor);
        assertThat(json(page2.body()).path("items")).as("部署前形态签出的游标不作废").hasSize(3);
        assertThat(maskCursor(page2Explicit.body())).as("第二页同样零漂移").isEqualTo(maskCursor(page2.body()));
        assertThat(send("GET", LIST + "?city=CN-BJ&cursor="
                + json(explicit.body()).path("nextCursor").asText()).status())
                .as("显式拼写签出的游标打回缺省拼写照样可用——两条拼写是同一条 SQL").isEqualTo(200);

        assertThat(send("GET", LIST + "?city=CN-BJ&pageHint=1").status())
                .as("未登记参数仍忽略（非 body 白名单域，S1.5 判例）").isEqualTo(200);
    }

    @Test
    @DisplayName("S11.1 默认排序上出现 page/size → 400 field=参数名（双分页机制禁并存）")
    void offsetParamsRejectedOnDefaultTrack() throws Exception {
        seed("s11-p1", "Page One", "CN-BJ", LocalDateTime.now());

        for (String q : List.of("?page=2", "?size=10", "?sort=publishedAt&page=1", "?sort=publishedAt&size=5")) {
            Resp r = send("GET", LIST + q);
            assertThat(r.status()).as(q).isEqualTo(400);
            JsonNode body = json(r.body());
            assertThat(body.path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(fields(body)).as("field=越界的那个参数名，不笼统报 sort").containsExactly(
                    q.contains("page") ? "page" : "size");
        }
    }

    // ===== S11.2 nameEn 升序 + offset 分页 =====

    @Test
    @DisplayName("S11.2 sort=nameEn 名称升序 + offset 翻页：page=2&size=2 取第 3–4 位、nextCursor 恒 null")
    void nameEnTrackOffsets() throws Exception {
        LocalDateTime base = LocalDateTime.now();
        seed("s11-a", "Alpha Gate", "CN-BJ", base.minusDays(5));
        seed("s11-b", "Bravo Temple", "CN-BJ", base.minusDays(4));
        seed("s11-c", "Charlie Pagoda", "CN-BJ", base.minusDays(3));
        seed("s11-d", "Delta Lake", "CN-BJ", base.minusDays(2));
        seed("s11-e", "Echo Park", "CN-BJ", base.minusDays(1));

        Resp all = send("GET", LIST + "?sort=nameEn");
        assertThat(all.status()).as(all.body()).isEqualTo(200);
        JsonNode body = json(all.body());
        assertThat(new ArrayList<>(body.propertyNames())).as("响应键集不扩（page 不进公开面）")
                .containsExactly("items", "nextCursor");
        assertThat(names(body)).as("缺省 size=20 一页装下，名称升序与发布时间无关")
                .containsExactly("Alpha Gate", "Bravo Temple", "Charlie Pagoda", "Delta Lake", "Echo Park");
        assertThat(body.path("nextCursor").isNull()).as("offset 轨游标不签出即不发（S11.2）").isTrue();

        JsonNode p2 = json(send("GET", LIST + "?sort=nameEn&size=2&page=2").body());
        assertThat(names(p2)).as("全序第 3–4 位").containsExactly("Charlie Pagoda", "Delta Lake");
        assertThat(p2.path("nextCursor").isNull()).isTrue();

        JsonNode tail = json(send("GET", LIST + "?sort=nameEn&size=2&page=9").body());
        assertThat(tail.path("items")).as("越过末尾 → 200 空 items（S1.3 精神）").isEmpty();
        assertThat(tail.path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("S11.2 决胜键 g.id：同 nameEn 按攻略 id ASC，与 publishedAt 无关（确定序）")
    void nameEnTieBreakIsGuideIdAsc() throws Exception {
        LocalDateTime base = LocalDateTime.now();
        seed("s11-tie-b", "Same Name", "CN-BJ", base.minusDays(1), "00000000-0000-0000-0000-00000000000b");
        seed("s11-tie-a", "Same Name", "CN-BJ", base.minusDays(9), "00000000-0000-0000-0000-00000000000a");
        seed("s11-tie-c", "Same Name", "CN-BJ", base.minusDays(5), "00000000-0000-0000-0000-00000000000c");

        List<String> slugs = new ArrayList<>();
        json(send("GET", LIST + "?sort=nameEn").body()).path("items").forEach(n -> slugs.add(n.path("slug").asText()));
        assertThat(slugs).as("id ASC 决胜：发布时间在此毫无话语权（否则序为 b,c,a）")
                .containsExactly("s11-tie-a", "s11-tie-b", "s11-tie-c");
    }

    @Test
    @DisplayName("S11.2 与 city/tag 筛选共存：筛选谓词不因排序轨失守，nameEn 轨照旧 offset")
    void nameEnCoexistsWithFilters() throws Exception {
        String tagId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, 'temples', 'temples')", tagId);
        LocalDateTime base = LocalDateTime.now();
        String bjZebra = seed("s11-f-bj1", "Zebra Temple", "CN-BJ", base.minusDays(1));
        seed("s11-f-bj2", "Yak Temple", "CN-BJ", base.minusDays(2));   // 不打标：tag 轨必须滤掉
        String shAardvark = seed("s11-f-sh1", "Aardvark Temple", "CN-SH", base.minusDays(3));
        jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", bjZebra, tagId);
        jdbc.update("INSERT INTO attraction_tags (attractionId, tagId) VALUES (?, ?)", shAardvark, tagId);

        Resp byCity = send("GET", LIST + "?sort=nameEn&city=CN-SH");
        assertThat(byCity.status()).as(byCity.body()).isEqualTo(200);
        assertThat(names(json(byCity.body()))).as("city 谓词不因排序轨而失守").containsExactly("Aardvark Temple");

        Resp byTag = send("GET", LIST + "?sort=nameEn&tag=temples&size=1&page=2");
        assertThat(byTag.status()).as(byTag.body()).isEqualTo(200);
        assertThat(names(json(byTag.body()))).as("tag 子查询与排序轨正交；第 2 页是筛选后的第 2 位")
                .containsExactly("Zebra Temple");
    }

    @Test
    @DisplayName("S11.2 越界页参数 400 field=对应参数；size 超 20 是拒、不是钳制；一次报全")
    void offsetParamBounds() throws Exception {
        seed("s11-bound", "Boundary Site", "CN-BJ", LocalDateTime.now());

        for (String q : List.of("?sort=nameEn&page=0", "?sort=nameEn&page=-1", "?sort=nameEn&page=abc")) {
            Resp r = send("GET", LIST + q);
            assertThat(r.status()).as(q).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(fields(json(r.body()))).containsExactly("page");
        }
        for (String q : List.of("?sort=nameEn&size=0", "?sort=nameEn&size=-3", "?sort=nameEn&size=abc",
                "?sort=nameEn&size=21")) {
            Resp r = send("GET", LIST + q);
            assertThat(r.status()).as(q + " → " + r.body()).isEqualTo(400);
            assertThat(json(r.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
            assertThat(fields(json(r.body()))).as("size 硬区间 1–20：21 不钳制为 20").containsExactly("size");
        }

        assertThat(send("GET", LIST + "?sort=nameEn&size=20").status()).as("20 是合法上界").isEqualTo(200);

        Resp both = send("GET", LIST + "?sort=nameEn&page=0&size=99");
        assertThat(both.status()).isEqualTo(400);
        assertThat(fields(json(both.body()))).as("多违例一次报全（Paging 同族）")
                .containsExactlyInAnyOrder("page", "size");
    }

    // ===== S11.3 排序与游标组合拒绝 =====

    @Test
    @DisplayName("S11.3 sort=nameEn + cursor → 400 INVALID_CURSOR（同一游标缺省时照常可用）")
    void cursorOnNameEnTrackIsInvalidCursor() throws Exception {
        for (int i = 1; i <= 21; i++) {
            seed("s11-c-" + i, "Cursor Site " + i, "CN-BJ", LocalDateTime.now().minusMinutes(21 - i));
        }
        String cursor = json(send("GET", LIST + "?city=CN-BJ").body()).path("nextCursor").asText();
        assertThat(cursor).isNotBlank();

        Resp combo = send("GET", LIST + "?sort=nameEn&cursor=" + cursor);
        assertThat(combo.status()).as(combo.body()).isEqualTo(400);
        assertThat(json(combo.body()).path("code").asText())
                .as("不给\"忽略 cursor 当第一页\"的伪装空间").isEqualTo("INVALID_CURSOR");

        Resp comboWithFilter = send("GET", LIST + "?sort=nameEn&city=CN-BJ&cursor=" + cursor);
        assertThat(json(comboWithFilter.body()).path("code").asText())
                .as("共存筛选不改变组合裁决").isEqualTo("INVALID_CURSOR");

        Resp tamperedOnNameEn = send("GET", LIST + "?sort=nameEn&cursor=not-a-real-cursor");
        assertThat(json(tamperedOnNameEn.body()).path("code").asText())
                .as("坏游标打到本轨同码：结论与游标内容无关").isEqualTo("INVALID_CURSOR");

        Resp sameCursor = send("GET", LIST + "?city=CN-BJ&cursor=" + cursor);
        assertThat(sameCursor.status()).as(sameCursor.body()).isEqualTo(200);
        assertThat(json(sameCursor.body()).path("items")).hasSize(1);
    }

    // ===== S11.4 非法 sort 值 =====

    @Test
    @DisplayName("S11.4 sort=pv / 空串 / \"nameEn desc\" / 大小写变体 → 400 field=sort（现值集恰 {publishedAt,nameEn}）")
    void illegalSortValuesAreValidationErrors() throws Exception {
        seed("s11-iv", "Illegal Probe", "CN-BJ", LocalDateTime.now());

        assertSortRejected("?sort=pv");
        assertSortRejected("?sort=");            // 空串不是"缺省"
        assertSortRejected("?sort=nameEn%20desc");
        assertSortRejected("?sort=NameEn");      // 白名单精确匹配，不做大小写归一
        assertSortRejected("?sort=rating");      // change 2 未开区间：现在就是非法值
        assertSortRejected("?sort=favorite");

        Resp filterTogether = send("GET", LIST + "?city=CN-BJ&sort=pv");
        assertThat(filterTogether.status()).isEqualTo(400);
        assertThat(fields(json(filterTogether.body()))).as("与合法筛选共存时仍只报 sort")
                .containsExactly("sort");

        Resp badCityAndSort = send("GET", LIST + "?city=XX-YY&sort=pv");
        assertThat(badCityAndSort.status()).isEqualTo(400);
        assertThat(fields(json(badCityAndSort.body()))).as("继承 S1.4 裁决：筛选值先判，既有响应零改动")
                .containsExactly("city");
    }
}
