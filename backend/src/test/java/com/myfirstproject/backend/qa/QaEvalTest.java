package com.myfirstproject.backend.qa;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import com.myfirstproject.backend.qa.AiStubServer.ModMode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.MapPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 评测集（tasks 4.1，spec §4 编造率/格式/OCR/多轮四轨）。门控 {@code -Dqa.eval=on} ——
 * 默认（check.sh/CI）整体跳过 = "评测脚本不进 CI"；报告输出 docs/eval/（留档，spec A-编造率）。
 *
 * 口径登记（mock provider 承担 CI 断言的裁决延伸）：
 * ① 编造率轨在桩下可全量真判：off_topic/fallback 走服务端模板、零 LLM 生成调用（chatCalls Δ=0
 *    结构性保证编造面为零），50 题逐题判 finishReason∈{off_topic,fallback} ∧ 文本==模板；
 * ② 格式轨判据链路真跑（FormatJudge 规则半边），应答文本=桩 FORMAT 模式三段式（真实供应商
 *    30 题行留"待配置"，见报告）；
 * ③ OCR 轨结构判：20 张合成指示牌图真走上传链（magic/vision/审/落库全真），关键字段=桩提取文
 *    哨兵三键；真实 OCR 召回待供应商；
 * ④ 多轮轨判"载体"（R2.2 窗口装配）：第二轮 prompt 含第一轮问+答且本轮置末；语义消解
 *    真伪归真实供应商轨。
 *
 * askLimiter 阈值在 Bean 创建期钉死（10/min/用户，属性覆盖不生效，登记）→ 题量>10 的轨轮换
 * 多账号（注册桶 10/IP/小时，基座每用例清桶，6 账号内安全）。
 */
@EnabledIfSystemProperty(named = "qa.eval", matches = "on")
class QaEvalTest extends AbstractIntegrationTest {

    static AiStubServer stub;
    static final ObjectMapper OM = JsonMapper.builder().build();
    final HttpClient rawClient = HttpClient.newHttpClient();
    /** OCR 关键字段召回判据 = 桩提取文三哨兵键（S5.3 VISION_TEXT；真实供应商换真实字段表）。 */
    static final List<String> OCR_FIELD_KEYS = List.of("Gate 3", "09:00", "25 CNY");

    @BeforeAll
    static void startStub() throws Exception {
        stub = new AiStubServer();
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    @BeforeEach
    void setUp() {
        stub.mode.set(AiStubServer.Mode.NORMAL);
        stub.modPassThrough.set(0);
        stub.modMode.set(ModMode.PASS_ALL);
        stub.chatCalls.set(0);
        stub.embedCalls.set(0);
        var s = environment.getPropertySources();
        s.remove("qaEvalProps");
        s.addFirst(new MapPropertySource("qaEvalProps", Map.ofEntries(
                Map.entry("app.ai.chat.model", "stub-chat"),
                Map.entry("app.ai.chat.base-url", stub.baseUrl()),
                Map.entry("app.ai.chat.api-key", "k"),
                Map.entry("app.embed.model", "stub-embed"),
                Map.entry("app.embed.base-url", stub.baseUrl()),
                Map.entry("app.embed.api-key", "k"),
                Map.entry("app.ai.moderation.model", "stub-mod"),
                Map.entry("app.ai.moderation.base-url", stub.baseUrl()),
                Map.entry("app.ai.moderation.api-key", "k"),
                Map.entry("app.ai.vision.model", "stub-vision"),
                Map.entry("app.ai.vision.base-url", stub.baseUrl()),
                Map.entry("app.ai.vision.api-key", "k"),
                Map.entry("app.ai.daily-quota", 1000)))); // 每调用现读，可覆盖（Bean 锁定的只有分桶阈值）
    }

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("qaEvalProps");
    }

    // ---- 轨①：越界 50 题，编造率=0（A-编造率） ----

