package com.propertyagent.server.identity.repository;

import com.propertyagent.server.identity.api.OwnerAccountBrief;
import com.propertyagent.server.identity.domain.OwnerAccount;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 业主账号仓库接口（identity 模块内部使用）。
 *
 * <p>所有查询显式携带租户条件（编码约定 §2.6，RLS 之外的双保险）；
 * M2-2 仅只读能力（P003-M2-2 假设 2/4），写接口 M2-4 扩展。</p>
 */
public interface OwnerAccountRepository {

    Optional<OwnerAccount> findById(UUID tenantId, UUID accountId);

    /** 锁定指定双域内 ACTIVE 账号，跨模块资格端口的内部实现。 */
    boolean lockActiveForStaffConversation(UUID tenantId, UUID communityId, UUID accountId);

    /** 分页查询，keyword 匹配手机号（契约 listOwnerAccounts）。 */
    List<OwnerAccount> list(UUID tenantId, String keyword, long offset, int limit);

    long count(UUID tenantId, String keyword);

    /** 按可信租户和社区统计创建区间内的业主账号，不按账号状态过滤。 */
    long countCreated(UUID tenantId, UUID communityId, Instant fromInclusive, Instant toExclusive);

    /** 批量查询（供 property 模块组装绑定响应，§5.2 公开查询 DTO 边界）。 */
    Map<UUID, OwnerAccount> findByIds(UUID tenantId, Collection<UUID> accountIds);

    /** 批量返回账号摘要（含联系人姓名，展示组装；identity 只读 JOIN owner_contact）。 */
    Map<UUID, OwnerAccountBrief> findBriefs(UUID tenantId, Collection<UUID> accountIds);

    // ---- 写（P003-M2-3 假设 2：importjob confirmImport 经 identity.api 创建账号） ----

    /** 按手机号查找账号（导入"重复账号"检查，Tenant 内唯一登录标识）。 */
    Optional<OwnerAccount> findByPhone(UUID tenantId, String phone);

    /** 按联系人查找账号（决策 8：一个联系人最多一个业主账号，含停用；createOwnerAccount 校验）。 */
    Optional<OwnerAccount> findByContactId(UUID tenantId, UUID contactId);

    void insert(OwnerAccount account);

    // ---- 写（P003-M2-4：业主账号全生命周期，FR-ADM-006） ----

    /** 乐观锁更新（MyBatis-Plus @Version），返回受影响行数（0 = 版本冲突）。 */
    int update(OwnerAccount account);

    /** 校验联系人存在并返回姓名（identity 只读引用 owner_contact，与 findBriefs 同模式，假设 7）。 */
    Optional<String> findContactName(UUID tenantId, UUID contactId);

    List<UUID> findIdsByKeyword(UUID tenantId, String keyword);
}
