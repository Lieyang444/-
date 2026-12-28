package com.myfirstproject.backend.qa;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.myfirstproject.backend.common.IndexOutbox;
import com.myfirstproject.backend.embed.EmbeddingClient;
import com.myfirstproject.backend.guides.index.IndexConsumer;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * qa-recall 检索质量评测轨（S3.5，tasks 6.1）。门控 {@code -Dqa.eval=on}——CI/check.sh 默认整体跳过
 * （与 {@code QaEvalTest}/{@code QaRealProviderSmokeTest} 同门控理由：依赖外部模型端点）。
 *
 * <p><b>这条轨存在的唯一理由</b>：{@code ANSWER_MIN=0.5} / {@code CARD_MIN=0.3} 是归档提案里拍出来的
 * 常量，从没被一次真实命中分布校验过。本轨只做观测——每题报 {@code topScore}、命中来源类型、
 * 阈值之上命中率，写回 {@code docs/eval/qa-recall.md}；<b>不改常量</b>（改数另立 change）。
 *
 * <p><b>诚实模式（沿用 {@code QaEvalTest}）</b>：真实嵌入端点 + 对话端点 + 审核端点缺一不可。
 * 审核未配置时 ask 直接 fail-closed，此时测出来的"零命中"是审核挂了而不是检索差——把它写进报告
 * 就是造假。三组任缺其一 ⇒ 报告如实登记「待执行」并列出缺哪几组，SHALL NOT 用桩向量冒充分布
 * （桩向量是本仓库的测试脚手架，它必然给出 1.0 命中率，信息量为零）。
 *
 * <p>语料经<b>真实写面</b>落地（admin 建景点/攻略 + 用户发文章），入队点因此也是真的；
 * 排空由用例手动驱动 {@link IndexConsumer#drainBatch()}（test profile 停摆调度）。
 */
@EnabledIfSystemProperty(named = "qa.eval", matches = "on")
class QaRecallEvalTest extends AbstractIntegrationTest {

    /** {题干, 类别, 期望命中来源}；类别对齐 S3.5「开放时间/票价/交通/攻略正文/文章正文」五类。 */
    private static final String[][] QUESTIONS = {
            {"What time does the Temple of Heaven open on Monday?", "openHours", "attraction"},
            {"How much is an entry ticket for the Temple of Heaven?", "ticketPrice", "attraction"},
            {"Which metro line should I take to the Temple of Heaven?", "transport", "attraction"},
            {"Do I need to bring my passport to the Temple of Heaven?", "guideBody", "guide"},
            {"Which night market does the article recommend in Shanghai?", "articleBody", "article"},
    };

    private static final String REPORT = "qa-recall.md";

    @Autowired
    EmbeddingClient embed;
    @Autowired
    LlmChatClient llm;
    @Autowired
    ModerationService moderation;
    @Autowired
    IndexOutbox outbox;
    @Autowired
    IndexConsumer consumer;

    /** 最近一次注册的 access（admin 建语料与逐题提问复用同一身份）。 */
    String access;

    @AfterEach
    void clearAdmin() {
        setAdminUserIds("");
    }

    @Test
    void recallTrackReportsRealHitDistributionOrRegistersPending() throws Exception {
        List<String> missing = new ArrayList<>();
        if (!embed.isConfigured()) {
            missing.add("AI_EMBED_*");
        }
        if (!llm.isConfigured()) {
            missing.add("AI_CHAT_*");
        }
        if (!moderation.isConfigured()) {
            missing.add("AI_MODERATION_*");
        }
        if (!missing.isEmpty()) {
            write(REPORT, pendingReport(missing));
            System.out.println("[qa-recall] 待执行：缺 " + String.join(" / ", missing)
                    + "，未造数（报告 docs/eval/" + REPORT + "）");
            // 门还在（本类根本不会在 CI 被调到），且报告确实落了地——登记不等于什么都没发生
            assertThat(reportPath()).exists();
            return;
        }

        seedCorpus();
        int drained = drain();
        String failure = lastFailedError();
        if (failure != null) {
            write(REPORT, failedReport(drained, failure));
            System.out.println("[qa-recall] 语料排空失败（真实端点报错），不产分数：" + failure);
            return;
        }

        StringBuilder table = new StringBuilder();
        int hits = 0;
        for (String[] q : QUESTIONS) {
            String token = registerUser();
            AskClient.SseResult r = AskClient.ask(port, token, "{\"message\":\"" + q[0] + "\"}");
            Map<String, Object> log = jdbc.queryForMap("SELECT hit, topScore, finishReason"
                    + " FROM ai_query_log ORDER BY id DESC LIMIT 1");
            Double top = log.get("topScore") == null ? null : ((BigDecimal) log.get("topScore")).doubleValue();
            List<String> types = new ArrayList<>();
            JsonNode items = r.frames().isEmpty() ? null : citationsOf(r);
            if (items != null) {
                for (JsonNode n : items) {
                    types.add(n.path("sourceType").asString());
                }
            }
            boolean over = top != null && top >= CitationComposer.ANSWER_MIN;
            if (over) {
                hits++;
            }
            table.append("| ").append(q[1]).append(" | ").append(q[2]).append(" | ")
                    .append(q[0]).append(" | ")
                    .append(top == null ? "—" : String.format("%.4f", top)).append(" | ")
                    .append(types.isEmpty() ? "（无引用）" : String.join(",", types)).append(" | ")
                    .append(over ? "是" : "否").append(" | ").append(finishReasonOf(r)).append(" |\n");
        }
        write(REPORT, realReport(table.toString(), hits, QUESTIONS.length));
        System.out.println("[qa-recall] 阈值 " + CitationComposer.ANSWER_MIN + " 之上命中率 "
                + hits + "/" + QUESTIONS.length);
    }

    /** 无 done 帧（流内 error / 断流）时报"无 done"，而不是让 AskClient.event 抛 NoSuchElement。 */
    private static String finishReasonOf(AskClient.SseResult r) {
        for (AskClient.Frame f : r.frames()) {
            if ("done".equals(f.event())) {
                return f.json().path("finishReason").asString();
            }
        }
        return "（无 done 帧）";
    }

    // ---- 语料（真实写面 ⇒ 真实入队点） ----

    void seedCorpus() throws Exception {
        String operator = registerUser();
        setAdminUserIds(operator);
        String slug = "recall-" + UUID.randomUUID().toString().substring(0, 8);
        Resp attr = sendBody("POST", "/api/v1/admin/attractions", "{\"slug\":\"" + slug
                        + "\",\"nameEn\":\"Temple of Heaven\",\"cityCode\":\"CN-BJ\","
                        + "\"ticketPriceNote\":\"60 CNY (peak season)\","
                        + "\"openHours\":[{\"day\":\"Mon\",\"open\":\"08:00\",\"close\":\"17:30\"}],"
                        + "\"transport\":[{\"mode\":\"metro\",\"line\":\"Line 8\","
                        + "\"station\":\"Tiantian Dong Rd\",\"note\":\"Exit B\"}]}",
                "authorization", "Bearer " + access);
        assertThat(attr.status()).as(attr.body()).isEqualTo(201);
        String attrId = json(attr.body()).path("id").asString();
        assertThat(send("POST", "/api/v1/admin/attractions/" + attrId + "/publish",
                "authorization", "Bearer " + access).status()).isEqualTo(200);

        Resp guide = sendBody("POST", "/api/v1/admin/guides", "{\"attractionId\":\"" + attrId
                        + "\",\"bodyMd\":\"# Visit\\n\\nBring your passport; the ticket window checks it.\","
                        + "\"requiresBooking\":false,\"sourceLinks\":[{\"title\":\"official\","
                        + "\"url\":\"https://official.test\"}],\"lastVerifiedAt\":\"" + LocalDate.now() + "\"}",
                "authorization", "Bearer " + access);
        assertThat(guide.status()).as(guide.body()).isEqualTo(201);
        String guideId = json(guide.body()).path("id").asString();
        assertThat(send("POST", "/api/v1/admin/guides/" + guideId + "/publish",
                "authorization", "Bearer " + access).status()).isEqualTo(200);

        assertThat(sendBody("POST", "/api/v1/articles", "{\"title\":\"Shanghai after dark\","
                + "\"content\":\"If you only have one night, go to Yunnan Road South Night Market.\","
                + "\"status\":\"published\"}", "authorization", "Bearer " + access).status()).isEqualTo(201);
    }

    /** 手动排空（LIMIT 50/轮）；返回累计处理行数。 */
    int drain() {
        int total = 0;
        for (int round = 0; round < 20; round++) {
            int n = consumer.drainBatch();
            total += n;
            if (n == 0) {
                break;
            }
        }
        return total;
    }

    String lastFailedError() {
        List<String> errs = jdbc.queryForList("SELECT lastError FROM index_outbox WHERE status = 'FAILED'"
                + " ORDER BY updatedAt DESC, id DESC LIMIT 1", String.class);
        return errs.isEmpty() ? null : errs.get(0);
    }

    String registerUser() throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register", "{\"email\":\"qr-" + UUID.randomUUID()
                + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).as(r.body()).isEqualTo(201);
        access = json(r.body()).path("accessToken").asString();
        return access;
    }

    /** citations 帧的 items（无帧 ⇒ null，让报告写"无引用"而不是 NPE）。 */
    private static JsonNode citationsOf(AskClient.SseResult r) {
        for (AskClient.Frame f : r.frames()) {
            if ("citations".equals(f.event())) {
                return f.json().path("items");
            }
        }
        return null;
    }

    // ---- 报告 ----

    static Path reportPath() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if ("backend".equals(String.valueOf(root.getFileName()))) {
            root = root.getParent();
        }
        return root.resolve("docs").resolve("eval").resolve(REPORT);
    }

    /** `name` 参数保留给 QaEvalTest 同款签名手感；本类只出一份报告，路径由 reportPath() 定死。 */
    static void write(String name, String markdown) throws IOException {
        Path p = reportPath();
        assertThat(name).isEqualTo(REPORT);
        Files.createDirectories(p.getParent());
        Files.writeString(p, markdown, StandardCharsets.UTF_8);
    }

    private String header() {
        return "# qa-recall 检索质量报告\n\n"
                + "> 由 `BT/qa/QaRecallEvalTest` 生成（`mvn -B test -Dtest=QaRecallEvalTest -Dqa.eval=on`）。\n"
                + "> 本轨只观测不改常量：`ANSWER_MIN=0.5` / `CARD_MIN=0.3` 的调参另立 change。\n"
                + "> 生成时间（UTC）：" + LocalDateTime.now(java.time.ZoneOffset.UTC) + "\n\n";
    }

    private String pendingReport(List<String> missing) {
        return header() + "## 状态：待执行（未造数）\n\n"
                + "缺以下端点配置，评测无法产出有意义的命中分布：\n\n"
                + "- " + String.join("\n- ", missing) + "\n\n"
                + "为什么不能拿桩向量代跑：本仓库的桩 `EmbeddingClient` 恒回 `[1,0]`，任何语料的\n"
                + "余弦都是 1.0，命中率必然 100%——那不是观测，是给一个未校验过的阈值背书。\n\n"
                + "配置齐备后重跑本类即可覆盖本文件（题集与语料已在用例里固定，五类来源各至少一题）。\n";
    }

    private String failedReport(int drained, String failure) {
        return header() + "## 状态：待执行（语料排空失败）\n\n"
                + "端点已配置但嵌入调用失败，排空 " + drained + " 行后仍有死信，未产出分数。\n\n"
                + "最近一条死信 `lastError`：\n\n```\n" + failure + "\n```\n\n"
                + "排障入口：`GET /api/v1/admin/index/health`（S12.1）。\n";
    }

    private String realReport(String table, int hits, int total) {
        return header() + "## 题集与实测\n\n"
                + "| 类别 | 期望来源 | 问题 | topScore | 实际命中来源 | ≥"
                + CitationComposer.ANSWER_MIN + " | finishReason |\n"
                + "| --- | --- | --- | --- | --- | --- | --- |\n" + table + "\n"
                + "## 汇总\n\n"
                + "- 阈值 " + CitationComposer.ANSWER_MIN + " 之上命中率：" + hits + "/" + total + "\n"
                + "- 语料：1 座景点（事实卡：开放时间/票价/交通）+ 1 篇攻略正文 + 1 篇已发布文章\n"
                + "- 待观察项：新来源（attraction/article）的分数是否系统性低于 guide/card；\n"
                + "  若是，属于阈值调参问题，另立 change，本轨不动常量\n";
    }

}
