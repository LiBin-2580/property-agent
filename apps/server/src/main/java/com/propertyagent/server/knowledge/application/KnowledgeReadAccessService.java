package com.propertyagent.server.knowledge.application;

import com.propertyagent.server.identity.api.InternalAccountQueryService;
import com.propertyagent.server.knowledge.api.WikiScope;
import com.propertyagent.server.knowledge.domain.KnowledgeAudienceRule;
import com.propertyagent.server.shared.BusinessException;
import com.propertyagent.server.shared.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * 管理端知识读取范围推导（P018 §5.1）。
 *
 * <p>先经 {@link InternalAccountQueryService#findActiveRolesInScope} 查询库内活角色
 * 再取并集：含 {@code ROLE-001} → 可见本小区全部页与草稿；仅 {@code ROLE-002/003}
 * → 仅可见 {@code PUBLISHED} 且受众为 {@code OWNER} 或 {@code STAFF.allowed_roles}
 * 包含自身任一活角色的页。无权或草稿详情一律返回 404 隐藏目标存在性。</p>
 */
@Service
public class KnowledgeReadAccessService {

    private static final Set<String> READERS = Set.of("ROLE-001", "ROLE-002", "ROLE-003");
    private static final Set<String> STAFF_VISIBLE_AUDIENCES = Set.of("OWNER", "STAFF");

    private final InternalAccountQueryService accounts;

    public KnowledgeReadAccessService(InternalAccountQueryService accounts) {
        this.accounts = accounts;
    }

    /**
     * 当前登录账号在可信双域内的知识读取范围。
     *
     * @param context     可信登录上下文
     * @param manager     是否持有 ROLE-001（可见全部状态与受众）
     * @param activeRoles 库内活角色并集
     */
    public record ReadAccess(TenantContext context, boolean manager, Set<String> activeRoles) {

        /** 管理列表/制度对照的可见性谓词参数；manager 返回 null 表示不受限。 */
        public String visibilityAudiencesCsv() {
            return manager ? null : "OWNER,STAFF";
        }

        /** 以 CSV 传入 MyBatis {@code string_to_array}；空角色用哨兵避免空数组歧义。 */
        public String visibilityRolesCsv() {
            return activeRoles.isEmpty()
                    ? WikiScope.NO_ROLE
                    : String.join(",", activeRoles);
        }
    }

    @Transactional(readOnly = true)
    public ReadAccess resolve() {
        TenantContext context = TenantContext.current();
        if (context == null || context.operatorId() == null
                || context.tenantId() == null || context.communityId() == null) {
            throw new BusinessException("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "请重新登录");
        }
        List<String> roles = accounts.findActiveRolesInScope(
                context.tenantId(), context.communityId(), context.operatorId());
        if (roles.stream().noneMatch(READERS::contains)) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "当前账号没有知识读取权限");
        }
        return new ReadAccess(context, roles.contains("ROLE-001"), Set.copyOf(roles));
    }

    /** ROLE-001 专属操作的库内活角色复核；不同入口可提供各自的安全文案。 */
    public ReadAccess requireManager(String forbiddenDetail) {
        ReadAccess access = resolve();
        if (!access.manager()) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, forbiddenDetail);
        }
        return access;
    }

    /** 详情/制度对照的可见性判定（受众来自数据库，角色来自库内活角色）。 */
    public boolean canView(ReadAccess access, List<KnowledgeAudienceRule> audiences) {
        if (access.manager()) {
            return true;
        }
        return audiences.stream()
                .anyMatch(rule -> rule.visibleTo(STAFF_VISIBLE_AUDIENCES, access.activeRoles()));
    }

    /** 非 ROLE-001 请求草稿/停用筛选时的固定空集合语义（200 空列表，不泄漏存在性）。 */
    public boolean canQueryStatus(ReadAccess access, String status) {
        return access.manager() || status == null || "PUBLISHED".equals(status);
    }
}
