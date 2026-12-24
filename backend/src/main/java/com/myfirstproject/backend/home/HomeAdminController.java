package com.myfirstproject.backend.home;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * S2.3 admin 推荐位（operator 门/30 次每分钟写限流/64KB 由 AdminGateInterceptor 承担，
 * 此处仅叠加本模块 8KB 载荷上限，S7.2）。PATCH 是"单资源整组替换"的禁 PUT 公约形态。
 */
@RestController
public class HomeAdminController {

    private static final int MAX_BODY_BYTES = 8 * 1024;

    private final HomeAdminService admin;

    public HomeAdminController(HomeAdminService admin) {
        this.admin = admin;
    }

    @GetMapping("/api/v1/admin/recommend-slots")
    public Map<String, Object> list() {
        return admin.currentGroup();
    }

    @PatchMapping("/api/v1/admin/recommend-slots")
    public Map<String, Object> replace(@RequestBody String raw) {
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                    "Request body exceeds 8KB.");
        }
        return admin.replace(raw);
    }
}
