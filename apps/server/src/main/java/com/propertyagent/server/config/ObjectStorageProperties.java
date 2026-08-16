package com.propertyagent.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 对象存储配置（System Design §11.1：私有 bucket，服务端生成 Key）。
 *
 * <p>凭据经环境变量注入（MINIO_*），禁止提交真实凭据（编码约定 §2.8）。</p>
 */
@ConfigurationProperties(prefix = "app.object-storage")
public class ObjectStorageProperties {

    private String endpoint = "http://127.0.0.1:9000";

    private String accessKey = "";

    private String secretKey = "";

    private String bucket = "property-agent-files";

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getAccessKey() {
        return accessKey;
    }

    public void setAccessKey(String accessKey) {
        this.accessKey = accessKey;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }
}