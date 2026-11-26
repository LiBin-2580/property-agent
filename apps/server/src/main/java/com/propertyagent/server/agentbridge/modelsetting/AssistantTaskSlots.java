package com.propertyagent.server.agentbridge.modelsetting;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/** Per-workload execution slots; HTTP waits never block Spring's shared scheduling thread. */
final class AssistantTaskSlots implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AssistantTaskSlots.class);
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Semaphore slots = new Semaphore(2);
    private final String workload;
    private final boolean scheduled;

    AssistantTaskSlots(String workload, boolean scheduled) {
        this.workload = workload;
        this.scheduled = scheduled;
    }

    void submit(Runnable task) {
        if (!scheduled || !slots.tryAcquire()) return;
        try {
            executor.execute(
                    () -> {
                        try {
                            task.run();
                        } catch (RuntimeException e) {
                            log.warn(
                                    "assistant_task_failure workload={} type={}",
                                    workload,
                                    e.getClass().getSimpleName());
                        } finally {
                            slots.release();
                        }
                    });
        } catch (RejectedExecutionException e) {
            slots.release();
            if (!executor.isShutdown()) throw e;
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
