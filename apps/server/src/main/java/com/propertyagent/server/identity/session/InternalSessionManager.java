package com.propertyagent.server.identity.session;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 内部账号会话管理（实现注记 3）。
 *
 * <p>基于 Spring Session 的 principal 索引（登录时 SecurityContext 属性
 * {@code SPRING_SECURITY_CONTEXT} 自动建立，principal = username）：
 * 停用/重置时撤销该账号全部会话（BR-005）；改密时撤销除当前会话外的其余会话。</p>
 */
@Component
public class InternalSessionManager {

    private final FindByIndexNameSessionRepository<? extends Session> sessionRepository;
    private final JdbcTemplate jdbcTemplate;

    public InternalSessionManager(FindByIndexNameSessionRepository<? extends Session> sessionRepository,
                                  JdbcTemplate jdbcTemplate) {
        this.sessionRepository = sessionRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 在调用方事务内撤销会话，供需要与业务写入原子提交的内部账号变更使用。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeAllAtomically(String username) {
        return jdbcTemplate.update("DELETE FROM spring_session WHERE principal_name = ?", username);
    }

    /** 在调用方事务内撤销其他会话，保留当前请求的登录态。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeOthersAtomically(String username, String currentSessionId) {
        if (currentSessionId == null) {
            return jdbcTemplate.update("DELETE FROM spring_session WHERE principal_name = ?", username);
        }
        return jdbcTemplate.update(
                "DELETE FROM spring_session WHERE principal_name = ? AND session_id <> ?",
                username, currentSessionId);
    }

    /** 撤销指定账号全部会话（停用、管理员重置密码）。 */
    public void revokeAll(String username) {
        Map<String, ? extends Session> sessions = sessionRepository.findByPrincipalName(username);
        sessions.keySet().forEach(sessionRepository::deleteById);
    }

    /** 撤销指定账号除当前会话外的其余会话（本人改密）。 */
    public void revokeOthers(String username, String currentSessionId) {
        Map<String, ? extends Session> sessions = sessionRepository.findByPrincipalName(username);
        sessions.keySet().stream()
                .filter(sessionId -> !sessionId.equals(currentSessionId))
                .forEach(sessionRepository::deleteById);
    }

    /** 撤销指定账号全部会话并返回受影响数量（测试断言用）。 */
    public int revokeAllAndCount(String username) {
        Map<String, ? extends Session> sessions = sessionRepository.findByPrincipalName(username);
        sessions.keySet().forEach(sessionRepository::deleteById);
        return sessions.size();
    }
}
