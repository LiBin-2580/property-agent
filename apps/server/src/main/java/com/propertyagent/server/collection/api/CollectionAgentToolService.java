package com.propertyagent.server.collection.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 催缴 Agent 工具公共服务（@NamedInterface）。
 *
 * <p>agentbridge 只能依赖此 API，禁止直接引用 collection.application / collection.repository。
 * 所有操作走催缴状态机和安全门禁。</p>
 */
public interface CollectionAgentToolService {

    /**
     * 记录缴费承诺（L1 写），返回可信账单与承诺字段供 ToolPipeline 生成确定性确认。
     *
     * <p>unitId / ownerAccountId 可传 null，由服务从账单可信上下文推导。</p>
     */
    PromiseResult recordPromise(UUID tenantId, UUID communityId,
                                UUID billId, UUID unitId, UUID ownerAccountId,
                                LocalDate promisedDate, BigDecimal amount,
                                UUID sourceMessageId);

    /**
     * 创建服务争议并暂停催缴（L1 写）。
     *
     * <p>ownerAccountId 可传 null，由服务从催缴任务上下文推导。</p>
     */
    DisputeResult pauseCollectionDispute(UUID tenantId, UUID communityId,
                                         UUID unitId, UUID ownerAccountId,
                                         String reason,
                                         UUID sourceMessageId,
                                         UUID relatedWorkOrderId);

    /**
     * 建议恢复催缴（L1 写）。
     *
     * <p>争议必须处于 SERVICE_RESOLVED 状态。</p>
     */
    void suggestRecovery(UUID tenantId, UUID disputeId, String comment);

    /**
     * 发送催缴提醒（L1 写，走催缴状态机）。
     *
     * <p>验证：任务 ACTIVE、无 OPEN 争议、stage ∈ {1,7,15}、reminder PENDING/RETRY。
     * 不允许 Agent 自定义 content，使用已注册模板。</p>
     */
    UUID sendReminder(UUID tenantId, UUID communityId,
                      UUID collectionTaskId, int stage);

    // ── 只读查询（query-context 使用） ──

    /** 查询指定 unit 的活跃催缴任务。 */
    List<Map<String, Object>> listActiveTasksByUnit(UUID tenantId, UUID unitId);

    /** 查询指定 unit 的未关闭争议。 */
    List<Map<String, Object>> listOpenDisputesByUnit(UUID tenantId, UUID unitId);

    /** 查询指定 unit 的活跃缴费承诺。 */
    List<Map<String, Object>> listActivePromisesByUnit(UUID tenantId, UUID unitId);

    record PromiseResult(UUID id, UUID billId, String billNo, LocalDate promisedDate,
                         BigDecimal amount, String status) {}

    record DisputeResult(UUID id, UUID unitId, String reason, String status) {}
}
