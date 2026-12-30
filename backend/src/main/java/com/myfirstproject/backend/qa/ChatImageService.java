package com.myfirstproject.backend.qa;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import com.myfirstproject.backend.common.ApiException;
import com.myfirstproject.backend.common.Uuid7;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * R5 图片上传（qa spec S5.1–S5.3）。校验顺序即无半状态保证：
 * 大小 → magic → 解码探针 → vision 提取 → 提取文送审（S7.4 一期=OCR 文审，A4）→ INSERT，
 * 任一失败整次不落库。mime 以 magic 结论为准（S5.1 不信任客户端声明的文件名/Content-Type）。
 * 图片本体存 LONGBLOB（一期单库裁决：不做对象存储），对话链路只消费 visionDescription（S5.4）。
 */
@Service
public class ChatImageService {

    public record Upload(String imageId, String visionDescription) {
    }

    static final long MAX_BYTES = 10L * 1024 * 1024; // S5.1 上限 10MB
    /** R7（M-6）：只读头部维度预算——任一边 ≤10,000 且总像素 ≤40M（40MP×4B≈160MB 峰值堆可控）。 */
    private static final int MAX_DIMENSION = 10_000;
    private static final long MAX_PIXELS = 40_000_000L;
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    private final JdbcTemplate jdbc;
    private final VisionClient vision;
    private final ModerationService moderation;

    public ChatImageService(JdbcTemplate jdbc, VisionClient vision, ModerationService moderation) {
        this.jdbc = jdbc;
        this.vision = vision;
        this.moderation = moderation;
    }

    public Upload upload(String userId, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "INVALID_IMAGE", "File is missing or empty.");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,
                    "IMAGE_TOO_LARGE", "Image exceeds the 10 MB limit.");
        }
        String mime = magicMime(bytes); // 不合规直接 400；mime 只由此出
        assertDimensionsWithinBudget(bytes); // R7：只读头部，全量解码前掐死解压炸弹
        try {
            if (ImageIO.read(new ByteArrayInputStream(bytes)) == null) {
                throw invalid(); // magic 对但流不可解码（截断/伪造头）
            }
        } catch (IOException e) {
            throw invalid();
        }
        Optional<String> extracted = vision.describe(bytes, mime);
        if (extracted.isEmpty()) { // 未配置=同样提不了：502，与 LLM 不可用同码（无裸存图通道）
            throw new ApiException(org.springframework.http.HttpStatus.BAD_GATEWAY,
                    "LLM_UNAVAILABLE", "The AI assistant is unavailable right now. Please try again later.");
        }
        String description = extracted.get();
        if (moderation.moderate(description) != ModerationService.Verdict.PASS) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "MODERATION_REJECTED", "Sorry, we can't process this image. Please ask about your trip in China.");
        }
        String imageId = Uuid7.next();
        Instant now = Instant.now();
        jdbc.update("INSERT INTO chat_images (id, userId, mime, sizeBytes, body, visionDescription, expiresAt,"
                        + " createdAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                imageId, userId, mime, bytes.length, bytes, description, expiresAt(now), utc(now)); // S5.2 TTL 30 天（UTC）
        return new Upload(imageId, description);
    }

    /** L-2 纯函数：从同一 Instant 导出 UTC 创建时刻与 +30 天过期时刻，不受 JVM 默认时区影响。 */
    static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static LocalDateTime expiresAt(Instant instant) {
        return utc(instant).plusDays(30);
    }

    /** JPEG/PNG magic 判定（S5.1 一期范围）；不符=INVALID_IMAGE。 */
    private static String magicMime(byte[] b) {
        if (b.length >= 3 && b[0] == (byte) 0xFF && b[1] == (byte) 0xD8 && b[2] == (byte) 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= PNG_MAGIC.length) {
            boolean png = true;
            for (int i = 0; i < PNG_MAGIC.length; i++) {
                if (b[i] != PNG_MAGIC[i]) {
                    png = false;
                    break;
                }
            }
            if (png) {
                return "image/png";
            }
        }
        throw invalid();
    }

    /**
     * R7（M-6）：用 ImageReader 的 {@code getWidth(0)/getHeight(0)} 只读图像头部声明维度，
     * 不做像素解码——60000² 一类解压炸弹的字节体积极小，按字节闸根本拦不住。
     * 无可用 reader / 头部不可读沿用既有 400 INVALID_IMAGE 分支；越界复用 413 IMAGE_TOO_LARGE（同码分口径）。
     */
    private static void assertDimensionsWithinBudget(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (in == null) {
                throw invalid();
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw invalid();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                long width = reader.getWidth(0);
                long height = reader.getHeight(0);
                if (width > MAX_DIMENSION || height > MAX_DIMENSION || width * height > MAX_PIXELS) {
                    throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "IMAGE_TOO_LARGE",
                            "Image dimensions exceed the decode budget.");
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST,
                "INVALID_IMAGE", "Only PNG or JPEG images are supported.");
    }

    /**
     * S5.2 到期清理（@Scheduled 每小时一批）：过期孤儿整行删除；被历史消息引用的过期行因
     * FK RESTRICT 保留壳行，但 BLOB + visionDescription 同删（载荷零泄漏）。
     */
    @Scheduled(fixedDelayString = "${app.ai.image-cleanup-ms:3600000}", initialDelayString = "${app.ai.image-cleanup-ms:3600000}")
    public void scheduledPurge() {
        purgeExpired();
    }

    /** 可注入触发（测试直调）：返回本轮删除行数。 */
    @Transactional
    public int purgeExpired() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        jdbc.update("UPDATE chat_images SET body = X'', visionDescription = '' WHERE expiresAt <= ?"
                        + " AND EXISTS (SELECT 1 FROM chat_messages cm WHERE cm.imageId = chat_images.id)", now);
        // 多表 DELETE 不支持 LIMIT（MySQL 1064）→ 派生表圈 id 再单表删（每轮 500 行限流）
        return jdbc.update("DELETE FROM chat_images WHERE id IN (SELECT id FROM ("
                        + " SELECT ci.id FROM chat_images ci LEFT JOIN chat_messages cm ON cm.imageId = ci.id"
                        + " WHERE ci.expiresAt <= ? AND cm.id IS NULL LIMIT 500) dead)", now);
    }
}
