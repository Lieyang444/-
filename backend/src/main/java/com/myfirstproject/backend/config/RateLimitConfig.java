package com.myfirstproject.backend.config;

import java.time.Clock;
import java.time.Duration;

import com.myfirstproject.backend.auth.SlidingWindowRateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 四个限流桶（account spec S1.6/S2.4/R7，阈值来自 app.rate-limit.*，默认值即 spec 数值）。
 * 注入处用 @Qualifier 按 Bean 方法名选取；R7 两桶在 16D JwtAuthFilter 落地后接管已认证流量。
 */
@Configuration
public class RateLimitConfig {

    @Bean
    Clock appClock() {
        return Clock.systemUTC();
    }

    @Bean
    SlidingWindowRateLimiter registerIpLimiter(
            @Value("${app.rate-limit.register-per-hour}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofHours(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter loginFailLimiter(
            @Value("${app.rate-limit.login-fail-per-15min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(15), clock);
    }

    // ===== harden-backend-for-public-launch R5（H-4）：登录面另两道预算 =====
    @Bean
    SlidingWindowRateLimiter loginIpFailLimiter(
            @Value("${app.rate-limit.login-ip-fail-per-15min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(15), clock);
    }

    @Bean
    SlidingWindowRateLimiter loginAttemptsLimiter(
            @Value("${app.rate-limit.login-attempts-per-min:300}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter authWriteLimiter(
            @Value("${app.rate-limit.auth-write-per-min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter authReadLimiter(
            @Value("${app.rate-limit.read-per-min}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== guides spec R8 =====
    @Bean
    SlidingWindowRateLimiter contentReadLimiter(
            @Value("${app.rate-limit.public-read-per-min:120}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter adminWriteLimiter(
            @Value("${app.rate-limit.admin-write-per-min:30}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== home spec S1.4：聚合端点单桶 60/min/IP（防刷穿 DB；正常 ISR 流量不可能触发） =====
    @Bean
    SlidingWindowRateLimiter homeReadLimiter(
            @Value("${app.rate-limit.home-read-per-min:60}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== qa spec S1.6：ask 单桶 10/min/用户（LLM 成本护栏；日配额组件另行，tasks 2.5） =====
    @Bean
    SlidingWindowRateLimiter askLimiter(
            @Value("${app.rate-limit.ask-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== articles R9（add-ai-writing-and-attraction-tools design D10）：assist 专属桶，键 u:sub =====
    // 为什么不借 authWriteLimiter：assist 的成本是"一次生成 + 两次送审"，与发帖/评论这类写面
    // 完全不同量级；同键共桶会让"多点几次润色"直接挤掉他自己发帖/评论的额度（add-todo-list D6、
    // articles D8 的拒共桶判例）。阈值 20/分：一次表单点击最多三个 kind 各一次，留 6 倍余量。
    // 已知代价（proposal 风险 1，用户 2026-12-29 定调不开豁免）：JwtAuthFilter 对所有已认证
    // 非安全方法仍统一计 authWriteLimiter，故 assist 每次点用仍吃全局写预算 1 格——本桶只做
    // "assist 自身不被别人挤占"的隔离，不承诺解耦。
    @Bean
    SlidingWindowRateLimiter aiAssistLimiter(
            @Value("${app.rate-limit.ai-assist-per-min:20}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== account R12：邮箱验证的两个独立桶 =====
    // send 键=userId（已认证端点，成本是"发一封信"；重发是低频动作，5 次/15min 足够）
    @Bean
    SlidingWindowRateLimiter emailVerifySendLimiter(
            @Value("${app.rate-limit.email-verify-send-per-15min:5}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(15), clock);
    }

    // verify 键=IP（匿名可达：待验证账户按 R9 没有会话，IP 是匿名侧唯一可用键；防拿随机票刷 DB）
    @Bean
    SlidingWindowRateLimiter emailVerifyLimiter(
            @Value("${app.rate-limit.email-verify-per-min:30}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== community spec R2：waitlist 键=IP（本期唯一匿名写面，与 emailVerify 同判例） =====
    // 阈值压到 10/min：正常人手点一次用不到十分之一，而脚本刷名单在写库之前就被挡。
    @Bean
    SlidingWindowRateLimiter waitlistLimiter(
            @Value("${app.rate-limit.waitlist-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== community spec R6–R10（add-community-engagement）：两个桶键都是 userId =====
    // design D9：这三个面必须登录，凭证就是天然的键，比 IP 准（IP 在 NAT 后会误伤）。
    // 评论是唯一能灌内容的面，所以阈值最低；投票/收藏是同一形状的轻量 upsert，共用一把桶。
    @Bean
    SlidingWindowRateLimiter commentLimiter(
            @Value("${app.rate-limit.comment-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter engagementLimiter(
            @Value("${app.rate-limit.engagement-per-min:60}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== todo spec B8：两把 todo 专属桶，键 u:userId（design D6）=====
    // 不借 R7 的 authWrite/read 全局桶——todo 的预算与 auth 面隔离，互相挤占是误伤源。
    @Bean
    SlidingWindowRateLimiter todoWriteLimiter(
            @Value("${app.rate-limit.todo-write-per-min:30}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter todoReadLimiter(
            @Value("${app.rate-limit.todo-read-per-min:120}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== articles spec R8（add-article-engagement design D8）：三把独立桶，一律不与 posts 侧共用 =====
    // 为什么不借 commentLimiter/engagementLimiter：同一个人在社区帖刷评论会耗尽他写文章评论的预算
    // （两资源同键互伤），add-todo-list 已就同一问题裁决"拒共桶"。
    // 读侧另立一把：articles 列表每页要额外打三条聚合 SQL，必须有一把能独立调阈值的桶——
    // 今天这两个 GET 不在任何桶内，把它们纳入是<b>有意的行为变更</b>（proposal 影响面已记）。
    @Bean
    SlidingWindowRateLimiter articleReadLimiter(
            @Value("${app.rate-limit.article-read-per-min:120}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter articleCommentLimiter(
            @Value("${app.rate-limit.article-comment-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter articleEngagementLimiter(
            @Value("${app.rate-limit.article-engagement-per-min:60}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== users spec R3（add-user-module D4）：私信独立预算，键 u:userId =====
    @Bean
    SlidingWindowRateLimiter dmWriteLimiter(
            @Value("${app.rate-limit.dm-write-per-min:30}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    @Bean
    SlidingWindowRateLimiter dmReadLimiter(
            @Value("${app.rate-limit.dm-read-per-min:120}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }

    // ===== search R6（add-semantic-search D5）：搜索专属桶，键 u:sub / ip:clientIp =====
    // 不借 contentReadLimiter/articleReadLimiter：检索是两腿全表扫的应用层排序，成本量级不同于列表读，
    // 与它们共用一把桶会让"刷搜索"和"刷列表"互相挤占（add-todo-list D6 / articles D8 的拒共桶判例）。
    @Bean
    SlidingWindowRateLimiter searchLimiter(
            @Value("${app.rate-limit.search-per-min:10}") int limit, Clock clock) {
        return new SlidingWindowRateLimiter(limit, Duration.ofMinutes(1), clock);
    }
}
