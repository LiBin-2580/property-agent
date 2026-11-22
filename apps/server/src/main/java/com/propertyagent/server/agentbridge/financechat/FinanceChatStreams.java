package com.propertyagent.server.agentbridge.financechat;

import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
class FinanceChatStreams {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(FinanceChatStreams.class);
    private static final long POLL_MS = 400;
    private static final long HEARTBEAT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long SESSION_MS = 140_000;
    private final FinanceChatService chat;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final ThreadPoolExecutor connections;

    FinanceChatStreams(FinanceChatService chat, FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.chat = chat;
        this.sessions = sessions;
        var threads = new CustomizableThreadFactory("staff-chat-stream-");
        threads.setDaemon(true);
        connections = new ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), threads);
    }

    SseEmitter attach(TenantContext scope, UUID turnId, String sessionId, String lastEvent) {
        var first = chat.streamFrame(scope, turnId, false);
        long previous = lastEvent == null ? 0 : parseLast(lastEvent);
        if (previous > first.revision()) throw FinanceChatCommand.invalid();
        var emitter = new SseEmitter(SESSION_MS);
        var closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> {
            closed.set(true);
            emitter.complete();
        });
        emitter.onError(failure -> closed.set(true));
        try {
            connections.execute(() -> publish(scope, turnId, sessionId, previous, emitter, closed));
        } catch (RejectedExecutionException full) {
            throw new BusinessException(
                    "SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "实时连接繁忙，请继续查询当前轮次");
        }
        return emitter;
    }

    private void publish(
            TenantContext scope, UUID turnId, String sessionId, long previous,
            SseEmitter emitter, AtomicBoolean closed) {
        try (var ignored = TenantContext.bind(scope)) {
            long sent = previous;
            long heartbeat = System.nanoTime();
            boolean first = true;
            while (!closed.get() && sessionMatches(scope, sessionId)) {
                var frame = chat.streamFrame(scope, turnId, !first);
                if (closed.get() || !sessionMatches(scope, sessionId)) break;
                if (first || frame.revision() > sent) {
                    var event = SseEmitter.event()
                            .name(!frame.active() ? "done" : first ? "snapshot" : "step")
                            .data(frame.view(), MediaType.APPLICATION_JSON);
                    if (frame.revision() > sent) {
                        event.id(Long.toString(frame.revision()));
                        sent = frame.revision();
                    }
                    emitter.send(event);
                    heartbeat = System.nanoTime();
                } else if (System.nanoTime() - heartbeat >= HEARTBEAT_NANOS) {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                    heartbeat = System.nanoTime();
                }
                if (!frame.active()) break;
                first = false;
                Thread.sleep(POLL_MS);
            }
        } catch (IOException | BusinessException | IllegalStateException closedOrRevoked) {
            // The request disconnected or its permissions changed during the stream.
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException unavailable) {
            LOG.warn("staff_chat_stream_unavailable");
        } finally {
            closed.set(true);
            emitter.complete();
        }
    }

    private boolean sessionMatches(TenantContext expected, String id) {
        Session session = sessions.findById(id);
        if (session == null || session.isExpired()) return false;
        SecurityContext security = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        var principal = security == null ? null : security.getAuthentication();
        return principal != null && principal.isAuthenticated() && expected.equals(principal.getDetails());
    }

    private static long parseLast(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) throw FinanceChatCommand.invalid();
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw FinanceChatCommand.invalid();
        }
    }

    @PreDestroy
    void stop() {
        connections.shutdownNow();
    }
}
