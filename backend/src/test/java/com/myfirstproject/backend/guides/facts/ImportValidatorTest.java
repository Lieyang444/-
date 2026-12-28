package com.myfirstproject.backend.guides.facts;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.myfirstproject.backend.common.ApiException.FieldError;
import com.myfirstproject.backend.guides.ContentFields;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R13 S13.1–S13.3 校验矩阵（design D2），纯函数轨：零 Spring、零 DB、零网络。
 *
 * <p>快照用仓库里的真实 fixture（{@code docs/collect/snapshots/fixture/}），故这条轨同时钉住
 * 两件事：证据子串门真的在读文件；以及"来源无字段 ⇒ 0 产出"的携程壳页 fixture 形状。
 * 时钟经 {@link ImportValidator.Ctx#now()} 钉死，用例不随运行日期抖动。
 */
class ImportValidatorTest {

    private static final ObjectMapper OM = JsonMapper.builder().build();
    private static final SnapshotStore STORE = new SnapshotStore("docs/collect/snapshots");
    private static final String OFFICIAL = "fixture/official__www.dpm.org.cn__visit.txt";
    private static final String OTA_SHELL = "fixture/ota__you.ctrip.com__sight__beijing1__1.txt";
    private static final String ATTR_ID = "11111111-1111-1111-1111-111111111111";
    private static final String SHA_OFFICIAL = sha(OFFICIAL);

    private static final ImportValidator.Ctx CTX = new ImportValidator.Ctx() {
        @Override
        public Optional<SnapshotStore.Snapshot> snapshot(String snapshotPath) {
            return STORE.read(snapshotPath);
        }

        @Override
        public boolean attractionExists(String attractionId) {
            return ATTR_ID.equals(attractionId);
        }

        @Override
        public LocalDateTime now() {
            return LocalDateTime.of(2026, 12, 28, 0, 0);
        }
    };

    private static String sha(String relPath) {
        return STORE.read(relPath).orElseThrow().sha256();
    }

    private static JsonNode json(String raw) {
        return OM.readTree(raw);
    }

    /** 一条合法候选，测试按点改一处，避免每个用例重写整包。 */
    private static ObjectNode fact() {
        return (ObjectNode) json("""
                {"attractionId":"%s","sourceKind":"official",
                 "sourceUrl":"https://www.dpm.org.cn/visit/hours.html",
                 "sourceTitle":"参观服务_故宫博物院","capturedAt":"2026-12-27T01:02:03.456Z",
                 "snapshotPath":"%s","snapshotSha":"%s","extractor":"run.mjs@fixture",
                 "fields":{"openHours":{"value":[{"day":"Tue","open":"08:30","close":"17:00"}],
                                        "evidence":"08:30 开馆"},
                           "ticketPriceNote":{"value":"大门票 旺季 60 元，淡季 40 元",
                                              "evidence":"大门票 旺季 60 元"}}}
                """.formatted(ATTR_ID, OFFICIAL, SHA_OFFICIAL));
    }

    private static JsonNode bodyOf(JsonNode... facts) {
        ObjectNode body = OM.createObjectNode();
        var arr = body.putArray("facts");
        for (JsonNode f : facts) {
            arr.add(f);
        }
        return body;
    }

    private static List<String> fieldsOf(List<FieldError> errs) {
        return errs.stream().map(FieldError::field).toList();
    }

    @Test
    void cleanCandidateParsesWithNormalizedValues() {
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(fact()), CTX);
        assertThat(out.errors()).isEmpty();
        assertThat(out.parsed()).hasSize(1);
        ImportValidator.Parsed p = out.parsed().get(0);
        assertThat(p.attractionId()).isEqualTo(ATTR_ID);
        assertThat(p.sourceKind()).isEqualTo("official");
        assertThat(p.snapshotSha()).isEqualTo(SHA_OFFICIAL);
        assertThat(p.capturedAt()).isEqualTo(LocalDateTime.of(2026, 12, 27, 1, 2, 3, 456_000_000));
        assertThat(p.values()).containsOnlyKeys("openHours", "ticketPriceNote");
        assertThat(p.values().get("openHours").isArray()).isTrue();
        assertThat(p.values().get("ticketPriceNote").asString()).isEqualTo("大门票 旺季 60 元，淡季 40 元");
    }

    @Test
    void evidenceMustBeVerbatimSubstringOfSnapshot() {
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields").path("ticketPriceNote")).put("evidence","大门票 旺季 80 元");
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].fields.ticketPriceNote.evidence");
        assertThat(out.errors().get(0).message()).contains("verbatim");
        assertThat(out.parsed()).isEmpty();
    }

    @Test
    void evidenceOver200CodePointsIsRejectedEvenWhenPresentInSnapshot() {
        String longQuote = "。".repeat(201);
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields").path("ticketPriceNote")).put("evidence",longQuote);
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].fields.ticketPriceNote.evidence");
    }

    @Test
    void missingEvidenceIsRefusedNotTreatedAsUnquoted() {
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields").path("openHours")).remove("evidence");
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].fields.openHours.evidence");
    }

    @Test
    void missingSnapshotFileFailsOnSnapshotShaField() {
        ObjectNode f = fact();
        f.put("snapshotPath", "fixture/does-not-exist.txt").put("snapshotSha", "0".repeat(64));
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].snapshotSha");
    }

    @Test
    void snapshotContentMismatchFailsOnSnapshotShaFieldNotOnEvidence() {
        ObjectNode f = fact();
        f.put("snapshotPath", OTA_SHELL); // 形状合法的另一个文件，但 sha 对不上
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].snapshotSha");
        assertThat(out.errors().get(0).message()).contains("does not match snapshotSha");
    }

    @Test
    void pathTraversalAndAbsolutePathAreUnreadableNotFatal() {
        assertThat(STORE.read("../README.md")).isEmpty();
        assertThat(STORE.read("fixture/../../docs/collect/README.md")).isEmpty();
        assertThat(STORE.read("/etc/passwd")).isEmpty();
        assertThat(STORE.read("C:/windows/win.ini")).isEmpty();
        assertThat(STORE.read(null)).isEmpty();

        ObjectNode f = fact();
        f.put("snapshotPath", "../../proposal.md");
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].snapshotSha");
    }

    @Test
    void tooManyFactsReportsOnceAtBatchLevel() {
        JsonNode[] many = new JsonNode[ImportValidator.MAX_FACTS + 1];
        java.util.Arrays.fill(many, json("{}"));
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(many), CTX);
        assertThat(out.errors()).hasSize(1);
        assertThat(out.errors().get(0).field()).isEqualTo("facts");
        assertThat(out.errors().get(0).code()).isEqualTo("TOO_MANY_FACTS");
    }

    @Test
    void missingOrEmptyFactsIsAFieldErrorNotAnEmptySuccess() {
        assertThat(fieldsOf(ImportValidator.validate(json("{}"), CTX).errors())).containsExactly("facts");
        assertThat(fieldsOf(ImportValidator.validate(json("{\"facts\":[]}"), CTX).errors()))
                .containsExactly("facts");
        assertThat(ImportValidator.validate(json("{\"facts\":3}"), CTX).errors()).hasSize(1);
    }

    @Test
    void geoAndCoverAreOutsideTheCollectionSurface() {
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields")).putObject("lat").put("value", 39.9).put("evidence", "08:30 开馆");
        ((ObjectNode) f.path("fields")).putObject("coverUrl").put("value", "https://x/y.jpg")
                .put("evidence", "08:30 开馆");
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly(
                "facts[0].fields.lat", "facts[0].fields.coverUrl");
        assertThat(out.errors()).allSatisfy(e -> assertThat(e.code()).isEqualTo("UNKNOWN_FIELD"));
    }

    @Test
    void unknownKeysOnFactAndOnEntryAreBothUnknownField() {
        ObjectNode f = fact();
        f.put("status", "published");
        ((ObjectNode) f.path("fields").path("openHours")).put("confidence", 0.9);
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].status", "facts[0].fields.openHours.confidence");
        assertThat(out.errors()).allSatisfy(e -> assertThat(e.code()).isEqualTo("UNKNOWN_FIELD"));
    }

    @Test
    void sourceKindOutsideEnumIsUnknownFieldPerS131() {
        JsonNode f = fact().put("sourceKind", "scraped");
        ImportValidator.Outcome out = ImportValidator.validate(bodyOf(f), CTX);
        assertThat(out.errors()).hasSize(1);
        assertThat(out.errors().get(0).field()).isEqualTo("facts[0].sourceKind");
        assertThat(out.errors().get(0).code()).isEqualTo("UNKNOWN_FIELD");
    }

    @Test
    void capturedAtMustBeIsoMillisUtcAndNotInTheFuture() {
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(fact().put("capturedAt",
                "2026-12-27T01:02:03Z")), CTX).errors())).containsExactly("facts[0].capturedAt");
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(fact().put("capturedAt",
                "2026-12-29T00:00:00.000Z")), CTX).errors())).containsExactly("facts[0].capturedAt");
        ObjectNode noCapturedAt = fact();
        noCapturedAt.remove("capturedAt"); // 注意：Jackson 3 的 remove 返回被摘掉的节点，不能内联进 bodyOf
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(noCapturedAt), CTX).errors()))
                .containsExactly("facts[0].capturedAt");
    }

    @Test
    void sourceUrlMustBeHttpsAndAttractionIdMustResolve() {
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(fact().put("sourceUrl",
                "http://www.dpm.org.cn/visit/hours.html")), CTX).errors()))
                .containsExactly("facts[0].sourceUrl");

        JsonNode bogus = fact().put("attractionId", "22222222-2222-2222-2222-222222222222");
        ImportValidator.Outcome notMatched = ImportValidator.validate(bodyOf(bogus), CTX);
        assertThat(notMatched.errors()).hasSize(1);
        assertThat(notMatched.errors().get(0).field()).isEqualTo("facts[0].attractionId");
        assertThat(notMatched.errors().get(0).code()).isEqualTo("FACT_NOT_MATCHED");

        // 未对齐候选（新景点）在导入面合法：对齐是人工动作，只能在 accept 被拒（S14.3）
        ObjectNode unalignedFact = fact();
        unalignedFact.remove("attractionId");
        ImportValidator.Outcome unaligned = ImportValidator.validate(bodyOf(unalignedFact), CTX);
        assertThat(unaligned.errors()).isEmpty();
        assertThat(unaligned.parsed().get(0).attractionId()).isNull();
    }

    @Test
    void ratingIsCheckedButOnlyUpToTheCandidate() {
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields")).putObject("rating").put("value", 9.9).put("evidence", "08:30 开馆");
        assertThat(ImportValidator.validate(bodyOf(f), CTX).errors()).isEmpty();
        assertThat(ImportValidator.APPLY_WHITELIST).doesNotContain("rating");
        assertThat(ImportValidator.FIELD_WHITELIST).contains("rating");

        JsonNode bad = fact();
        ((ObjectNode) bad.path("fields")).putObject("rating").put("value", 10.0).put("evidence", "08:30 开馆");
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(bad), CTX).errors()))
                .containsExactly("facts[0].fields.rating");
    }

    @Test
    void everyViolationInOnePassSoTheOperatorFixesOnce() {
        ImportValidator.Outcome out = ImportValidator.validate(
                bodyOf(fact().put("sourceUrl", "http://x"), fact().put("extractor", "x".repeat(61))), CTX);
        assertThat(fieldsOf(out.errors())).containsExactly("facts[0].sourceUrl", "facts[1].extractor");
        assertThat(out.parsed()).isEmpty();
    }

    /**
     * 防复制校验（tasks 1.3 的验收点）：候选侧的值闸与 admin 写面必须是<b>同一条规则</b>。
     * AdminContentService 的四个私有校验助手现在都是一行委托到 {@link ContentFields}，
     * 故这里比对 ContentFields 与 ImportValidator 的边界即等于比对两条写面的边界。
     */
    @Test
    void valueCapsAreTheSameRuleAsTheAdminWriteSurface() {
        for (int n : new int[]{120, 121}) {
            String name = repeat('名', n);
            List<FieldError> adminErrs = new ArrayList<>();
            ObjectNode adminBody = OM.createObjectNode();
            adminBody.put("nameEn", name);
            ContentFields.textOrErr(adminBody, "nameEn", 120, true, adminErrs);

            ObjectNode f = fact();
            ((ObjectNode) f.path("fields")).putObject("nameEn").put("value", name).put("evidence", "08:30 开馆");
            List<FieldError> factErrs = ImportValidator.validate(bodyOf(f), CTX).errors();

            assertThat(adminErrs).as("ContentFields nameEn @%d cp 应%s", n, n > 120 ? "拒" : "受")
                    .hasSize(n > 120 ? 1 : 0);
            assertThat(factErrs).as("候选侧与写面同边界（@%d cp）", n).hasSize(adminErrs.size());
        }
        // openHours 形状（≤7 项、day 枚举、HH:mm）同一条规则：8 项在两侧都拒
        ObjectNode f = fact();
        ((ObjectNode) f.path("fields")).set("openHours", json("""
                {"value":[{"day":"Mon","open":"08:30","close":"17:00"},{"day":"Tue","open":"08:30","close":"17:00"},
                          {"day":"Wed","open":"08:30","close":"17:00"},{"day":"Thu","open":"08:30","close":"17:00"},
                          {"day":"Fri","open":"08:30","close":"17:00"},{"day":"Sat","open":"08:30","close":"17:00"},
                          {"day":"Sun","open":"08:30","close":"17:00"},{"day":"Mon","open":"09:00","close":"16:00"}],
                 "evidence":"08:30 开馆"}"""));
        assertThat(fieldsOf(ImportValidator.validate(bodyOf(f), CTX).errors()))
                .containsExactly("facts[0].fields.openHours");
        List<FieldError> adminErrs = new ArrayList<>();
        String eight = String.join(",", java.util.Collections.nCopies(8, "\"x\""));
        ContentFields.openHoursJson(json("{\"openHours\":[" + eight + "]}"), adminErrs);
        assertThat(adminErrs).hasSize(1);
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    @Test
    void fixtureSurfaceStaysSmallAndWhitelistsAreLocked() {
        assertThat(STORE.read(OTA_SHELL)).isPresent();
        assertThat(STORE.read(OFFICIAL).orElseThrow().sha256()).hasSize(64).matches("^[0-9a-f]{64}$");
        assertThat(ImportValidator.FIELD_WHITELIST).hasSize(8);
        assertThat(ImportValidator.FACT_FIELDS).hasSize(9);
        assertThat(ImportValidator.SOURCE_KINDS).isEqualTo(Set.of("official", "ota", "manual"));
    }
}
