package com.propertyagent.server.identity.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 业主账号公开写入服务（Spring Modulith 命名空间暴露，P003-M2-3 假设 2）。
 *
 * <p>importjob confirmImport 经此接口创建业主账号（随机占位 Argon2id 密码，
 * 不可直接登录，M2-4 resetOwnerPassword 后可用），不直查 owner_account 表；
 * 实现位于 identity 模块内部（application 层），不暴露内部表/仓库。</p>
 */
public interface OwnerAccountWriteService {

    /**
     * 按手机号查询账号（导入"重复账号"检查：仅库中已存在才算重复，
     * 同一手机号多行 Y 是同一账号绑定多房屋，合法，P003-M2-3 假设 2）。
     */
    Optional<OwnerAccountBrief> findByPhone(UUID tenantId, String phone);

    /**
     * 按联系人查询账号（决策 8 INV-015：一个联系人最多一个业主账号，含停用；
     * 导入行级校验"联系人已有账号"与确认路径共用，P003-M2-5 假设 7）。
     */
    Optional<OwnerAccountBrief> findByContactId(UUID tenantId, UUID contactId);

    /**
     * 创建业主账号（ACTIVE + 随机占位密码），返回账号摘要。
     * 调用方须保证同 Tenant 手机号唯一（校验阶段已检查）。
     *
     * @param tenantId    租户 ID
     * @param communityId 小区 ID
     * @param contactId   联系人 ID（owner_account.contact_id）
     * @param phone       手机号（登录标识，Tenant 内唯一）
     * @param operatorId  操作人（审计字段）
     */
    OwnerAccountBrief createWithPlaceholderPassword(UUID tenantId, UUID communityId,
                                                    UUID contactId, String phone, UUID operatorId);
}