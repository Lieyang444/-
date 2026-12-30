package com.myfirstproject.backend.home;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import com.myfirstproject.backend.common.LogRedactor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * home S3.2 手写进程内缓存（无 Caffeine 依赖，architecture v2 单实例裁决）：
 * fresh 直返；stale 先供旧值 + 异步 single-flight 刷新（失败保留旧值 + 60s 冷却，防空转刷库）；
 * 冷启动 single-flight 同步加载（并发首访只打一次库，失败异常上抛由调用方故障隔离，不缓存失败）。
 */
public class BlockCache {

    private static final Logger log = LoggerFactory.getLogger(BlockCache.class);
    private static final long FAILURE_COOLDOWN_NANOS = Duration.ofSeconds(60).toNanos();

    private final long ttlNanos;
    private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final Set<String> refreshing = ConcurrentHashMap.newKeySet();
    private final Object coldLock = new Object();
    private final ExecutorService refresher = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "home-cache-refresh");
        t.setDaemon(true);
        return t;
    });

    private record Entry(Object value, long freshUntilNanos, long retryAfterNanos) {
    }

    public BlockCache(Duration ttl) {
        this.ttlNanos = ttl.toNanos();
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, Supplier<T> loader) {
        Entry e = entries.get(key);
        long now = System.nanoTime();
        if (e != null && now < e.freshUntilNanos()) {
            return (T) e.value();
        }
        if (e != null) { // serve-stale：先供旧值，后台刷新
            triggerRefresh(key, loader, e);
            return (T) e.value();
        }
        synchronized (coldLock) { // 冷启动单飞：等锁者复查命中，仅一人打库
            e = entries.get(key);
            if (e != null) {
                if (System.nanoTime() < e.freshUntilNanos()) {
                    return (T) e.value();
                }
                triggerRefresh(key, loader, e);
                return (T) e.value();
            }
            T value = loader.get(); // 失败上抛：无旧值可救，调用方 safeBlock 兜 null
            entries.put(key, new Entry(value, System.nanoTime() + ttlNanos, 0));
            return value;
        }
    }

    private <T> void triggerRefresh(String key, Supplier<T> loader, Entry stale) {
        long now = System.nanoTime();
        if (now < stale.retryAfterNanos()) {
            return; // 刷新失败冷却窗
        }
        if (!refreshing.add(key)) {
            return; // single-flight
        }
        refresher.submit(() -> {
            try {
                T value = loader.get();
                entries.put(key, new Entry(value, System.nanoTime() + ttlNanos, 0));
            } catch (RuntimeException ex) {
                log.warn("home cache refresh failed, keeping stale key={} detail={}",
                        key, LogRedactor.redact(ex.toString()));
                entries.put(key, new Entry(stale.value(), stale.freshUntilNanos(),
                        System.nanoTime() + FAILURE_COOLDOWN_NANOS));
            } finally {
                refreshing.remove(key);
            }
        });
    }

    /** S2.5：admin 变更后主动失效指定区块。 */
    public void evict(String key) {
        entries.remove(key);
    }

    /** 测试基座跨用例复位（进程内状态不随库清空）。 */
    public void clear() {
        entries.clear();
        refreshing.clear();
    }
}
