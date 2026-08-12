package com.propertyagent.server.shared;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * serviceAuth Nonce 去重表（最小实现，ADR-013）。
 *
 * <p>Nonce 保留期 ≥10 分钟，重复即拒绝；进程重启丢失可接受（M1 单进程），
 * 多实例部署时在 M4 评估共享存储。</p>
 */
@Component
public class NonceStore {

    /** 保留期（秒）：契约下限 10 分钟。 */
    private static final long RETENTION_SECONDS = 600;

    private final ConcurrentHashMap<String, Long> seen = new ConcurrentHashMap<>();

    /**
     * 登记 Nonce；首次见返回 true，重复（保留期内）返回 false。
     */
    public boolean checkAndRegister(String nonce) {
        long now = Instant.now().getEpochSecond();
        evict(now);
        return seen.putIfAbsent(nonce, now) == null;
    }

    /** 定时清理过期 Nonce（保留期的一半为周期）。 */
    @Scheduled(fixedDelay = 300_000)
    public void evictExpired() {
        evict(Instant.now().getEpochSecond());
    }

    private void evict(long now) {
        long cutoff = now - RETENTION_SECONDS;
        seen.entrySet().removeIf(entry -> entry.getValue() < cutoff);
    }
}
