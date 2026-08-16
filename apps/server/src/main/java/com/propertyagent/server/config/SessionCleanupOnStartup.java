package com.propertyagent.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动时清理旧 Session 数据。
 *
 * <p>应用重启后客户端 Session 均失效（JSESSIONID 变更），保留旧 Session 无意义；
 * 且当 TenantContext 等序列化类路径变更后，旧 Session 反序列化会失败，
 * 导致访问 /error 页面时抛出异常。因此启动时统一清空 Session 表。</p>
 */
@Component
@Order(1)
public class SessionCleanupOnStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SessionCleanupOnStartup.class);

    private final JdbcTemplate jdbcTemplate;

    public SessionCleanupOnStartup(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Integer deleted = jdbcTemplate.update(
                "DELETE FROM spring_session_attributes WHERE TRUE"
            );
            deleted += jdbcTemplate.update(
                "DELETE FROM spring_session WHERE TRUE"
            );
            if (deleted > 0) {
                log.info("启动时清理旧 Session 数据：{} 条记录", deleted);
            }
        } catch (Exception e) {
            // Session 表可能不存在（首次启动），忽略
            log.debug("Session 清理跳过: {}", e.getMessage());
        }
    }
}
