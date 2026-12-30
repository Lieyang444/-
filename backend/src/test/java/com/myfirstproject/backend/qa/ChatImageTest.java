package com.myfirstproject.backend.qa;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import com.myfirstproject.backend.qa.AiStubServer.ModMode;
import com.myfirstproject.backend.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * R5 图片通路（tasks 2.3）：上传校验链（大小→magic→解码→vision→审提取文→落库，
 * 顺序即无半状态）、mime 以 magic 为准（S5.1 不信任客户端声明）、ask 挂图代图（S5.4）。
 */
class ChatImageTest extends AbstractIntegrationTest {

    static AiStubServer stub;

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
        stub.mode.set(AiStubServer.Mode.VISION);
        stub.modPassThrough.set(0);
        stub.modMode.set(ModMode.PASS_ALL);
        stub.modCalls.set(0);
        stub.lastModBody.set(null);
        stub.lastVisionBody.set(null);
        var s = environment.getPropertySources();
        s.remove("aiTestProps");
        s.addFirst(new MapPropertySource("aiTestProps", Map.ofEntries(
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
                Map.entry("app.ai.vision.api-key", "k"))));
        seedAnswerableChunk(); // ask 代图用例要求检索命中
    }

    @AfterEach
    void clearProps() {
        environment.getPropertySources().remove("aiTestProps");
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

    final AtomicReference<String> access = new AtomicReference<>();
    final HttpClient rawClient = HttpClient.newHttpClient();

    String register(String prefix) throws Exception {
        Resp r = sendBody("POST", "/api/v1/auth/register",
                "{\"email\":\"" + prefix + "-" + UUID.randomUUID() + "@x.com\",\"password\":\"correct-horse-9\"}");
        assertThat(r.status()).isEqualTo(201);
        access.set(json(r.body()).path("accessToken").asText());
        return json(r.body()).path("user").path("id").asText();
    }

    /** 手构 multipart：字段名固定 file；Content-Type 故意声明为 octet-stream（服务端须以 magic 为准）。 */
    Resp upload(byte[] bytes, String filename) throws Exception {
        String boundary = "----qa" + UUID.randomUUID();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bos.writeBytes(bytes);
        bos.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/chat/images"))
                .header("authorization", "Bearer " + access.get())
                .header("content-type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray())).build();
        HttpResponse<String> res = rawClient.send(req, HttpResponse.BodyHandlers.ofString());
        return new Resp(res.statusCode(), res.body(), res.headers().map());
    }

    static byte[] realPng() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "png", bos);
        return bos.toByteArray();
    }

    static byte[] realJpeg() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "jpg", bos);
        return bos.toByteArray();
    }

    Map<String, Object> imageRow(String id) {
        return jdbc.queryForMap("SELECT userId, mime, sizeBytes, visionDescription, expiresAt FROM chat_images WHERE id = ?", id);
    }

    // ---- S5.1/S5.3 上传链 happy path：201 + 行 + vision data URL + 审的是提取文（A4 OCR 审） ----

    @Test
    void uploadsPngExtractsViaVisionAndModeratesDescription() throws Exception {
        String user = register("img");
        byte[] png = realPng();
        Resp r = upload(png, "sign.png");
        assertThat(r.status()).isEqualTo(201);
        String imageId = json(r.body()).path("imageId").asText();
        assertThat(imageId).isNotBlank();
        assertThat(json(r.body()).path("visionDescription").asText()).isEqualTo(AiStubServer.VISION_TEXT);

        var row = imageRow(imageId);
        assertThat(row.get("userId")).isEqualTo(user);
        assertThat(row.get("mime")).isEqualTo("image/png"); // magic 结论，非客户端声明
        assertThat(((Number) row.get("sizeBytes")).intValue()).isEqualTo(png.length);
        assertThat(row.get("visionDescription")).isEqualTo(AiStubServer.VISION_TEXT);
        LocalDateTime exp = (LocalDateTime) row.get("expiresAt");
        Duration left = Duration.between(LocalDateTime.now(), exp);
        assertThat(left.toDays()).as("TTL≈30 天（S5.2）").isBetween(29L, 30L);

        // vision 请求体：OpenAI 兼容 data-URL 内联图（S5.3）
        assertThat(stub.lastVisionBody.get().toString())
                .contains("data:image/png;base64,")
                .contains("image_url");
        // 送审的是提取文而非图片本体（S7.4 一期仅审 OCR）
        assertThat(stub.lastModBody.get().path("input").asText()).isEqualTo(AiStubServer.VISION_TEXT);
    }

    @Test
    void jpegMagicMapsToImageJpeg() throws Exception {
        register("img");
        Resp r = upload(realJpeg(), "sign.dat"); // 文件名扩展也不可信
        assertThat(r.status()).isEqualTo(201);
        assertThat(imageRow(json(r.body()).path("imageId").asText()).get("mime")).isEqualTo("image/jpeg");
    }

    // ---- S5.1 校验链拒绝分支：magic 不符 / 解码失败 → 400 且 vision 未调、零落库 ----

    @Test
    void gifMagicDisguisedAsPngRejectedWithoutVisionCall() throws Exception {
        register("img");
        byte[] gif = "GIF89a".concat(" junk-bytes-not-an-image").getBytes(StandardCharsets.UTF_8);
        Resp r = upload(gif, "ticket.png");
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("INVALID_IMAGE");
        assertThat(stub.lastVisionBody.get()).isNull(); // 校验先于外呼
        assertThat(stub.lastModBody.get()).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isZero();
    }

    @Test
    void pngMagicWithUndecodableBodyRejected() throws Exception {
        register("img");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.writeBytes(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        bos.writeBytes("not really a png".getBytes(StandardCharsets.UTF_8));
        Resp r = upload(bos.toByteArray(), "broken.png");
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("INVALID_IMAGE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isZero();
    }

    @Test
    void oversizedUploadGets413WithoutRow() throws Exception {
        register("img");
        ByteArrayOutputStream bos = new ByteArrayOutputStream(10 * 1024 * 1024 + 64);
        bos.writeBytes(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF}); // JPEG magic 前缀：须走到大小判定
        bos.writeBytes(new byte[10 * 1024 * 1024 + 1 - 3]); // 10MB+1 → >10MB（S5.1 上限）
        Resp r = upload(bos.toByteArray(), "big.jpg");
        assertThat(r.status()).isEqualTo(413);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("IMAGE_TOO_LARGE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isZero();
    }

    // ---- 失败无半状态：vision 宕机 502、提取文命中 400（S5.3 + A4，均不落库） ----

    @Test
    void visionFailureReturns502AndPersistsNothing() throws Exception {
        register("img");
        stub.mode.set(AiStubServer.Mode.VISION_FAIL);
        Resp r = upload(realPng(), "sign.png");
        assertThat(r.status()).isEqualTo(502);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isZero();
    }

    @Test
    void flaggedVisionDescriptionRejectsUploadWithoutRow() throws Exception {
        register("img");
        stub.modMode.set(ModMode.REJECT); // 审的是 visionDescription
        Resp r = upload(realPng(), "sign.png");
        assertThat(r.status()).isEqualTo(400);
        assertThat(json(r.body()).path("code").asText()).isEqualTo("MODERATION_REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isZero();
    }

    // ---- S5.4 ask 挂图：提取文代图入 prompt + user 行 imageId 置位；过期/他人 → 404 同形 ----

    @Test
    void askWithImageFeedsDescriptionIntoPromptAndLinksUserRow() throws Exception {
        register("img");
        String imageId = json(upload(realPng(), "sign.png").body()).path("imageId").asText();
        stub.mode.set(AiStubServer.Mode.NORMAL); // ask 走对话桩
        var sse = AskClient.ask(port, access.get(),
                "{\"message\":\"what does the sign say?\",\"imageId\":\"" + imageId + "\"}");
        assertThat(sse.event("done").json().path("finishReason").asText()).isEqualTo("answered");
        String prompt = "";
        for (var m : stub.lastBody.get().path("messages")) {
            prompt += m.path("content").asText() + "\n";
        }
        assertThat(prompt).contains("Gate 3").contains("what does the sign say?"); // S5.4 提取文代图
        String sid = sse.event("meta").json().path("sessionId").asText();
        assertThat(jdbc.queryForObject("SELECT imageId FROM chat_messages WHERE sessionId = ? AND role = 'user'",
                String.class, sid)).isEqualTo(imageId);
    }

    // ---- S5.2 TTL job：过期孤儿整行删除；被历史消息引用的过期行清空 BLOB + visionDescription（FK RESTRICT） ----

    @org.springframework.beans.factory.annotation.Autowired
    ChatImageService imageService;

    /** 直插 image 行（绕过上传链）；referenced=true 时建 user 消息引用它。 */
    String seedImage(String userId, boolean expired, boolean referenced) {
        String imageId = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO chat_images (id, userId, mime, sizeBytes, body, visionDescription, expiresAt,"
                        + " createdAt) VALUES (?, ?, 'image/png', 3, X'000102', 'd', ?, ?)",
                imageId, userId, expired ? now.minusDays(1) : now.plusDays(1), now);
        if (referenced) {
            String sessionId = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO chat_sessions (id, userId, title, createdAt, updatedAt) VALUES (?, ?, 't', ?, ?)",
                    sessionId, userId, now, now);
            jdbc.update("INSERT INTO chat_messages (id, sessionId, role, content, imageId, createdAt)"
                            + " VALUES (?, ?, 'user', 'q', ?, ?)",
                    UUID.randomUUID().toString(), sessionId, imageId, now);
        }
        return imageId;
    }

    @Test
    void purgeScrubsReferencedAndDeletesExpiredOrphans() throws Exception {
        String user = register("img");
        String gone = seedImage(user, true, false);      // 过期孤儿 → 整行删
        String keptByFk = seedImage(user, true, true);   // 过期但被历史引用 → 清空载荷，留 FK 壳行
        String keptFresh = seedImage(user, false, false); // 未过期 → 载荷完整
        assertThat(imageService.purgeExpired()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images WHERE id = ?", Integer.class, gone)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images WHERE id IN (?, ?)",
                Integer.class, keptByFk, keptFresh)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT LENGTH(body) FROM chat_images WHERE id = ?",
                Integer.class, keptByFk)).isZero();
        assertThat(jdbc.queryForObject("SELECT visionDescription FROM chat_images WHERE id = ?",
                String.class, keptByFk)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT LENGTH(body) FROM chat_images WHERE id = ?",
                Integer.class, keptFresh)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT visionDescription FROM chat_images WHERE id = ?",
                String.class, keptFresh)).isEqualTo("d");
    }

    @Test
    void askWithExpiredOrForeignImageIdGetsSameNotFound() throws Exception {
        String user = register("img");
        String imageId = json(upload(realPng(), "sign.png").body()).path("imageId").asText();

        // 过期：S5.2 到期清理前引用必须失效 → 与不存在同码（防探测）
        jdbc.update("UPDATE chat_images SET expiresAt = TIMESTAMP('2020-01-01 00:00:00') WHERE id = ?", imageId);
        Resp expired = sendBody("POST", "/api/v1/ask",
                "{\"message\":\"does an expired image still work?\",\"imageId\":\"" + imageId + "\"}",
                "authorization", "Bearer " + access.get());
        assertThat(expired.status()).isEqualTo(404);
        assertThat(json(expired.body()).path("code").asText()).isEqualTo("IMAGE_NOT_FOUND");

        // 他人 imageId
        String otherTokenBackup = access.get();
        String other = register("img2");
        String foreignId = json(upload(realPng(), "his.png").body()).path("imageId").asText();
        access.set(otherTokenBackup); // 回到 user 身份
        assertThat(other).isNotEqualTo(user);
        Resp foreign = sendBody("POST", "/api/v1/ask",
                "{\"message\":\"borrowed image probe here\",\"imageId\":\"" + foreignId + "\"}",
                "authorization", "Bearer " + access.get());
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(json(foreign.body()).path("code").asText()).isEqualTo("IMAGE_NOT_FOUND");
    }

    // ---- harden-backend-for-public-launch R7（M-6）：头部维度预算，全量解码之前拒解压炸弹 ----

    @Test
    @DisplayName("S7.1 IHDR 声明 10001×10001 的 33B PNG ⇒ 413 IMAGE_TOO_LARGE 且零落库")
    void boundaryDimensionBombRejectedBeforeFullDecode() throws Exception {
        register("dim-edge");
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class);

        Resp res = upload(pngWithIhdr(10_001, 10_001), "bomb-edge.png");

        assertThat(res.status()).as(res.body()).isEqualTo(413);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("IMAGE_TOO_LARGE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_images", Integer.class)).isEqualTo(before);
    }

    @Test
    @DisplayName("S7.1 单边未越界但总像素 7000×7000=49M > 40M ⇒ 同样 413 IMAGE_TOO_LARGE")
    void totalPixelBudgetRejectedBeforeFullDecode() throws Exception {
        register("dim-px");

        Resp res = upload(pngWithIhdr(7_000, 7_000), "bomb-pixels.png");

        assertThat(res.status()).as(res.body()).isEqualTo(413);
        assertThat(json(res.body()).path("code").asString()).isEqualTo("IMAGE_TOO_LARGE");
    }

    /** 合法 PNG signature + IHDR（头 33B、无 IDAT/IEND）：只为让 reader 读到声明维度，不触发全量像素解码。 */
    private static byte[] pngWithIhdr(int width, int height) {
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        ihdr.writeBytes("IHDR".getBytes(StandardCharsets.US_ASCII));
        for (int v : new int[]{width, height}) {
            ihdr.write((v >>> 24) & 0xFF);
            ihdr.write((v >>> 16) & 0xFF);
            ihdr.write((v >>> 8) & 0xFF);
            ihdr.write(v & 0xFF);
        }
        ihdr.writeBytes(new byte[]{8, 2, 0, 0, 0}); // 8-bit RGB, deflate, adaptive, no interlace
        CRC32 crc = new CRC32();
        crc.update(ihdr.toByteArray());
        long c = crc.getValue();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        out.writeBytes(new byte[]{0, 0, 0, 13});
        out.writeBytes(ihdr.toByteArray());
        out.writeBytes(new byte[]{(byte) (c >>> 24), (byte) (c >>> 16), (byte) (c >>> 8), (byte) c});
        return out.toByteArray();
    }
}
