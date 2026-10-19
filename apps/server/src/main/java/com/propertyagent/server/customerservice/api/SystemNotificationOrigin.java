package com.propertyagent.server.customerservice.api;

import java.util.UUID;

/**
 * 系统催缴通知的可信创建来源（27.d-S1）。
 *
 * <p>只允许两种来源：批量催缴批次项，或由批量项发起的催缴函审批。
 * 系统通知会话据此记录首次创建来源；后续重激活不覆盖首次来源。</p>
 *
 * <p><b>信任边界</b>：本类型只保证来源形态完整（batchId+itemId 或 approvalId），
 * 不查询来源归属。调用方必须在同一事务内先证明来源属于当前可信
 * Tenant/Community：批量路径来自自身批次项，D30 路径来自审批执行器对
 * requesterType=STAFF 与批次项 approval_id 的匹配校验。</p>
 */
public record SystemNotificationOrigin(Type type, UUID batchId, UUID itemId, UUID approvalId) {

    public enum Type { BATCH_REMINDER, LETTER_APPROVAL }

    public SystemNotificationOrigin {
        if (type == null) {
            throw new IllegalArgumentException("系统通知来源类型不能为空");
        }
        if (type == Type.BATCH_REMINDER) {
            if (batchId == null || itemId == null || approvalId != null) {
                throw new IllegalArgumentException("批量提醒来源必须且只能携带 batchId/itemId");
            }
        } else if (approvalId == null || batchId != null || itemId != null) {
            throw new IllegalArgumentException("催缴函审批来源必须且只能携带 approvalId");
        }
    }

    public static SystemNotificationOrigin batchReminder(UUID batchId, UUID itemId) {
        return new SystemNotificationOrigin(Type.BATCH_REMINDER, batchId, itemId, null);
    }

    public static SystemNotificationOrigin letterApproval(UUID approvalId) {
        return new SystemNotificationOrigin(Type.LETTER_APPROVAL, null, null, approvalId);
    }
}
