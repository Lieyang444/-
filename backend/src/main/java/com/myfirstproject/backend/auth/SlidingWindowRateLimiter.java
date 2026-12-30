package com.myfirstproject.backend.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * 进程内滑动窗口限流（account spec S1.6/S2.4/R7；单实例 MVP 足够，多实例部署时换 Redis——已登记灰带）。
 * 每 key 一个事件时间戳双端队列，注入 {@link Clock} 便于测试推进时间。
 * 语义两种：
 *  - tryAcquire：每次尝试消费一枚令牌（register 每 IP、R7 读写）；
 *  - checkLimit + record + reset：只计失败数的限流（login 每 email），成功登录即清零（S2.4）。
 * 全方法 synchronized：MVP 流量下锁竞争可忽略，换取实现无懈可击。
 * 桶表自净（harden-backend-for-public-launch R3 / M-9）：匿名面的键由攻击者供给，故窗口清空后
 * 连键一起删、只观察不建桶，并以插入序上限 50,000 逐出最旧键——否则一发异键洪泛即无界涨堆。
 */
public class SlidingWindowRateLimiter {

    /** 桶总数上界（插入序逐出最旧键）。 */
    static final int MAX_BUCKETS = 50_000;

    private final int limit;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> buckets = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Instant>> eldest) {
            return size() > MAX_BUCKETS;
        }
    };

    public SlidingWindowRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
    }

    /** 消费一枚令牌：empty=放行；有值=已超限，值为 Retry-After 秒数（≥1，最旧事件出窗即恢复）。 */
    public synchronized OptionalLong tryAcquire(String key) {
        OptionalLong rejected = checkLimit(key);
        if (rejected.isPresent()) {
            return rejected;
        }
        buckets.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(clock.instant());
        return OptionalLong.empty();
    }

    /** 只观察不消费：已超限返回 Retry-After 秒数，未超限返回 empty；不给陌生键建桶。 */
    public synchronized OptionalLong checkLimit(String key) {
        Deque<Instant> q = evicted(key);
        if (q == null || q.size() < limit) {
            return OptionalLong.empty();
        }
        Duration d = Duration.between(clock.instant(), q.peekFirst().plus(window));
        return OptionalLong.of(Math.max(1, (d.toNanos() + 999_999_999L) / 1_000_000_000L));
    }

    /** 无条件记一次事件（登录失败计数用，不看是否已超限）。 */
    public synchronized void record(String key) {
        buckets.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(clock.instant());
    }

    /** 清零某 key（成功登录抹掉失败计数，S2.4）。 */
    public synchronized void reset(String key) {
        buckets.remove(key);
    }

    /** 全清——仅测试基座在用（上下文跨用例复用，防串窗）。 */
    public synchronized void clear() {
        buckets.clear();
    }

    /** 窗口裁剪；队列已空则连键一起删（R3 S3.1），且可为 null（S3.2 观测不建桶）。 */
    private Deque<Instant> evicted(String key) {
        Deque<Instant> q = buckets.get(key);
        if (q == null) {
            return null;
        }
        Instant floor = clock.instant().minus(window);
        while (!q.isEmpty() && q.peekFirst().isBefore(floor)) {
            q.pollFirst();
        }
        if (q.isEmpty()) {
            buckets.remove(key);
            return null;
        }
        return q;
    }

    /** 包私有只读访问器（桶表是内部状态，供 R3 单测钉自净，不扩公开面）。 */
    synchronized int bucketCount() {
        return buckets.size();
    }

    synchronized boolean tracks(String key) {
        return buckets.containsKey(key);
    }
}
