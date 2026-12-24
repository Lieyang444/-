package com.myfirstproject.backend.guides;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * PV 异步记录（guides S2.3/S4.1/S4.2）：
 * visitor = 登录 sub / 匿名 IP，统一 SHA256(source|UTCday|salt) 落 page_view_visitors，
 * 首次出现（INSERT IGNORE 影响 1 行）才对 page_view_stats 计数 +1 —— 日去重即"visitor 行存在性"。
 * 原始 IP/userId 永不落库（S4.2）；任何异常只记日志，永不冒泡到响应（S2.3）。
 */
@Service
public class PvService {

    private static final Logger log = LoggerFactory.getLogger(PvService.class);

    private final JdbcTemplate jdbc;
    private final String salt;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pv-writer");
        t.setDaemon(true);
        return t;
    });

    public PvService(JdbcTemplate jdbc, @Value("${app.pv-salt}") String salt) {
        this.jdbc = jdbc;
        this.salt = salt;
    }

    /** 即发即忘；提交动作本身零阻塞、零抛出（在 200 响应路径上调用）。 */
    public void recordAsync(String targetType, String targetId, Optional<String> userId, String ip) {
        String source = userId.orElse(ip);
        executor.submit(() -> {
            try {
                String day = LocalDate.now(ZoneOffset.UTC).toString();
                String hash = sha256Hex(source + "|" + day + "|" + salt);
                int first = jdbc.update("INSERT IGNORE INTO page_view_visitors (targetType, targetId, date, visitorHash, firstSeenAt)"
                                + " VALUES (?, ?, ?, ?, ?)", targetType, targetId, day, hash, nowTs());
                if (first > 0) {
                    jdbc.update("INSERT INTO page_view_stats (targetType, targetId, date, pv) VALUES (?, ?, ?, 1)"
                                    + " ON DUPLICATE KEY UPDATE pv = pv + 1", targetType, targetId, day);
                }
            } catch (Exception e) {
                log.warn("pv write failed (ignored) target={}/{}: {}", targetType, targetId, e.toString());
            }
        });
    }

    /** INSERT IGNORE 的 firstSeenAt 传 epoch-millis 会写入整数——DATETIME(3) 需要真时间戳，此处显式转换。 */
    static java.sql.Timestamp nowTs() {
        return java.sql.Timestamp.from(Instant.now());
    }

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
