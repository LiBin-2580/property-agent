package com.propertyagent.server.config;

import io.minio.MinioClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 对象存储配置（MinIO，P003 决策 1）。
 *
 * <p>bucket 创建采用惰性 {@code ensureBucket}（importjob 文件服务首次写入前
 * 调用），避免启动期依赖外部服务可用性。</p>
 */
@Configuration
@EnableConfigurationProperties(ObjectStorageProperties.class)
public class ObjectStorageConfig {

    @Bean
    public MinioClient minioClient(ObjectStorageProperties props) {
        return MinioClient.builder()
                .endpoint(props.getEndpoint())
                .credentials(props.getAccessKey(), props.getSecretKey())
                .build();
    }
}