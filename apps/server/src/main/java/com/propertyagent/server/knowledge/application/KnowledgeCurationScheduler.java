package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.shared.TenantContext;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 策展 Worker 调度（P018 §6.2）：单线程后台执行，避免长文档分块阻塞其他
 * {@code @Scheduled} 维护任务；同一时刻最多一个批次的作业在跑。
 */
@Component
public class KnowledgeCurationScheduler {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeCurationScheduler.class);
    private static final int JOBS_PER_TICK = 3;

    private final KnowledgeCurationWorker worker;
    private final String tenant;
    private final String community;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "knowledge-curation-worker");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean running = new AtomicBoolean(false);

    public KnowledgeCurationScheduler(KnowledgeCurationWorker worker,
                                      @Value("${app.seed.tenant-id:}") String tenant,
                                      @Value("${app.seed.community-id:}") String community) {
        this.worker = worker;
        this.tenant = tenant;
        this.community = community;
    }

    @Scheduled(
            initialDelayString = "${app.knowledge.curation.worker-initial-delay-ms:30000}",
            fixedDelayString = "${app.knowledge.curation.worker-interval-ms:5000}")
    public void dispatch() {
        if (tenant == null || tenant.isBlank() || community == null || community.isBlank()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        executor.submit(() -> {
            try {
                TenantContext scope = new TenantContext(UUID.fromString(tenant),
                        UUID.fromString(community), null);
                try (TenantContext.Scope ignored = TenantContext.bind(scope)) {
                    int expired = worker.expireLeases(scope);
                    if (expired > 0) {
                        log.error("ops_alert event=knowledge_curation status=lease_expired count={}", expired);
                    }
                    for (int index = 0; index < JOBS_PER_TICK; index++) {
                        if (!worker.processOne(scope)) {
                            break;
                        }
                    }
                }
            } catch (RuntimeException failure) {
                log.error("ops_alert event=knowledge_curation status=dispatch_failed failureType={}",
                        failure.getClass().getSimpleName());
            } finally {
                running.set(false);
            }
        });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
