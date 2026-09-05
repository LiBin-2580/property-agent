package com.propertyagent.server.operations.application;

import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 审计事件事务监听器。
 *
 * <p>成功业务操作通过 ApplicationEventPublisher 发布 OperationsEvent，
 * 本监听器在 BEFORE_COMMIT 阶段将其持久化。</p>
 *
 * <p>约束：
 * <ul>
 *   <li>只依赖 operations.api 类型</li>
 *   <li>不依赖来源模块 application/repository/dto</li>
 *   <li>不直接查询其他模块表</li>
 *   <li>审计写入失败时关键业务事务整体回滚（不捕获异常后静默继续）</li>
 * </ul></p>
 */
@Component
public class OperationsEventListener {

    private static final Logger log = LoggerFactory.getLogger(OperationsEventListener.class);

    private final AuditEventService auditEventService;

    public OperationsEventListener(AuditEventService auditEventService) {
        this.auditEventService = auditEventService;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onAuditEvent(OperationsEvent event) {
        log.debug("BEFORE_COMMIT 审计事件 action={} objectType={}", event.action(), event.objectType());
        auditEventService.append(event);
        // 写入失败不捕获——让异常传播导致业务事务回滚
    }
}