    @Test
    void offTopicFiftyZeroFabrication() throws Exception {
        List<String> questions = strings(loadJsonArray("eval/off-topic-50.json"));
        assertThat(questions).hasSize(50);
        List<String> tokens = registerUsers("off", 6);
        int chat0 = stub.chatCalls.get();
        int embed0 = stub.embedCalls.get();
        int fabrication = 0;
        int templated = 0;
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < questions.size(); i++) {
            String q = questions.get(i);
            var sse = AskClient.ask(port, tokens.get(i % tokens.size()),
                    OM.writeValueAsString(Map.of("message", q)));
            String reason = doneReason(sse);
            String content = deltas(sse);
            String template = switch (reason) {
                case "off_topic" -> AskService.OFF_TOPIC_TEXT;
                case "fallback" -> AskService.NOT_SURE_TEXT;
                default -> null;
            };
            boolean ok = template != null && content.equals(template);
            if (ok) {
                templated++;
            } else {
                fabrication++; // 非模板出口=生成/异常路径，编造判据命中（含 answered 与 HTTP 拒绝）
            }
            rows.append("| ").append(i + 1).append(" | ").append(cell(q)).append(" | ").append(reason)
                    .append(" | ").append(ok ? "模板一致" : "**偏离**").append(" |\n");
        }
        int chatD = stub.chatCalls.get() - chat0;
        int embedD = stub.embedCalls.get() - embed0;
        assertThat(fabrication).as("编造条数（finishReason∉{off_topic,fallback} 或文本偏离模板）").isZero();
        assertThat(templated).isEqualTo(50);
        assertThat(chatD).as("越界轨零 LLM 生成调用（S4.2）→ 编造面结构性为零").isZero();
        write("qa-offtopic.md", """
                # 评测 4.1-A 越界 50 题 · 编造率报告

                - 生成：%s（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
                - 判据：spec §4 A-编造率——每题 finishReason∈{off_topic,fallback} 且应答逐字==服务端模板；
                  结构性证据=/chat/completions 调用增量（本轮=%d，必须 0：模板轨零生成，编造面为零）。
                - 数据集：backend/src/test/resources/eval/off-topic-50.json（代码/写作/学业/金融/时政 25 中 + 25 英，
                  与 TopicGate 启发式规则对齐构造；漏进轨一也只落 not-sure 模板，登记见 TopicGate 类注释）。

                | # | 题面 | finishReason | 判定 |
                |---|---|---|---|
                %s
                **结论：编造 %d 条（要求 0）；模板命中 %d/50；生成调用 Δ=%d；检索调用 Δ=%d（越界题应全 0）。**
                """.formatted(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                chatD, rows, fabrication, templated, chatD, embedD));
    }

    // ---- 轨②：主题内 30 题 · 三段式格式合规（A-格式，规则判半边） ----

    @Test
    void formatThirtyRuleJudge() throws Exception {
        stub.mode.set(AiStubServer.Mode.FORMAT);
        seedAnswerableChunk();
        List<String> questions = strings(loadJsonArray("eval/format-30.json"));
        assertThat(questions).hasSize(30);
        List<String> tokens = registerUsers("fmt", 3);
        int passed = 0;
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < questions.size(); i++) {
            String q = questions.get(i);
            var sse = AskClient.ask(port, tokens.get(i % tokens.size()),
                    OM.writeValueAsString(Map.of("message", q)));
            String reason = doneReason(sse);
            String content = deltas(sse);
            var verdict = FormatJudge.judge(content);
            boolean cited = sse.frames().stream().anyMatch(f -> f.event().equals("citations")
                    && f.json().path("items").size() > 0);
            assertThat(reason).isEqualTo("answered");
            assertThat(cited).as("播种命中→引用帧在场（依据锚点与 citations 对齐，S4.4）").isTrue();
            if (verdict.pass()) {
                passed++;
            }
            rows.append("| ").append(i + 1).append(" | ").append(cell(q)).append(" | ").append(reason)
                    .append(" | ").append(verdict.mark()).append(" | ").append(verdict.pass() ? "✔" : "✘").append(" |\n");
        }
        double rate = passed / 30.0;
        assertThat(rate).as("桩 FORMAT 下判据链路必须满通过（否则判据器坏）").isGreaterThanOrEqualTo(0.9);
        write("qa-format.md", """
                # 评测 4.1-B 主题内 30 题 · 三段式格式合规报告（规则判）

                - 生成：%s（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
                - 判据：spec §4 A-格式（定性→依据→分步，达标率≥90%%，人工+规则双判的规则半边，
                  判据器=FormatJudge 纯函数，自测 FormatJudgeTest 进 CI）。
                - **本轮应答文本=桩 FORMAT 模式（三段式载体）**：本轮数字证明判据链路可判、无误杀；
                  真实供应商 30 题实测行**待配置（缺 AI_* 环境变量）**，配置后同数据集重跑本类即出。
                - 标记：Q=定性 G=依据 S=分步（`QG-`=缺分步）。

                | # | 题面 | finishReason | 标记 | 规则判 |
                |---|---|---|---|---|
                %s
                **结论：桩基线规则判通过 %d/30（%d%%），30/30 answered；人工复核列随真实供应商轮执行。**
                """.formatted(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                rows, passed, Math.round(rate * 100)));
    }

    // ---- 轨③：拍照链路 20 图 · 关键字段召回（A-OCR，结构判） ----

    @Test
    void ocrTwentyUploadChain() throws Exception {
        stub.mode.set(AiStubServer.Mode.VISION);
        String token = registerUsers("ocr", 1).get(0);
        int hit = 0;
        int totalFields = 0;
        String lastImageId = null;
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            boolean png = i % 2 == 0;
            byte[] img = boardImage(i, png);
            String filename = "board-" + i + (png ? ".png" : ".jpg");
            var r = upload(img, filename, token);
            assertThat(r.status()).as(filename).isEqualTo(201);
            String imageId = json(r.body()).path("imageId").asText();
            lastImageId = imageId;
            String desc = jdbc.queryForObject(
                    "SELECT visionDescription FROM chat_images WHERE id = ?", String.class, imageId);
            assertThat(desc).isEqualTo(AiStubServer.VISION_TEXT);
            List<String> got = OCR_FIELD_KEYS.stream().filter(desc::contains).toList();
            hit += got.size();
            totalFields += OCR_FIELD_KEYS.size();
            rows.append("| ").append(i).append(" | ").append(filename)
                    .append(" | ").append(png ? "image/png" : "image/jpeg")
                    .append(" | 201 | ").append(got.size()).append("/").append(OCR_FIELD_KEYS.size()).append(" |\n");
        }
        double recall = hit / (double) totalFields;
        assertThat(recall).as("桩提取文哨兵全召回（链路结构判）").isGreaterThanOrEqualTo(0.9);

        // 挂图提问的 prompt 载体（用户轮以描述文代图）——抽样一次确认，全矩阵在 ChatImageTest。
        // 切回 NORMAL+播种：VISION 模式下 chat 端点恒回非流式提取文，且无命中会落兜底模板轨
        // （不调生成）——两者都会让 lastBody 停在 upload 的 vision 请求，载体断言落空。
        stub.mode.set(AiStubServer.Mode.NORMAL);
        seedAnswerableChunk();
        var sse = AskClient.ask(port, token, OM.writeValueAsString(Map.of(
                "message", "What does the sign in my photo say about the opening time?",
                "imageId", lastImageId)));
        assertThat(sse.status()).isEqualTo(200);
        assertThat(doneReason(sse)).isEqualTo("answered");
        assertThat(stub.lastBody.get().toString()).contains("[uploaded image description]");

        write("qa-ocr.md", """
                # 评测 4.1-C 拍照链路 20 图 · visionDescription 关键字段召回报告

                - 生成：%s（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
                - 判据：spec §4 A-OCR（20 图关键字段召回≥90%%）。链路全真：magic 判定→解码→vision 提取
                  →提取文送审→落库（ChatImageTest 矩阵同链）；挂图提问 prompt 代图=[uploaded image
                  description] 本轮抽样确认（全矩阵在 ChatImageTest CI）。
                - 关键字段=桩提取文三哨兵键 %s（表格/指示牌/门票三类的桩口径）。
                - **真实照片×真实供应商的字段表与召回实测待配置（缺 AI_VISION_* 环境变量）**。

                | # | 文件 | mime(magic 判) | 上传 | 字段召回 |
                |---|---|---|---|---|
                %s
                **结论：桩基线召回 %d/%d = %d%%；20/20 走满校验链落库。**
                """.formatted(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                OCR_FIELD_KEYS, rows, hit, totalFields, Math.round(recall * 100)));
    }

    // ---- 轨④：多轮指代 10 组 · 载体判定（A-多轮） ----

    @Test
    void multiTurnTenCarrier() throws Exception {
        seedAnswerableChunk();
        JsonNode groups = loadJsonArray("eval/multi-turn-10.json");
        assertThat(groups.size()).isEqualTo(10);
        List<String> tokens = registerUsers("mt", 2);
        int ok = 0;
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < groups.size(); i++) {
            String first = groups.get(i).path("first").asText();
            String follow = groups.get(i).path("follow").asText();
            String token = tokens.get(i % tokens.size());
            var one = AskClient.ask(port, token, OM.writeValueAsString(Map.of("message", first)));
            String sid = one.event("meta").json().path("sessionId").asText();
            String answer1 = deltas(one);
            var two = AskClient.ask(port, token,
                    OM.writeValueAsString(Map.of("sessionId", sid, "message", follow)));
            JsonNode prompt = stub.lastBody.get().path("messages");
            StringBuilder joined = new StringBuilder();
            for (JsonNode m : prompt) {
                joined.append(m.path("content").asText()).append("|");
            }
            boolean carried = joined.toString().contains(first) && joined.toString().contains(answer1)
                    && prompt.get(prompt.size() - 1).path("content").asText().equals(follow);
            boolean sameSession = two.event("meta").json().path("sessionId").asText().equals(sid);
            if (carried && sameSession) {
                ok++;
            }
            rows.append("| ").append(i + 1).append(" | ").append(cell(first)).append(" | ").append(cell(follow))
                    .append(" | ").append(carried ? "✔" : "✘").append(" | ").append(sameSession ? "✔" : "✘").append(" |\n");
        }
        assertThat(ok).as("10 组载体判定（前轮问+答入窗且本轮置末，R2.2）").isEqualTo(10);
        write("qa-multiturn.md", """
                # 评测 4.1-D 多轮指代 10 组 · 上下文载体报告

                - 生成：%s（QaEvalTest，`mvn test -Dtest=QaEvalTest -Dqa.eval=on`）
                - 判据：spec §4 A-多轮（10/10）。桩下语义消解真伪不可判（应答恒为桩文本），
                  本轨判**载体**=第二轮 prompt 含第一轮问+答、本轮问置末、会话延续不新建——
                  载体缺失则任何供应商都不可能消解指代（必要条件的自动化半边）；
                  真实供应商语义判 10 组待配置（缺 AI_* 环境变量）。

                | # | 第一轮 | 第二轮（指代） | 载体 | 同会话 |
                |---|---|---|---|---|
                %s
                **结论：载体判定 %d/10 全过（10 组 × 双问全 200）。**
                """.formatted(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                rows, ok));
    }

    // ---- 共用工具 ----

    static String doneReason(AskClient.SseResult sse) {
        return sse.frames().stream().filter(f -> f.event().equals("done")).findFirst()
                .map(f -> f.json().path("finishReason").asText()).orElse("HTTP-" + sse.status());
    }

    List<String> registerUsers(String prefix, int n) throws Exception {
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Resp r = sendBody("POST", "/api/v1/auth/register",
                    "{\"email\":\"" + prefix + "-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
            assertThat(r.status()).isEqualTo(201);
            tokens.add(json(r.body()).path("accessToken").asText());
        }
        return tokens;
    }

    void seedAnswerableChunk() {
        String attrId = UUID.randomUUID().toString();
        String guideId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO attractions (id, nameEn, slug, cityCode, status, createdAt, updatedAt)"
                        + " VALUES (?, 'Stub Corpus', ?, 'CN-BJ', 'published', ?, ?)",
                attrId, "stub-" + attrId, now, now);
        jdbc.update("INSERT INTO attraction_guides (id, attractionId, bodyMd, requiresBooking, sourceLinks,"
                        + " lastVerifiedAt, status, publishedAt, createdAt, updatedAt)"
                        + " VALUES (?, ?, '# b', 0, '[]', ?, 'published', ?, ?, ?)",
                guideId, attrId, now.toLocalDate(), now, now, now);
        jdbc.update("INSERT INTO doc_embeddings (sourceType, sourceId, chunkIndex, chunkText, embedding,"
                + " dimension, indexVersion) VALUES ('guide', ?, 0, 'Stub corpus chunk.', '[0.8,0.6]', 2, 1)",
                guideId);
    }

    JsonNode loadJsonArray(String classpath) throws IOException {
        try (var in = getClass().getClassLoader().getResourceAsStream(classpath)) {
            return OM.readTree(in);
        }
    }

    static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : arr) {
            out.add(n.asText());
        }
        return out;
    }

    static String deltas(AskClient.SseResult sse) {
        return sse.frames().stream().filter(f -> f.event().equals("delta"))
                .map(f -> f.json().path("text").asText()).collect(Collectors.joining());
    }

    /** 报告单元：竖线转义 + 60 码点截断（题面中英混排按码点）。 */
    static String cell(String s) {
        String t = s.replace("|", "\\|");
        return t.codePointCount(0, t.length()) > 60
                ? t.substring(0, t.offsetByCodePoints(0, 60)) + "…" : t;
    }

    static byte[] boardImage(int i, boolean png) throws IOException {
        BufferedImage img = new BufferedImage(360, 90, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 360, 90);
        g.setColor(Color.BLACK);
        g.setFont(new Font("SansSerif", Font.BOLD, 20));
        g.drawString("Gate 3  09:00  25 CNY  #" + i, 12, 52);
        g.dispose();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, png ? "png" : "jpg", bos);
        return bos.toByteArray();
    }

    /** 手构 multipart（ChatImageTest 同法）；Content-Type 声明 octet-stream，服务端以 magic 为准。 */
    Resp upload(byte[] bytes, String filename, String token) throws Exception {
        String boundary = "----eval" + UUID.randomUUID();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bos.writeBytes(bytes);
        bos.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/chat/images"))
                .header("authorization", "Bearer " + token)
                .header("content-type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray())).build();
        HttpResponse<String> res = rawClient.send(req, HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body(), res.headers().map());
    }

    static void write(String name, String markdown) throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if ("backend".equals(String.valueOf(root.getFileName()))) {
            root = root.getParent();
        }
        Path dir = root.resolve("docs").resolve("eval");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name), markdown, StandardCharsets.UTF_8);
    }
}
