package com.myfirstproject.backend.guides.facts;

import java.util.Map;
import java.util.Set;

import com.myfirstproject.backend.common.BodyFields;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 候选事实三条写路径（add-attraction-fact-collection R13 S13.6 / R14）。
 *
 * <p>全部挂在 {@code /api/v1/admin/**} 既有门后（401/403/429/413 由 {@code AdminGateInterceptor}
 * 完成，{@code SecurityConfig} 零新增放行——<b>有新增即为错</b>：候选含未发布事实，
 * 一旦被公开面够到就是泄露，S13.7）。体分诊复用 {@link BodyFields}（全仓单源），
 * 故判定序恒为 429 → MALFORMED → UNKNOWN_FIELD → 逐条校验，与 R5/R6 同形。
 *
 * <p>唯一的 GET 是 {@code /refresh-status}：它只回几个运营数字（design D8），<b>不碰候选内容</b>——
 * 候选本身仍不外泄给任何读面，运营看候选由数据库/控制台承担（本件范围不含前端，见 proposal「不在范围内」）。
 */
@RestController
@RequestMapping("/api/v1/admin/attractions/facts")
public class AdminFactsController {

    static final Set<String> IMPORT_FIELDS = Set.of("facts");
    static final Set<String> ACCEPT_FIELDS = Set.of("apply", "lastVerifiedAt");
    static final Set<String> REJECT_FIELDS = Set.of("reason");
    /** add-weekly-fact-auto-refresh §3：自动面入参只有候选集、轮次号与本轮全名单（U4），其余键一律 UNKNOWN_FIELD。 */
    static final Set<String> AUTO_ACCEPT_FIELDS = Set.of("ids", "runId", "roster");
    /** §3.6 回滚面只认轮次号——"顺手多传一个字段名只回滚它"会把一键撤销变成另一次逐字段改写。 */
    static final Set<String> ROLLBACK_FIELDS = Set.of("runId");

    private final FactsService service;
    private final AutoRefreshService autoRefresh;

    public AdminFactsController(FactsService service, AutoRefreshService autoRefresh) {
        this.service = service;
        this.autoRefresh = autoRefresh;
    }

    @PostMapping("/import")
    public Map<String, Object> importFacts(@RequestBody String raw) {
        return service.importFacts(BodyFields.parse(raw, IMPORT_FIELDS));
    }

    @PostMapping("/{id}/accept")
    public Map<String, Object> accept(@PathVariable("id") String id, @RequestBody String raw) {
        return service.accept(id, BodyFields.parse(raw, ACCEPT_FIELDS));
    }

    @PostMapping("/{id}/reject")
    public Map<String, Object> reject(@PathVariable("id") String id, @RequestBody String raw) {
        return service.reject(id, BodyFields.parse(raw, REJECT_FIELDS));
    }

    /**
     * 自动采纳一轮（add-weekly-fact-auto-refresh R15 / §3）。仍走同一道 admin 门与同一套体分诊，
     * 判定序不变：429 → MALFORMED → UNKNOWN_FIELD → 逐条校验。
     */
    @ApiResponse(responseCode = "404", description = "候选不存在（NOT_FOUND，与 R14 S14.6 同口径；"
            + "§3.4 的 AutoRefreshRejectionsTest 已坐实其形状）。")
    @ApiResponse(responseCode = "409", description = "整轮超预算：AUTO_REFRESH_BUDGET_EXCEEDED，"
            + "data 给 {scope, budget, attempted}（design D4）。整轮零写入，拒写本身记进轮次表。"
            + "注解只描述不规定，状态码仍由业务代码抛出。")
    @PostMapping("/auto-accept")
    public Map<String, Object> autoAccept(@RequestBody String raw) {
        return autoRefresh.autoAccept(BodyFields.parse(raw, AUTO_ACCEPT_FIELDS));
    }

    /**
     * 整轮回滚（add-weekly-fact-auto-refresh D5 / tasks §3.6）：把 {@code runId} 那一轮改过的字段
     * 按历史倒序还原回改前值，再按同一道 S7.1 门入队（向量库同步回旧值）。
     *
     * <p>它与 {@code /{id}/accept} 是<b>相反方向</b>的两条通路，共用同一道 admin 门与同一套体分诊。
     * 只认 {@code runId}：给它挑字段的能力，等于把"一键撤销这一轮"降级成"再来一次逐字段改写"，
     * 而那正是回滚要收拾的东西。
     */
    @ApiResponse(responseCode = "404", description = "该 runId 没有任何可还原的历史（NOT_FOUND，"
            + "与 R14 S14.6 未知 id 同口径）——不回滚任何东西也不是成功。")
    @PostMapping("/rollback")
    public Map<String, Object> rollback(@RequestBody String raw) {
        return autoRefresh.rollback(BodyFields.parse(raw, ROLLBACK_FIELDS));
    }

    /**
     * 只读状态面板（add-weekly-fact-auto-refresh D8 / tasks §3.7）：无入参、无副作用，
     * 恰好回五个键（空态为 {@code null}/0，绝不 500）。它是自动面唯一的读出口，
     * 刻意不含候选内容——放明细进来就成了 diff 审阅 UI，与自动面目的相反。
     */
    @GetMapping("/refresh-status")
    public Map<String, Object> refreshStatus() {
        return autoRefresh.refreshStatus();
    }
}
