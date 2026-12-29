package com.myfirstproject.backend.qa;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * specs/qa R10（本 change 新增）：对话侧两把只读工具的形状与零副作用。
 *
 * <p>工具不经 HTTP 面（R10 不进帧协议），故本类直接注入注册表调用——这也正是 design D5 的风险面：
 * "绕开控制器直调服务"只躲得开得开限流、躲不开 PV，所以零 PV 必须在服务调用层钉，而不是在 HTTP 用例里顺手带过。
 */
class AttractionToolsTest extends AbstractIntegrationTest {

    @Autowired
    AiToolRegistry registry;

    // ===== 种子 =====

    /** 直插景点+攻略（GuidesQueryTest 同法）；status 同时打到两张表，用于钉"两表都 published 才可见"。 */
    private String seedAttraction(String slug, String city, String nameEn, String status) {
        return seedAttraction(slug, city, nameEn, status, status);
    }

    private String seedAttraction(String slug, String city, String nameEn, String attrStatus, String guideStatus) {
        String attrId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, nameZh, slug, cityCode, addressEn, openHours,"
                        + " ticketPriceNote, coverUrl, transport, description, status, createdAt, updatedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                attrId, nameEn, nameEn + "中文", slug, city, "No.4 " + nameEn + " Road",
                "[{\"day\":\"Mon-Sun\",\"open\":\"08:30\",\"close\":\"17:00\"}]", "¥60",
                "https://cdn.test/" + slug + ".jpg",
                "[{\"mode\":\"subway\",\"line\":\"1\",\"station\":\"" + slug + "\"}]",
                "A short intro for " + nameEn + ".", attrStatus, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, passportChannelNote,"
                        + " docsRequired, paymentNote, checklist, sourceLinks, lastVerifiedAt, status, publishedAt,"
                        + " createdAt, updatedAt) VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), attrId, "# " + nameEn, "专用通道", "[\"passport\"]", "支付宝可用",
                "[\"带证件\"]", "[{\"title\":\"官网\",\"url\":\"https://official.test\"}]", LocalDate.now(),
                guideStatus, guideStatus.equals("published") ? now : null, now, now);
        return attrId;
    }

    private void seedTag(String name) {
        jdbc.update("INSERT INTO tags (id, name, slug) VALUES (?, ?, ?)", UUID.randomUUID().toString(), name,
                name.toLowerCase().replace(' ', '-'));
    }

    private void tagAttraction(String slug, String tagName) {
        jdbc.update("INSERT INTO attraction_tags (attractionId, tagId)"
                        + " SELECT a.id, t.id FROM attractions a JOIN tags t ON t.name = ? WHERE a.slug = ?",
                tagName, slug);
    }

    // ===== 页浏览快照（S10.2）=====

    /** 两张 PV 表的全量行拼成有序字符串——"逐字节相等"即这份快照相等（含 pv 计数与 visitorHash）。 */
    private List<String> pvSnapshot() {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT targetType, targetId, date, pv FROM page_view_stats ORDER BY 1, 2, 3")) {
            out.add("stats|" + r.get("targetType") + "|" + r.get("targetId") + "|" + r.get("date") + "|" + r.get("pv"));
        }
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT targetType, targetId, date, visitorHash FROM page_view_visitors ORDER BY 1, 2, 3")) {
            out.add("visitor|" + r.get("targetType") + "|" + r.get("targetId") + "|" + r.get("date") + "|" + r.get("visitorHash"));
        }
        return out;
    }

    /** PV 走单线程异步写（PvService.recordAsync）：调用方必须等尾巴落地再数，否则断言恒真。 */
    private void awaitPvTail() throws InterruptedException {
        Thread.sleep(300);
    }

    // ===== S10.2 只读与零副作用 =====

    @Test
    @DisplayName("S10.2 两把工具连调 3 轮后两张 PV 表快照逐字节不变；对照：同 slug 的 HTTP 详情读会 +1")
    void s10_2_toolReadsWriteNoPageView_httpDetailReadProvesTheAssertionHasTeeth() throws Exception {
        seedAttraction("forbidden-city", "CN-BJ", "Forbidden City", "published");
        List<String> before = pvSnapshot();

        for (int i = 0; i < 3; i++) {
            assertThat(registry.invoke("get_attraction", "{\"slug\":\"forbidden-city\"}"))
                    .as("第 " + i + " 轮 get_attraction 应有料").contains("Forbidden City");
            assertThat(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\"}"))
                    .as("第 " + i + " 轮 search_attractions 应有料").contains("forbidden-city");
        }
        awaitPvTail();

        List<String> after = pvSnapshot();
        assertThat(after).as("工具调用零页浏览（基线快照如下：" + before + "）").isEqualTo(before).isEmpty();

        // 对照项：断言有牙——公开读面就在同一张表上写 PV（GuidesService.detail 末尾 recordAsync）
        assertThat(send("GET", "/api/v1/attractions/forbidden-city").status()).isEqualTo(200);
        for (int i = 0; i < 60 && pvSnapshot().isEmpty(); i++) {
            Thread.sleep(50);
        }
        assertThat(pvSnapshot()).as("同一 slug 经 HTTP 详情读确实灌了 PV").isNotEmpty();
    }

    // ===== S10.1 注册面 =====

    @Test
    @DisplayName("S10.1 注册表 schema 名字集 == 实现名字集；每张 schema 键集为 type/function{name,description,parameters}")
    @SuppressWarnings("unchecked")
    void s10_1_schemaNameSetEqualsImplementationNameSet() {
        List<Map<String, Object>> schemas = registry.schemas();
        List<String> schemaNames = new ArrayList<>();
        for (Map<String, Object> s : schemas) {
            assertThat(s.keySet()).as("schema 顶层键集").containsExactlyInAnyOrder("type", "function");
            assertThat(s.get("type")).isEqualTo("function");
            Map<String, Object> fn = asMap(s.get("function"));
            assertThat(fn.keySet()).as("function 键集").containsExactlyInAnyOrder("name", "description", "parameters");
            assertThat(fn.get("name")).as("工具必须有名字").isInstanceOf(String.class);
            assertThat((String) fn.get("description")).as("工具描述不能空（模型据此决定调不调）").isNotBlank();
            Map<String, Object> params = asMap(fn.get("parameters"));
            assertThat(params.keySet()).as("parameters 键集").containsExactlyInAnyOrder("type", "properties", "required");
            assertThat(params.get("type")).isEqualTo("object");
            List<String> required = (List<String>) params.get("required");
            assertThat(required).as("required 必须是 properties 的子集")
                    .isSubsetOf(((Map<String, Object>) params.get("properties")).keySet());
            schemaNames.add((String) fn.get("name"));
        }

        assertThat(schemaNames).containsExactlyInAnyOrder("search_attractions", "get_attraction");
        // D2 的代价钉法：schema 手写、实现另写，漏一边即静默不可用 —— 两边名字集必须相等
        assertThat(registry.implementedNames()).containsExactlyInAnyOrderElementsOf(schemaNames);
    }

    // ===== S10.2 与公开读同口径（design D5 的代价钉法）=====

    @Test
    @DisplayName("S10.2 toolFact 的键集恰为紧凑八字段，且与 detail 同 slug 的同名字段值逐字相等")
    void s10_2_toolFactSharedFieldValuesAreIdenticalToDetail() throws Exception {
        seedAttraction("temple-of-heaven", "CN-BJ", "Temple of Heaven", "published");
        Resp r = send("GET", "/api/v1/attractions/temple-of-heaven");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        JsonNode detail = json(r.body()).path("attraction");

        JsonNode fact = toolJson(registry.invoke("get_attraction", "{\"slug\":\"temple-of-heaven\"}"));

        assertThat(keys(fact)).as("紧凑投影键集（design 定版）")
                .containsExactly("slug", "nameEn", "nameZh", "cityCode", "openHours", "ticketPriceNote",
                        "transport", "description");
        for (String field : List.of("nameEn", "nameZh", "cityCode", "openHours", "ticketPriceNote", "transport",
                "description")) {
            assertThat(fact.path(field)).as("同名字段 %s 不得两套口径", field).isEqualTo(detail.path(field));
        }
        assertThat(fact.path("slug").asString()).isEqualTo("temple-of-heaven");
    }

    @Test
    @DisplayName("S10.2 景点 draft、攻略 draft、根本不存在三种情况：工具结果同形（不可分辨），公开读同样 404")
    void s10_2_draftAndOfflineAreInvisibleToToolExactlyLikePublicRead() throws Exception {
        seedAttraction("draft-both", "CN-BJ", "Draft Both", "draft");
        seedAttraction("attr-pub-guide-draft", "CN-BJ", "Attr Pub Guide Draft", "published", "draft");

        String ghost = registry.invoke("get_attraction", "{\"slug\":\"never-existed\"}");

        for (String slug : List.of("draft-both", "attr-pub-guide-draft")) {
            Resp r = send("GET", "/api/v1/attractions/" + slug);
            assertThat(r.status()).as("公开读：%s 必须 404", slug).isEqualTo(404);
            String toolResult = registry.invoke("get_attraction", "{\"slug\":\"" + slug + "\"}");
            assertThat(toolResult).as("%s 的查不到与不存在同形", slug).isEqualTo(ghost);
            assertThat(toolResult).as("不得把内部状态/名字回给模型").doesNotContain("Draft").doesNotContain(slug);
        }
        assertThat(json(ghost).path("error").asString()).as("查不到=给模型看的错误结果").isNotBlank();
    }

    // ===== S10.4（4.4）取数口径 =====

    @Test
    @DisplayName("S10.4 search 按 cityCode 过滤：只回该城、数组形状、每项含 slug/nameEn/cityCode")
    void s10_4_searchFiltersByCityCode() {
        seedAttraction("forbidden-city", "CN-BJ", "Forbidden City", "published");
        seedAttraction("temple-of-heaven", "CN-BJ", "Temple of Heaven", "published");
        seedAttraction("yu-garden", "CN-SH", "Yu Garden", "published");

        JsonNode items = toolJson(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\"}"));

        assertThat(items.isArray()).as(items.toString()).isTrue();
        assertThat(items).hasSize(2);
        for (JsonNode item : items) {
            assertThat(item.path("cityCode").asString()).isEqualTo("CN-BJ");
            assertThat(item.path("slug").asString()).isIn("forbidden-city", "temple-of-heaven");
            assertThat(item.path("nameEn").asString()).isNotBlank();
        }
    }

    @Test
    @DisplayName("S10.4 search 按 tag 过滤：只回打了该标签的景点（取值域来自 tags 表，非硬编码）")
    void s10_4_searchFiltersByTag() {
        seedTag("Landmarks");
        seedTag("Temples");
        seedAttraction("forbidden-city", "CN-BJ", "Forbidden City", "published");
        seedAttraction("temple-of-heaven", "CN-BJ", "Temple of Heaven", "published");
        tagAttraction("forbidden-city", "Landmarks");

        JsonNode items = toolJson(registry.invoke("search_attractions", "{\"tag\":\"landmarks\"}"));

        assertThat(items).as(items.toString()).hasSize(1);
        assertThat(items.get(0).path("slug").asString()).isEqualTo("forbidden-city");
    }

    @Test
    @DisplayName("S10.4 keyword 只做英文名子串过滤：命中名字，绝不命中简介（不发明全文检索）")
    void s10_4_keywordIsNameSubstringOnlyNotFullText() {
        seedAttraction("temple-of-heaven", "CN-BJ", "Temple of Heaven", "published");
        seedAttraction("summer-palace", "CN-BJ", "Summer Palace", "published");
        // 把 "temple" 塞进 Summer Palace 的简介：若 keyword 走全文/多列匹配就会误命中
        jdbc.update("UPDATE attractions SET description = ? WHERE slug = ?",
                "Near a great temple and a lake.", "summer-palace");

        JsonNode items = toolJson(registry.invoke("search_attractions", "{\"keyword\":\"temple\"}"));

        assertThat(items).as("大小写不敏感的 nameEn 子串").hasSize(1);
        assertThat(items.get(0).path("slug").asString()).isEqualTo("temple-of-heaven");
    }

    @Test
    @DisplayName("S10.4 limit：区间内照办（2 条），缺省与越界（0 / 99）一律夹到 5 条")
    void s10_4_limitHonouredInRangeAndClampedOutOfRange() {
        for (int i = 1; i <= 7; i++) {
            seedAttraction("spot-" + i, "CN-BJ", "Spot " + i, "published");
        }

        assertThat(toolJson(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\",\"limit\":2}")))
                .as("区间内照办").hasSize(2);
        assertThat(toolJson(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\",\"limit\":99}")))
                .as("上越界夹到 5").hasSize(5);
        assertThat(toolJson(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\",\"limit\":0}")))
                .as("下越界回落 5").hasSize(5);
        assertThat(toolJson(registry.invoke("search_attractions", "{\"cityCode\":\"CN-BJ\"}")))
                .as("缺省 5（不是列表页的 20）").hasSize(5);
    }

    @Test
    @DisplayName("S10.4 命中 0 条时回空数组 []（不报错、不编造），由模型自己声明查不到")
    void s10_4_noMatchReturnsEmptyArray() {
        seedAttraction("forbidden-city", "CN-BJ", "Forbidden City", "published");

        assertThat(registry.invoke("search_attractions", "{\"cityCode\":\"CN-SH\"}")).isEqualTo("[]");
    }

    // ===== S10.6（4.5）工具错误口径 =====

    @Test
    @DisplayName("S10.6 未知工具名 / 参数非 JSON / slug 非法形状 / 未知 city：一律回错误 JSON，不抛异常不 5xx")
    void s10_6_toolMisuseComesBackAsErrorJsonInsteadOfAnException() {
        String[][] badCalls = {
                {"no_such_tool", "{}"},                                        // 名字未知
                {"get_attraction", "{not json"},                               // arguments 非法 JSON
                {"get_attraction", "{\"slug\":\"Not A Slug!!\"}"},             // slug 形状非法
                {"get_attraction", "null"},                                    // 参数整体是 null
                {"search_attractions", "{\"cityCode\":\"XX-YY\"}"},            // 城市不在白名单 ⇒ list 抛 CITY_UNKNOWN
                {"search_attractions", "{\"tag\":\"no-such-tag\"}"},           // 标签不在字典 ⇒ list 抛 TAG_UNKNOWN
                {"search_attractions", "{\"cityCode\":42}"},                   // 类型不对
        };

        for (String[] call : badCalls) {
            String name = call[0];
            String args = call[1];
            assertThatCode(() -> registry.invoke(name, args))
                    .as("invoke(%s, %s) 不得抛异常（S10.6：不得冒泡到 HTTP 层、不得 5xx）", name, args)
                    .doesNotThrowAnyException();
            JsonNode result = toolJson(registry.invoke(name, args));
            assertThat(result.isObject()).as("%s 的错误必须是 JSON 对象：%s", name, result).isTrue();
            assertThat(result.path("error").asString()).as("%s 的错误要给模型看", name).isNotBlank();
            assertThat(result.toString()).as("不得回 Java 异常栈").doesNotContain("at com.myfirstproject");
        }
    }

    // ===== 小工具 =====

    private static List<String> keys(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.propertyNames().forEach(out::add);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        assertThat(o).isInstanceOf(Map.class);
        return (Map<String, Object>) o;
    }

    /** 工具返回给模型的都是 JSON 字符串；此处解析以便断言。 */
    private static JsonNode toolJson(String raw) {
        return json(raw);
    }
}
