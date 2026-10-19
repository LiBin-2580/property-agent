package com.propertyagent.server.customerservice.application;

import com.propertyagent.server.customerservice.api.CollectionNotificationConversationService;
import com.propertyagent.server.customerservice.api.SystemNotificationOrigin;
import com.propertyagent.server.customerservice.domain.Conversation;
import com.propertyagent.server.customerservice.repository.ConversationRepository;
import com.propertyagent.server.identity.api.StaffConversationOwnerEligibilityPort;
import com.propertyagent.server.operations.api.AuditEventService;
import com.propertyagent.server.operations.api.OperationsEvent;
import com.propertyagent.server.property.api.StaffConversationPropertyEligibilityPort;
import com.propertyagent.server.shared.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 系统催缴通知会话实现（27.d-S1）。
 *
 * <p>锁顺序（固定，不得反转）：owner_account FOR SHARE → property_unit FOR SHARE →
 * property_owner_binding FOR SHARE → 通知 advisory xact lock（tenant/community/owner/unit）
 * → conversation FOR NO KEY UPDATE → message INSERT。业主账号与绑定锁在同一事务内
 * 持有到通知写入提交，解绑/停用事务必须等待；若解绑或停用先提交，则本次通知拒绝。
 * 每个业主房屋只有一个 source=COLLECTION_REMINDER 会话；WAITING_OWNER 复用、
 * RESOLVED 重激活、OPEN/WAITING_STAFF 保守跳过。消息写入委托
 * {@link MessageSendService#sendSystemNotification}，异常向上抛出由调用方回滚。</p>
 *
 * <p>行锁与唯一索引探测统一走 JdbcTemplate：本事务刚插入的行在 MyBatis
 * {@code selectList(... FOR UPDATE)} 下不可见（同条件 JdbcTemplate 可见），
 * 使用 JDBC 锁定后再由仓储读取实体，避免把已创建会话误判为缺失。</p>
 */
@Service
public class CollectionNotificationConversationServiceImpl implements CollectionNotificationConversationService {

    private static final String IDEMPOTENCY_PREFIX = "collection-notice:v1:";

    private final ConversationRepository conversationRepository;
    private final MessageSendService messageSendService;
    private final StaffConversationOwnerEligibilityPort ownerEligibility;
    private final StaffConversationPropertyEligibilityPort propertyEligibility;
    private final AuditEventService audits;
    private final JdbcTemplate jdbc;

    public CollectionNotificationConversationServiceImpl(ConversationRepository conversationRepository,
            MessageSendService messageSendService,
            StaffConversationOwnerEligibilityPort ownerEligibility,
            StaffConversationPropertyEligibilityPort propertyEligibility,
            AuditEventService audits, JdbcTemplate jdbc) {
        this.conversationRepository = conversationRepository;
        this.messageSendService = messageSendService;
        this.ownerEligibility = ownerEligibility;
        this.propertyEligibility = propertyEligibility;
        this.audits = audits;
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public NotificationResult sendSystemNotification(NotificationCommand command) {
        validate(command);
        UUID tenantId = command.tenantId();
        UUID communityId = command.communityId();
        scope(tenantId, communityId);

        lockCurrentOwnerBinding(tenantId, communityId, command.ownerAccountId(), command.unitId());

        lockOwnerUnit(tenantId, communityId, command.ownerAccountId(), command.unitId());

        Conversation conversation = lockConversation(tenantId, communityId,
                command.ownerAccountId(), command.unitId()).orElse(null);
        if (conversation == null) {
            boolean created = insertConversation(command);
            conversation = lockConversation(tenantId, communityId, command.ownerAccountId(), command.unitId())
                    .orElseThrow(() -> new IllegalStateException(
                            "COLLECTION_NOTIFICATION_CONVERSATION_INSERT_FAILED"));
            if (created) {
                UUID messageId = send(command, conversation);
                return new NotificationResult(conversation.getId(), messageId, true, false, Outcome.SENT);
            }
            // 唯一索引冲突说明并发已创建（advisory lock 外的兜底），按既有会话规则继续。
        }

        if (Conversation.STATUS_WAITING_OWNER.equals(conversation.getStatus())) {
            UUID messageId = send(command, conversation);
            return new NotificationResult(conversation.getId(), messageId, false, false, Outcome.SENT);
        }
        if (Conversation.STATUS_RESOLVED.equals(conversation.getStatus())) {
            reopen(conversation, command);
            UUID messageId = send(command, conversation);
            return new NotificationResult(conversation.getId(), messageId, false, true, Outcome.SENT);
        }
        // OPEN / WAITING_STAFF：人工正在处理，本轮自动通知保守跳过。
        return new NotificationResult(conversation.getId(), null, false, false,
                Outcome.HUMAN_FOLLOWUP_PENDING);
    }

    private Optional<Conversation> lockConversation(UUID tenantId, UUID communityId,
            UUID ownerAccountId, UUID unitId) {
        // FOR NO KEY UPDATE：与消息外键校验取得的 KEY SHARE 兼容，避免与回复路径
        // “先插 message（KEY SHARE）再更新 conversation”形成锁顺序反转。
        List<UUID> ids = jdbc.query("SELECT id FROM conversation WHERE tenant_id=? AND community_id=? "
                        + "AND owner_account_id=? AND unit_id=? AND source='COLLECTION_REMINDER' "
                        + "FOR NO KEY UPDATE",
                (rs, row) -> rs.getObject(1, UUID.class), tenantId, communityId, ownerAccountId, unitId);
        return ids.stream().findFirst().flatMap(id -> conversationRepository.findById(tenantId, id));
    }

    private boolean insertConversation(NotificationCommand command) {
        UUID conversationId = UUID.randomUUID();
        int inserted = jdbc.update("INSERT INTO conversation(id,tenant_id,community_id,owner_account_id,unit_id,"
                        + "status,control_state,processing_state,has_unread_for_owner,version,created_at,updated_at,"
                        + "source,source_batch_id,source_item_id,source_approval_id) "
                        + "VALUES(?,?,?,?,?,'WAITING_OWNER','AGENT_ACTIVE','RESULT',true,0,now(),now(),"
                        + "'COLLECTION_REMINDER',?,?,?) ON CONFLICT DO NOTHING",
                conversationId, command.tenantId(), command.communityId(), command.ownerAccountId(),
                command.unitId(), command.origin().batchId(), command.origin().itemId(),
                command.origin().approvalId());
        return inserted == 1;
    }

    private void reopen(Conversation conversation, NotificationCommand command) {
        String from = conversation.getStatus();
        conversation.setStatus(Conversation.STATUS_WAITING_OWNER);
        conversation.setProcessingState(Conversation.PROCESSING_STATE_RESULT);
        conversation.setUpdatedAt(Instant.now());
        if (conversationRepository.update(conversation) != 1) {
            throw new BusinessException("VERSION_CONFLICT", HttpStatus.CONFLICT,
                    "对话已被并发修改，请刷新后重试");
        }
        audits.append(new OperationsEvent(UUID.randomUUID(), command.tenantId(), command.communityId(),
                Instant.now(), AuditEventService.DOMAIN_CUSTOMER_SERVICE, AuditEventService.ACTOR_SYSTEM,
                null, "系统", null, "COLLECTION_NOTIFICATION_CONVERSATION_REOPENED", "L1",
                "conversation", conversation.getId(), from, Conversation.STATUS_WAITING_OWNER,
                AuditEventService.RESULT_SUCCESS, null, conversation.getId().toString(),
                Map.of("businessKey", command.businessKey())));
    }

    private UUID send(NotificationCommand command, Conversation conversation) {
        return messageSendService.sendSystemNotification(command.tenantId(), command.communityId(),
                conversation, command.content(), idempotencyKey(command.businessKey()));
    }

    private void validate(NotificationCommand command) {
        if (command == null || command.tenantId() == null || command.communityId() == null
                || command.ownerAccountId() == null || command.unitId() == null
                || command.origin() == null) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST,
                    "系统通知缺少可信范围或来源");
        }
        if (command.content() == null || command.content().isBlank()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "系统通知内容不能为空");
        }
        if (command.businessKey() == null || command.businessKey().isBlank()) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "系统通知业务键不能为空");
        }
        SystemNotificationOrigin origin = command.origin();
        if (origin.type() == SystemNotificationOrigin.Type.BATCH_REMINDER
                && (origin.batchId() == null || origin.itemId() == null)) {
            throw new BusinessException("VALIDATION_FAILED", HttpStatus.BAD_REQUEST, "批量来源不完整");
        }
    }

    /**
     * 在同一事务内锁定 ACTIVE 业主、双域房屋与当前有效绑定，直到通知写入提交。
     *
     * <p>仅用无锁查询判断绑定会在“查询后解绑/停用”窗口内向已失效业主发送通知；
     * 这里复用 23.b 的资格端口取得 FOR SHARE 行锁，使解绑/停用 UPDATE 等待本事务，
     * 或在本事务开始前已提交时使资格检查失败。Tenant/Community/Owner/Unit 四要素
     * 同时校验，不依赖单一 Tenant 过滤。</p>
     */
    private void lockCurrentOwnerBinding(UUID tenantId, UUID communityId, UUID ownerAccountId, UUID unitId) {
        if (!ownerEligibility.lockActiveOwner(tenantId, communityId, ownerAccountId)) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "业主账号不存在或已停用");
        }
        if (!propertyEligibility.lockCurrentOwnerBinding(tenantId, communityId, ownerAccountId, unitId)) {
            throw new BusinessException("NOT_FOUND", HttpStatus.NOT_FOUND, "房屋不存在或未绑定");
        }
    }

    private void lockOwnerUnit(UUID tenantId, UUID communityId, UUID ownerAccountId, UUID unitId) {
        String key = "collection-notice:" + tenantId + ":" + communityId + ":" + ownerAccountId + ":" + unitId;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> null, key);
    }

    private void scope(UUID tenantId, UUID communityId) {
        jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantId.toString());
        jdbc.queryForObject("SELECT set_config('app.community_id', ?, true)", String.class, communityId.toString());
    }

    /** 稳定幂等键：独立命名空间 + businessKey 摘要，长度不超过 idempotency_record.key(128)。 */
    static String idempotencyKey(String businessKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(businessKey.getBytes(StandardCharsets.UTF_8));
            return IDEMPOTENCY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
