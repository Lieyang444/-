package com.myfirstproject.backend.qa;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * R5/R6/R8 端点面（qa spec）。登录门同 AskController：SecurityConfig anyRequest().authenticated()
 * 兜底，游客 401 AUTH_REQUIRED（A3）。PATCH/feedback 走原始体手解（S8.3 UNKNOWN_FIELD 需要
 * 字段全集可见，@RequestBody DTO 会把未知字段静默丢掉）。
 */
@RestController
public class ChatController {

    private final ChatImageService images;
    private final ChatHistoryService history;

    public ChatController(ChatImageService images, ChatHistoryService history) {
        this.images = images;
        this.history = history;
    }

    /** S5.1 上传：multipart 字段名固定 file；一切失败零落库（校验链在 service）。 */
    @PostMapping("/api/v1/chat/images")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Map<String, Object>> uploadImage(
            @RequestPart(value = "file", required = false) MultipartFile file) throws IOException {
        byte[] bytes = file == null ? null : file.getBytes();
        ChatImageService.Upload up = images.upload(userId(), bytes);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("imageId", up.imageId(), "visionDescription", up.visionDescription()));
    }

    @GetMapping("/api/v1/chat/sessions")
    public Map<String, Object> listSessions(@RequestParam(value = "cursor", required = false) String cursor) {
        return history.listSessions(userId(), cursor);
    }

    @GetMapping("/api/v1/chat/sessions/{id}/messages")
    public Map<String, Object> listMessages(@PathVariable("id") String id,
            @RequestParam(value = "cursor", required = false) String cursor) {
        return history.listMessages(userId(), id, cursor);
    }

    @PatchMapping("/api/v1/chat/sessions/{id}")
    public Map<String, Object> renameSession(@PathVariable("id") String id, HttpServletRequest req)
            throws IOException {
        return history.rename(userId(), id, raw(req));
    }

    /** S2.7：删除整条会话（含其消息）。成功 204 无体；非本人与不存在同形 404（防探测）。 */
    @DeleteMapping("/api/v1/chat/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> deleteSession(@PathVariable("id") String id) {
        history.delete(userId(), id);
        return ResponseEntity.noContent().build();
    }

    /** S6.1/S6.3：成功 204 无体（写状态即全部结果）。 */
    @PostMapping("/api/v1/chat/messages/{id}/feedback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> feedback(@PathVariable("id") String id, HttpServletRequest req)
            throws IOException {
        history.feedback(userId(), id, raw(req));
        return ResponseEntity.noContent().build();
    }

    private static String userId() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    private static String raw(HttpServletRequest req) throws IOException {
        return new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
