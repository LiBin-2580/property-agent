package com.propertyagent.server.config;

import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.UUID;

/**
 * MyBatis-Plus 插件注册（ADR-011）。
 *
 * <p>注册租户上下文注入拦截器（System Design §7.2）与乐观锁插件
 * （InternalAccount.version 带 @Version，契约 version/If-Match 语义）；
 * 分页等插件按需在后续里程碑追加，不预先引入未使用的能力。</p>
 */
@Configuration
public class MybatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor(TenantSqlInterceptor tenantSqlInterceptor) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(tenantSqlInterceptor);
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return interceptor;
    }

    /** PostgreSQL uuid 列映射（MyBatis 3.5.19 无内置 UUID TypeHandler）。 */
    @Bean
    public ConfigurationCustomizer uuidTypeHandlerCustomizer() {
        return configuration ->
                configuration.getTypeHandlerRegistry().register(UUID.class, PgUuidTypeHandler.class);
    }
}