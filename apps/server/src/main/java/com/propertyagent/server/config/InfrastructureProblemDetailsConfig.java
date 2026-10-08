package com.propertyagent.server.config;

import com.propertyagent.server.shared.InfrastructureProblemDetailsFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import tools.jackson.databind.ObjectMapper;

/** 将数据库故障响应过滤器注册在 JDBC Session Filter 之前。 */
@Configuration
public class InfrastructureProblemDetailsConfig {

    @Bean
    public FilterRegistrationBean<InfrastructureProblemDetailsFilter> infrastructureProblemDetailsFilter(
            ObjectMapper objectMapper) {
        FilterRegistrationBean<InfrastructureProblemDetailsFilter> registration =
                new FilterRegistrationBean<>(new InfrastructureProblemDetailsFilter(objectMapper));
        registration.setName("infrastructureProblemDetailsFilter");
        // Tomcat 的 ERROR dispatch 会改写到 /error，需覆盖该二次分发才能兜住 Session 故障。
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ERROR);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

}
