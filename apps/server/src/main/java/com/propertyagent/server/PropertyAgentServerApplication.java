package com.propertyagent.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.modulith.Modulith;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * 物业 Agent V1 业务后端入口。
 *
 * <p>模块化单体（System Design §3.1），同一制品按运行角色启动为 API 或 Worker；
 * {@code @Modulith} 声明模块边界并接入结构验证门禁。</p>
 */
@SpringBootApplication
@Modulith
@EnableScheduling
public class PropertyAgentServerApplication {

    @Bean
    Clock applicationClock() {
        return Clock.systemUTC();
    }

    public static void main(String[] args) {
        SpringApplication.run(PropertyAgentServerApplication.class, args);
    }
}
