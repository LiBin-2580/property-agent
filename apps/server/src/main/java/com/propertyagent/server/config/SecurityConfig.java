package com.propertyagent.server.config;

import com.propertyagent.server.shared.HmacServiceAuthFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 安全配置（System Design §6.1、P003-M2-1 实现注记 6）。
 *
 * <p>内部登录端点匿名 + CSRF 豁免（登录前无 token）；其余 {@code /admin/**}、
 * {@code /auth/internal/**} 保持登录态 + 角色门禁（AC-002 服务端为唯一授权边界）；
 * CSRF 使用 CookieCsrfTokenRepository（HttpOnly=false，前端回传 X-XSRF-TOKEN）；
 * 401/403 统一输出 RFC 9457 Problem Details（code=UNAUTHENTICATED / FORBIDDEN）。</p>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String[] ANONYMOUS_WHITELIST = {
            "/actuator/health",
            "/internal/healthz",
            "/internal/agent-tools/**",  // P006-M4-2：认证由 HmacServiceAuthFilter 强制执行（与 /internal/healthz 同模式）
            "/api/v1/auth/internal/login",
            "/api/v1/auth/owner/login"
    };

    private static final String[] CSRF_IGNORE = {
            "/actuator/health",
            "/internal/healthz",
            "/internal/agent-tools/**",  // P006-M4-2：内部端点无需 CSRF
            "/api/v1/auth/internal/login",
            "/api/v1/auth/owner/login"
    };

    private final HmacServiceAuthFilter hmacServiceAuthFilter;
    private final AccessDeniedHandler internalAccountAccessDeniedHandler;

    public SecurityConfig(HmacServiceAuthFilter hmacServiceAuthFilter,
                          @Qualifier("internalAccountAccessDeniedHandler")
                          AccessDeniedHandler internalAccountAccessDeniedHandler) {
        this.hmacServiceAuthFilter = hmacServiceAuthFilter;
        this.internalAccountAccessDeniedHandler = internalAccountAccessDeniedHandler;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers(CSRF_IGNORE)
                        // Security 7 官方 SPA 方案（P003-M2-1 实现注记 6 修正）：
                        // CookieCsrfTokenRepository + SPA handler，认证成功后自动重新种 cookie
                        .spa())
                .addFilterBefore(hmacServiceAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        // /internal/healthz 的 permitAll 仅是授权层放行：
                        // 真正的认证门禁由 HmacServiceAuthFilter 在授权前强制执行。
                        .requestMatchers(ANONYMOUS_WHITELIST).permitAll()
                        // 内部账号管理仅限 ROLE-001（契约 admin-accounts 全部端点 x-roles）
                        .requestMatchers("/api/v1/admin/accounts/**").hasAuthority("ROLE-001")
                        .requestMatchers("/api/v1/staff-assistant/finance-chat/**").hasAnyAuthority("ROLE-001","ROLE-002","ROLE-003")
                        .requestMatchers("/api/v1/staff-assistant/dispatch-advice/**").hasAnyAuthority("ROLE-001","ROLE-002")
                        .requestMatchers("/api/v1/staff-assistant/**").hasAuthority("ROLE-001")
                        // 内部账号会话端点角色门禁（BR-007 收口，假设 2：M2-1 遗留
                        // /auth/internal/me|logout|password 无分级，落入 anyRequest 兜底）
                        .requestMatchers("/api/v1/auth/internal/me",
                                "/api/v1/auth/internal/logout", "/api/v1/auth/internal/password")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        // 业主会话端点仅 ROLE-005（login 匿名已在白名单，BR-007 隔离）
                        .requestMatchers("/api/v1/auth/owner/logout", "/api/v1/auth/owner/me")
                        .hasAuthority("ROLE-005")
                        // 台账角色门禁（契约 community tag x-roles，P003-M2-2 假设 5）：
                        // getCommunity 全员（ROLE-001~004），其余读写按契约，ROLE-004 一律 403
                        // 台账最近编辑时间仅 ROLE-001/002（FR-ADM-013）；精确路径必须先于 getCommunity 规则
                        .requestMatchers(HttpMethod.GET, "/api/v1/community/last-edit")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.GET, "/api/v1/community")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/community").hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/buildings", "/api/v1/buildings/**",
                                "/api/v1/units", "/api/v1/units/**",
                                "/api/v1/owner-contacts", "/api/v1/owner-contacts/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/buildings", "/api/v1/buildings/**")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/buildings/**").hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.POST, "/api/v1/units", "/api/v1/units/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/units/**").hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.POST, "/api/v1/owner-contacts", "/api/v1/owner-contacts/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/owner-contacts/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/owner-accounts")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        // C07 统计仅 ROLE-001/002 可读；必须先于包含 ROLE-003 的账号 GET 通配规则。
                        .requestMatchers(HttpMethod.GET, "/api/v1/owner-accounts/statistics")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.GET, "/api/v1/owner-accounts/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        // 业主账号写端点门禁（BR-007 收口，假设 2，契约 x-roles）：
                        // create/update ROLE-001/002；reset-password/disable/enable ROLE-001
                        .requestMatchers(HttpMethod.POST, "/api/v1/owner-accounts")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/owner-accounts/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.POST, "/api/v1/owner-accounts/*/reset-password",
                                "/api/v1/owner-accounts/*/disable", "/api/v1/owner-accounts/*/enable")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.POST, "/api/v1/bindings/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/bindings/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        // 台账导入角色门禁（契约 imports tag x-roles，P003-M2-3 关键配置）：
                        // template/upload/errors/report/revalidate/confirm 仅 ROLE-001；
                        // getImportBatch/listImportErrors 例外 ROLE-001/002/003；
                        // 集合历史 GET（10.b，FR-ADM-012）仅 ROLE-001，精确 matcher
                        // 必须先于批次详情通配规则（防 ROLE-002/003 意外获得列表权限）
                        .requestMatchers(HttpMethod.GET, "/api/v1/imports/template").hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/imports").hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/imports/*",
                                "/api/v1/imports/*/errors")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers("/api/v1/imports/**").hasAuthority("ROLE-001")
                        // 知识库角色门禁（契约 knowledge tag x-roles，P004-M3-1）：
                        // GET list/get ROLE-001/002/003（ROLE-004 一律 403，假设 1）；
                        // create/update/publish/disable 仅 ROLE-001
                        .requestMatchers(HttpMethod.POST, "/api/v1/knowledge/documents/import")
                        .hasAuthority("ROLE-001")
                        // P018 待编译来源上传与小区级外发安全开关：仅 ROLE-001
                        .requestMatchers(HttpMethod.POST, "/api/v1/knowledge/curation-sources")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.POST, "/api/v1/knowledge/curation-jobs")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/knowledge/curation-jobs/*")
                        .hasAuthority("ROLE-001")
                        .requestMatchers("/api/v1/knowledge/outbound-settings")
                        .hasAuthority("ROLE-001")
                        // P018 Phase 2：知识缺口中心仅 ROLE-001；轻量目录树 ROLE-001/002/003；
                        // 工作修订版与历史修订版仅 ROLE-001（必须先于 articles/** GET 通配规则）
                        .requestMatchers("/api/v1/knowledge/gaps", "/api/v1/knowledge/gaps/**")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.POST, "/api/v1/knowledge/retrieval-sandbox")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/knowledge/tree")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/knowledge/articles/*/working-revision",
                                "/api/v1/knowledge/articles/*/revisions",
                                "/api/v1/knowledge/articles/*/revisions/*")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/knowledge/articles",
                                "/api/v1/knowledge/articles/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers("/api/v1/knowledge/articles/**").hasAuthority("ROLE-001")
                        // 业主对话门禁（契约 owner-conversations tag x-roles：ROLE-005，P004-M3-2）
                        .requestMatchers("/api/v1/owner/conversations",
                                "/api/v1/owner/conversations/**")
                        .hasAuthority("ROLE-005")
                        // C09 公告管理只允许 ROLE-001，本人收件箱只允许 ROLE-005。
                        .requestMatchers(HttpMethod.POST, "/api/v1/owner-notification-batches",
                                "/api/v1/owner-notification-batches/preview")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/owner-notification-batches/*")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/owner/notices")
                        .hasAuthority("ROLE-005")
                        // 业主首页摘要门禁（ROLE-005）
                        .requestMatchers("/api/v1/owner/dashboard-summary")
                        .hasAuthority("ROLE-005")
                        // 客服对话门禁（契约 conversations tag x-roles：ROLE-001/002，
                        // P004-M3-2；takeover/release 路由 M3-3 再加）
                        .requestMatchers("/api/v1/conversations", "/api/v1/conversations/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        // 客服账单摘要门禁（契约 billing tag x-roles：ROLE-001/002，P004-M3-4）
                        .requestMatchers(HttpMethod.GET, "/api/v1/customer-service/bills/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        // 15.c/29 催缴策略（FR-COL-016）：查看 ROLE-001/003，修改仅 ROLE-003
                        .requestMatchers(HttpMethod.PUT, "/api/v1/collection-strategy")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/collection-strategy")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        // M6 收费与账单：人工财务写，经理/财务只读（BR-004、INV-004）
                        .requestMatchers(HttpMethod.POST, "/api/v1/charge-standards/*/disable")
                        .hasAuthority("ROLE-001")
                        // 31 收费标准批量导入（FR-BILL-016）：仅 ROLE-003，精确路径先于通用规则
                        .requestMatchers(HttpMethod.POST, "/api/v1/charge-standards/import",
                                "/api/v1/charge-standards/import/*/confirm")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/charge-standards", "/api/v1/charge-standards/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/charge-standards")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/charge-standards/**")
                        .hasAuthority("ROLE-003")
                        // 16.d 收费标准调整申请（FR-BILL-017）：发起仅 ROLE-003，查看 ROLE-001/003
                        .requestMatchers(HttpMethod.POST, "/api/v1/charge-standard-adjustments")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/charge-standard-adjustments",
                                "/api/v1/charge-standard-adjustments/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/bills/preview", "/api/v1/bills/generate",
                                "/api/v1/bills/*/cancel")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/bills", "/api/v1/bills/**",
                                "/api/v1/billing/arrears", "/api/v1/billing/stats/collection-rate",
                                "/api/v1/billing/stats/trend")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        // 28 催缴数据导出（FR-COL-015）：仅 ROLE-003，精确路径必须先于 collection-tasks 通配规则
                        .requestMatchers(HttpMethod.POST, "/api/v1/collection-tasks/export")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/collection-tasks",
                                "/api/v1/collection-tasks/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/collection-tasks")
                        .hasAuthority("ROLE-003")
                        .requestMatchers("/api/v1/collection-reminder-batches",
                                "/api/v1/collection-reminder-batches/**")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/collection-tasks/*/reminders/*/skip")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments", "/api/v1/payments/*/adjustments")
                        .hasAuthority("ROLE-003")
                        .requestMatchers(HttpMethod.GET, "/api/v1/payments/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        .requestMatchers("/api/v1/owner/bills", "/api/v1/owner/bills/**")
                        .hasAuthority("ROLE-005")
                        // M8 Agent 控制管理（契约 agent-controls tag x-roles）
                        .requestMatchers("/api/v1/agent-controls", "/api/v1/agent-controls/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        // M8 失败任务（契约 agent-controls tag x-roles：ROLE-001/002/003）
                        .requestMatchers("/api/v1/failed-tasks", "/api/v1/failed-tasks/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        // M8 个人待办（ROLE-001/002/003/004，ROLE-005 不允许）
                        .requestMatchers("/api/v1/my-work-items", "/api/v1/my-work-items/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        // P016 B06 Runtime 状态限管理端角色，先于通用任务详情门禁。
                        .requestMatchers("/api/v1/tasks/*/runtime-status")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        // M8 统一任务详情（ROLE-001/002/003/004/005，对齐 OpenAPI x-roles）
                        .requestMatchers("/api/v1/tasks", "/api/v1/tasks/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004", "ROLE-005")
                        // M8 Dashboard（ROLE-001/002/003/004，ROLE-005 不进入管理 Dashboard）
                        .requestMatchers("/api/v1/dashboard", "/api/v1/dashboard/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        // M8 审计查询（ROLE-001/002/003/004，只读）
                        .requestMatchers(HttpMethod.POST, "/api/v1/audit-events/export")
                        .hasAuthority("ROLE-001")
                        .requestMatchers(HttpMethod.GET, "/api/v1/audit-events", "/api/v1/audit-events/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        // P016-B02-C05 审计异常 Case：放行 ROLE-001～004 到应用层，由服务层限制 ROLE-001
                        // 并记录已认证内部角色的写拒绝审计（BR-033）。SecurityFilterChain 不提前 403，
                        // 否则拒绝审计丢失；ROLE-005/匿名仍被阻止。
                        .requestMatchers("/api/v1/audit-exception-cases", "/api/v1/audit-exception-cases/**",
                                "/api/v1/audit-events/*/exception-case")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003", "ROLE-004")
                        // M5 工单：管理端 ROLE-001/002，业主端 ROLE-005（契约 work-orders tag x-roles）
                        .requestMatchers("/api/v1/work-orders", "/api/v1/work-orders/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002")
                        .requestMatchers("/api/v1/owner/work-orders", "/api/v1/owner/work-orders/**")
                        .hasAuthority("ROLE-005")
                        .requestMatchers("/api/v1/repair/work-orders", "/api/v1/repair/work-orders/**")
                        .hasAuthority("ROLE-004")
                        .requestMatchers(HttpMethod.GET, "/api/v1/approval-requests", "/api/v1/approval-requests/**")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .requestMatchers("/api/v1/approval-requests/*/approve", "/api/v1/approval-requests/*/reject", "/api/v1/approval-requests/*/return")
                        .hasAnyAuthority("ROLE-001", "ROLE-003")
                        .requestMatchers("/api/v1/approval-requests/*/withdraw")
                        .hasAnyAuthority("ROLE-001", "ROLE-002", "ROLE-003")
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((req, res, e) -> writeProblem(res, 401, "UNAUTHENTICATED", "未登录或会话已过期"))
                        .accessDeniedHandler(internalAccountAccessDeniedHandler))
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable());
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    private void writeProblem(HttpServletResponse response, int status, String code, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                "{\"type\":\"urn:problem:" + code.toLowerCase() + "\",\"title\":\"" + code
                        + "\",\"status\":" + status + ",\"detail\":\"" + detail
                        + "\",\"code\":\"" + code + "\"}");
    }

}
