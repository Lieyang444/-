package com.myfirstproject.backend.profile;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.myfirstproject.backend.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * R6 trip-profile GET/PATCH（S6.1–S6.6 校验矩阵）。归属一律外置：userId 只来自 access claims，
 * 本服务签名上没有"目标用户"的 body 通道（S6.7 跨用户由设计不可达）。
 * S6.2 裁决：PUT 不提供（架构 §3.1 本期禁 PUT），upsert 由 PATCH 承担。
 */
@Service
public class TripProfileService {

    /** PATCH 白名单恰为四字段（AuthController 层再拦 userId/role 等 → UNKNOWN_FIELD）。null=不改该列。 */
    public static final Set<String> PATCH_FIELDS =
            Set.of("cityCode", "entryDate", "docType", "paymentSetupStatus");

    // 过渡白名单已于 V3__content.sql 落地后退役：cities 表建齐八城 + fk_tp_city 生效，
    // 校验改查库（tasks 2.2 登记的切换点，add-attraction-guides 闭环）。

    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static final Set<String> DOC_TYPES = Set.of("passport", "travelDocument", "other");
    private static final Set<String> PAYMENT_STATUSES = Set.of("none", "alipay", "wechat", "both");
    private static final String CITY_UNKNOWN = "CITY_UNKNOWN";

    private final JdbcTemplate jdbc;

    public TripProfileService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** S6.1 未建档不用 404：全 null 形状统一渲染（档案页一个代码路径）。出口一律字符串形状，不外泄 JDBC 类型。 */
    public Map<String, Object> get(String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT cityCode, entryDate, docType, paymentSetupStatus, updatedAt FROM trip_profiles WHERE userId = ?",
                userId);
        Map<String, Object> body = new LinkedHashMap<>();
        if (rows.isEmpty()) {
            body.put("exists", false);
            body.put("cityCode", null);
            body.put("entryDate", null);
            body.put("docType", null);
            body.put("paymentSetupStatus", null);
            body.put("updatedAt", null);
            return body;
        }
        Map<String, Object> row = rows.get(0);
        LocalDate entryDate = toDate(row.get("entryDate"));
        Instant updatedAt = toInstant(row.get("updatedAt"));
        body.put("exists", true);
        body.put("cityCode", row.get("cityCode"));
        body.put("entryDate", entryDate == null ? null : entryDate.toString());          // YYYY-MM-DD
        body.put("docType", row.get("docType"));                                          // ENUM 回字符串
        body.put("paymentSetupStatus", row.get("paymentSetupStatus"));
        body.put("updatedAt", updatedAt == null ? null : ISO_MILLIS.format(updatedAt));
        return body;
    }

    /**
     * PATCH upsert（S6.2/S6.3）：四字段全可选、null=不改、缺 key=不改？——契约取"缺 key 不改"，
     * 与 JSON Merge Patch 语义一致（S6.3 部分更新的原值保留即此）。显式 null 同样不改
     * （四列没有"清空"的产品语义，MVP 声明）。校验全绿才落库：单条 UPDATE 全列重写（读旧行合并）。
     */
    public Map<String, Object> patch(String userId, FieldUpdates updates) {
        validate(updates);
        // merge 读原始行（不能读 get() 的格式化出口——那是给 HTTP 的字符串形状）
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT cityCode, entryDate, docType, paymentSetupStatus FROM trip_profiles WHERE userId = ?",
                userId);
        boolean exists = !rows.isEmpty();
        Map<String, Object> cur = exists ? rows.get(0) : Map.of();

        String cityCode = updates.cityCode() != null ? updates.cityCode() : (String) cur.get("cityCode");
        LocalDate entryDate = updates.entryDate() != null ? updates.entryDate() : toDate(cur.get("entryDate"));
        String docType = updates.docType() != null ? updates.docType() : (String) cur.get("docType");
        String payment = updates.paymentSetupStatus() != null
                ? updates.paymentSetupStatus() : (String) cur.get("paymentSetupStatus");

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        if (exists) {
            jdbc.update("UPDATE trip_profiles SET cityCode=?, entryDate=?, docType=?, paymentSetupStatus=?, updatedAt=?"
                            + " WHERE userId=?",
                    cityCode, entryDate == null ? null : java.sql.Date.valueOf(entryDate), docType, payment,
                    Timestamp.from(now), userId);
        } else {
            // 未建档起笔时 paymentSetupStatus 缺省回落列 DDL 默认值 'none'（V2 裁决），显式传 null 会绕过 DEFAULT
            jdbc.update("INSERT INTO trip_profiles (userId, cityCode, entryDate, docType, paymentSetupStatus, createdAt, updatedAt)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    userId, cityCode, entryDate == null ? null : java.sql.Date.valueOf(entryDate), docType,
                    payment == null ? "none" : payment, Timestamp.from(now), Timestamp.from(now));
        }
        return get(userId);
    }

    /** 字段级校验（400 VALIDATION_FAILED；cityCode 附 fieldErrors.code=CITY_UNKNOWN，S6.4）。 */
    private void validate(FieldUpdates u) {
        if (u.cityCode() != null) {
            // 格式先行（^[A-Z]{2}-[A-Z]{2}$）——格式不对不谈存在性，错误语义不混
            Integer known = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM cities WHERE code = ? AND active = 1", Integer.class, u.cityCode());
            if (!u.cityCode().matches("^[A-Z]{2}-[A-Z]{2}$") || known == null || known == 0) {
                throw invalid("cityCode", "Unknown city.", CITY_UNKNOWN);
            }
        }
        if (u.entryDate() != null) {
            LocalDate today = LocalDate.now(ZoneOffset.UTC);
            if (u.entryDate().isBefore(today.minusDays(90)) || u.entryDate().isAfter(today.plusDays(365))) {
                throw invalid("entryDate", "Date must be within 90 days in the past to 365 days in the future.", null);
            }
        }
        if (u.docType() != null && !DOC_TYPES.contains(u.docType())) {
            throw invalid("docType", "Not an accepted option.", null);
        }
        if (u.paymentSetupStatus() != null && !PAYMENT_STATUSES.contains(u.paymentSetupStatus())) {
            throw invalid("paymentSetupStatus", "Not an accepted option.", null);
        }
    }

    /** Connector/J 9 的 getObject 返回 java.time 类型（DATE→LocalDate、DATETIME(3)→LocalDateTime，UTC 墙上时间）；兼容 java.sql.*。 */
    private static LocalDate toDate(Object v) {
        if (v == null) {
            return null;
        }
        return v instanceof LocalDate ld ? ld : ((java.sql.Date) v).toLocalDate();
    }

    private static Instant toInstant(Object v) {
        if (v == null) {
            return null;
        }
        return v instanceof java.time.LocalDateTime ldt ? ldt.toInstant(ZoneOffset.UTC)
                : ((Timestamp) v).toInstant();
    }

    private static ApiException invalid(String field, String message, String code) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Some fields need attention.",
                List.of(code == null ? new ApiException.FieldError(field, message)
                                      : new ApiException.FieldError(field, message, code)));
    }

    /** PATCH 的已解析视图：值已过类型闸（字符串/日期形状），业务合法性在 validate。null=本次不触碰该列。 */
    public record FieldUpdates(String cityCode, LocalDate entryDate, String docType, String paymentSetupStatus) {}
}
