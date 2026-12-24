package com.myfirstproject.backend.qa;

import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * 同会话并发闸（qa spec S1.4：进行中 ask 的会话再来请求 → 409；不同会话互不影响）。
 * 进程内裁决——多实例部署需换分布式锁，登记为已知灰带（同 guides PV/榜单缓存单实例口径）。
 */
@Component
public class AskLocks {

    private final ConcurrentHashMap<String, Boolean> busy = new ConcurrentHashMap<>();

    /** @return true=获得锁；false=该会话已有进行中的 ask。 */
    public boolean acquire(String sessionId) {
        return busy.putIfAbsent(sessionId, Boolean.TRUE) == null;
    }

    public void release(String sessionId) {
        busy.remove(sessionId);
    }

    public void clear() {
        busy.clear();
    }
}
