package com.myfirstproject.backend.guides.facts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 快照落盘位置的读取侧（add-attraction-fact-collection R13 S13.2 / design D6）。
 *
 * <p>候选事实只存"指针 + 内容指纹"（{@code snapshotPath} + {@code snapshotSha}），正文不进库——
 * 采集快照是人审证据，归仓库文件管（{@code docs/collect/snapshots/}），不接受上传、不接受 URL。
 *
 * <p>三条硬约束：
 * <ol>
 *   <li><b>不做路径穿越</b>：{@code snapshotPath} 是仓库内相对路径，任何 {@code ..}、绝对路径、
 *       Windows 盘符、越出 root 的解析一律判"不可读"（不是异常）。判不了就落 400，
 *       绝不允许读 root 之外的字节，也绝不让接口 500。</li>
 *   <li><b>缺失即业务错</b>：文件不存在/不可读返回 {@link Optional#empty()}，由校验层按 S13.2
 *       落 400 {@code VALIDATION_FAILED} + {@code fieldErrors.field="snapshotSha"}。</li>
 *   <li><b>指纹口径唯一</b>：sha256 覆盖快照文件的原始字节（UTF-8 文本），与采集作业
 *       （{@code docs/collect/run.mjs}）写入时对同一批字节算的哈希同构；import 时以<b>重算值</b>为准，
 *       故仓库换行符归一化不会造成假阳性——比对的两端永远是同一份字节。</li>
 * </ol>
 */
@Component
public class SnapshotStore {

    /** 仓库内相对 root；mvn 的 CWD 是 backend/，故解析时逐级向上找（与 dev 从仓库根启动同构）。 */
    private final Path root;

    public SnapshotStore(@Value("${app.facts.snapshot-root:docs/collect/snapshots}") String relativeRoot) {
        this.root = locate(Paths.get(relativeRoot).normalize());
    }

    /** 解析结果：正文（供证据子串门）+ 原始字节 sha256（64 位小写 hex）。 */
    public record Snapshot(String text, String sha256) {
    }

    /** 读不到就 empty：调用方没有"部分可读"这种中间态可用。 */
    public Optional<Snapshot> read(String snapshotPath) {
        if (snapshotPath == null || snapshotPath.isBlank()) {
            return Optional.empty();
        }
        if (snapshotPath.indexOf('\0') >= 0 || snapshotPath.startsWith("/") || snapshotPath.startsWith("\\")
                || snapshotPath.contains(":")) {
            return Optional.empty();
        }
        Path resolved;
        try {
            resolved = root.resolve(snapshotPath).normalize();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!resolved.startsWith(root)) {
            return Optional.empty();
        }
        if (!Files.isRegularFile(resolved)) {
            return Optional.empty();
        }
        try {
            byte[] raw = Files.readAllBytes(resolved);
            return Optional.of(new Snapshot(new String(raw, StandardCharsets.UTF_8), sha256(raw)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** 测试/自检用：root 的绝对位置（只读诊断，不外泄给接口）。 */
    public Path root() {
        return root;
    }

    static String sha256(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new UncheckedIOException(new IOException("SHA-256 unavailable", e));
        }
    }

    /** 从 CWD 逐级向上找到含该相对路径的祖先目录；全找不到则退回 CWD 相对路径（读侧自然判缺失）。 */
    private static Path locate(Path relative) {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve(relative).normalize();
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return Paths.get("").toAbsolutePath().resolve(relative).normalize();
    }
}
